package com.sportpro.app.ui.voice

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.sportpro.app.R
import com.sportpro.app.core.AppContainer
import com.sportpro.app.core.AppText
import com.sportpro.app.core.data.UserContext
import com.sportpro.app.core.data.LiveCall
import com.sportpro.app.core.data.LiveEvent
import com.sportpro.app.core.data.LiveProtocol
import com.sportpro.app.core.data.LocalVoiceParser
import com.sportpro.app.core.data.VoiceHelp
import com.sportpro.app.core.data.VoiceParse
import java.time.LocalDate
import com.sportpro.app.core.data.VoiceBrain
import com.sportpro.app.core.data.VoiceDraft
import com.sportpro.app.core.data.VoiceOption
import com.sportpro.app.core.data.VoicePath
import com.sportpro.app.core.data.VoiceStep
import com.sportpro.app.core.data.VoiceTeam
import com.sportpro.app.core.data.VoiceWorld
import com.sportpro.app.core.data.friendlyMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import java.time.LocalDateTime
import java.time.ZoneId

/** En qué está el asistente (se ve en la esfera y en el texto de estado). */
enum class VoicePhase { LOADING, SPEAKING, LISTENING, THINKING, IDLE, DONE }

data class VoiceMessage(val fromUser: Boolean, val text: String)

/** Resultado al terminar: el partido creado o el desafío/propuesta enviado. */
sealed interface VoiceResult {
    data class Match(val id: String) : VoiceResult
    data object Sent : VoiceResult
}

data class VoiceUi(
    val phase: VoicePhase = VoicePhase.LOADING,
    val messages: List<VoiceMessage> = emptyList(),
    /** Lo que se va escuchando mientras la persona habla (resultados parciales). */
    val partial: String = "",
    /** Opciones de la pregunta actual (también se pueden tocar). */
    val options: List<VoiceOption> = emptyList(),
    /** Nivel de la voz (0..1) para animar la esfera. */
    val level: Float = 0f,
    val result: VoiceResult? = null,
    /** Conversación en vivo con Gemini Live (si no, el modo normal por turnos). */
    val live: Boolean = false,
)

/**
 * Conversación del modo manos libres. Este ViewModel:
 *  - carga los equipos que gestiono, sus DT y las academias;
 *  - manda cada frase a la IA para entenderla y le pasa el resultado a [VoiceBrain];
 *  - emite lo que hay que DECIR por [speech] (la pantalla lo pronuncia y, al terminar, escucha);
 *  - con el «sí» final crea el partido por el mismo camino que el formulario.
 *
 * EN VIVO: si hay micrófono, la conversación la lleva Gemini Live (voz a voz, se puede interrumpir).
 * La IA solo PIDE acciones; quien decide sigue siendo [VoiceBrain]: busca los equipos reales, dice
 * qué falta y arma el resumen. Si el modo en vivo falla, se sigue en el modo normal sin perder nada.
 */
class VoiceViewModel(
    private val container: AppContainer,
    private val ctx: UserContext?,
    private val appContext: Context,
) : ViewModel() {
    private val _ui = MutableStateFlow(VoiceUi())
    val ui: StateFlow<VoiceUi> = _ui.asStateFlow()

    /** Texto a pronunciar y si después hay que escuchar la respuesta. */
    data class Speech(val text: String, val listenAfter: Boolean)
    private val _speech = Channel<Speech>(Channel.BUFFERED)
    val speech = _speech.receiveAsFlow()

    private var world: VoiceWorld? = null
    private var draft = VoiceDraft()
    /** Última pregunta (para que la IA interprete respuestas cortas) o el resumen por confirmar. */
    private var pending: VoiceStep.Ask? = null
    private var confirmText: String? = null
    private var rivalsForHome: String? = null
    private var busy = false

    // ---- En vivo
    private var session: LiveSession? = null
    private var audio: LiveAudio? = null
    private var liveJob: Job? = null
    private var idleJob: Job? = null
    /** Lo que la persona dijo desde el último resumen (para exigir un «sí» real antes de crear). */
    private var heardSinceSummary = ""
    /** Lo que dijo desde la última acción: para reconocer si eligió una opción por su nombre. */
    private var heardTurn = ""
    /** Texto del turno en curso, que llega por trozos. */
    private var userTurn = ""
    private var assistantTurn = false
    /** Ya se creó o canceló: se cierra cuando termine de despedirse. */
    private var closing = false
    /** El asistente ya dijo su última frase. */
    private var farewell = false
    private val callsLock = Mutex()
    private val micAnswer = CompletableDeferred<Boolean>()

    /** La pantalla avisa si hay permiso de micrófono (sin él no hay modo en vivo). */
    fun onMicAnswer(allowed: Boolean) { micAnswer.complete(allowed) }

    init { start() }

    private fun start() {
        viewModelScope.launch {
            try {
                val access = container.voice.access()
                if (!access.allowed) {
                    finishWith(access.reason ?: AppText.get(R.string.voice_not_available))
                    return@launch
                }
                val coaches = runCatching { container.challenges.managedTeamCoaches() }.getOrDefault(emptyList()).associateBy { it.teamId }
                val teams = ctx?.managedTeams.orEmpty().map { t ->
                    VoiceTeam(t.id, t.name, t.category, null, coaches[t.id]?.coachName, t.defaultFormatPlayers, t.halfMinutes)
                }
                if (teams.isEmpty()) {
                    finishWith(AppText.get(R.string.voice_no_teams))
                    return@launch
                }
                world = VoiceWorld(
                    myTeams = teams,
                    staffTeamIds = ctx?.staffTeamIds.orEmpty(),
                    academies = container.club.visibleAcademies(),
                )
                if (!micAnswer.await() || !startLive()) say(AppText.get(R.string.voice_greeting), listen = true)
            } catch (e: Exception) {
                finishWith(e.friendlyMessage())
            }
        }
    }

    // ------------------------------------------------------------------ en vivo (Gemini Live)

    /** Abre la conversación en vivo. false = no se pudo (sin red, sin cupo de IA…): modo normal. */
    private suspend fun startLive(): Boolean {
        val w = world ?: return false
        val permit = runCatching { container.voice.liveToken(LiveProtocol.context(w)) }.getOrNull()
        val token = permit?.token ?: return false
        val s = LiveSession(token, permit.model ?: return false)
        // Espera a que el servicio acepte la sesión; si no, se cierra y se usa el modo normal
        val ready = withTimeoutOrNull(8_000) { s.events.receiveCatching().getOrNull() == LiveEvent.Ready } ?: false
        if (!ready) {
            s.close()
            return false
        }
        val a = LiveAudio(
            appContext,
            onChunk = { s.send(LiveProtocol.audio(it)) },
            onLevel = { level -> _ui.update { it.copy(level = level) } },
            onDrained = { viewModelScope.launch { onVoiceFinished() } },
        )
        if (!a.start()) {
            s.close()
            return false
        }
        session = s
        audio = a
        _ui.update { it.copy(live = true, phase = VoicePhase.THINKING) }
        s.send(LiveProtocol.text("(Acabo de abrir el asistente. Salúdame en una frase corta y pregúntame qué partido quiero crear.)"))
        liveJob = viewModelScope.launch { for (e in s.events) onLive(e) }
        keepAlive()
        return true
    }

    private suspend fun onLive(e: LiveEvent) {
        when (e) {
            LiveEvent.Ready -> Unit
            is LiveEvent.Audio -> {
                audio?.play(e.base64)
                if (_ui.value.phase != VoicePhase.DONE) _ui.update { it.copy(phase = VoicePhase.SPEAKING) }
            }
            is LiveEvent.Heard -> {
                userTurn += e.text
                heardSinceSummary += e.text
                heardTurn += e.text
                assistantTurn = false
                _ui.update { it.copy(partial = userTurn.trim()) }
                keepAlive()
            }
            is LiveEvent.Said -> {
                flushUserTurn()
                appendAssistant(e.text)
            }
            LiveEvent.Interrupted -> {
                audio?.flush()
                assistantTurn = false
                if (!closing) _ui.update { it.copy(phase = VoicePhase.LISTENING) }
            }
            LiveEvent.TurnComplete -> {
                flushUserTurn()
                assistantTurn = false
                if (closing) farewell = true
                if (audio?.playing != true) onVoiceFinished()
            }
            is LiveEvent.Calls -> {
                flushUserTurn()
                assistantTurn = false
                _ui.update { it.copy(phase = VoicePhase.THINKING) }
                // Aparte, para seguir oyendo mientras se consulta al servidor; una a la vez y en orden
                viewModelScope.launch { callsLock.withLock { e.calls.forEach { reply(it) } } }
            }
            is LiveEvent.Closed -> liveLost()
        }
    }

    /** Cada acción responde siempre algo: si fallara sin responder, la IA se quedaría muda. */
    private suspend fun reply(call: LiveCall) {
        val r = try {
            answer(call)
        } catch (c: CancellationException) {
            throw c
        } catch (x: Exception) {
            LiveProtocol.result("error", AppText.get(R.string.voice_create_failed, x.friendlyMessage()))
        }
        heardTurn = ""
        session?.send(LiveProtocol.toolResponse(call, r))
    }

    /** Terminó de sonar lo que decía el asistente: toca escuchar (o cerrar, si ya se despidió). */
    private fun onVoiceFinished() {
        if (closing) {
            if (!farewell) return
            endLive()
            _ui.update { it.copy(phase = VoicePhase.DONE, options = emptyList()) }
        } else if (_ui.value.live) {
            _ui.update { it.copy(phase = if (audio?.muted == true) VoicePhase.IDLE else VoicePhase.LISTENING) }
        }
    }

    /** Hace lo que pide la IA y devuelve qué debe decir. Aquí se decide todo, no en la IA. */
    private suspend fun answer(call: LiveCall): JsonObject = when (call.name) {
        "actualizar_partido" -> {
            // La transcripción de lo último que dijo puede llegar un instante después de la petición
            withTimeoutOrNull(600) { while (heardTurn.isBlank()) delay(50) }
            val p = VoiceBrain.fillGaps(LiveProtocol.toParse(call.args), draft, heardTurn, LocalDate.now(VoiceBrain.LIMA))
            if (!p.hasData) {
                LiveProtocol.result("sin_datos", AppText.get(R.string.voice_not_understood) + " " + (pending?.text ?: AppText.get(R.string.voice_ask_home)))
            } else {
                draft = VoiceBrain.merge(draft, p, pending, heardTurn)
                confirmText = null
                stepResult(resolveStep())
            }
        }
        "crear_partido" -> liveCreate()
        "cancelar" -> {
            closeSoon()
            LiveProtocol.result("ok", AppText.get(R.string.voice_cancelled))
        }
        else -> LiveProtocol.result("error", AppText.get(R.string.voice_not_understood))
    }

    private fun stepResult(step: VoiceStep?): JsonObject = when (step) {
        is VoiceStep.Ask -> LiveProtocol.result("falta_un_dato", step.text, step.options.map { it.label }, known = world?.let { VoiceBrain.known(draft, it) }.orEmpty())
        is VoiceStep.Confirm -> {
            heardSinceSummary = ""
            // Lo que se creará queda ESCRITO en pantalla, exacto, aunque la voz se equivoque al leerlo
            addMessage(VoiceMessage(fromUser = false, text = step.text))
            LiveProtocol.result("ok", step.text, readyToCreate = true)
        }
        else -> LiveProtocol.result("error", AppText.get(R.string.voice_not_understood))
    }

    /** Crear exige: resumen ya leído y que la persona haya hablado después sin decir «no». */
    private suspend fun liveCreate(): JsonObject {
        if (closing) return LiveProtocol.result("ok", AppText.get(R.string.voice_status_done))
        if (confirmText == null) return stepResult(resolveStep())
        // La transcripción puede llegar un instante después de la petición
        withTimeoutOrNull(1_500) { while (heardSinceSummary.isBlank()) delay(50) }
        if (heardSinceSummary.isBlank() || VoiceBrain.quickYesNo(heardSinceSummary) == false) {
            return LiveProtocol.result("espera_confirmacion", AppText.get(R.string.voice_live_wait_yes))
        }
        val (result, text) = createNow()
        _ui.update { it.copy(result = result, options = emptyList()) }
        closeSoon()
        return LiveProtocol.result("ok", text)
    }

    /** Deja que se despida y cierra. Si la despedida no llega, cierra igual a los 12 s. */
    private fun closeSoon() {
        closing = true
        viewModelScope.launch {
            delay(12_000)
            farewell = true
            if (_ui.value.phase != VoicePhase.DONE) onVoiceFinished()
        }
    }

    /** Tras 2 minutos sin que nadie hable se pausa el micrófono (no se graba una sala vacía). */
    private fun keepAlive() {
        idleJob?.cancel()
        idleJob = viewModelScope.launch {
            delay(120_000)
            setMuted(true)
        }
    }

    private fun setMuted(muted: Boolean) {
        val a = audio ?: return
        a.muted = muted
        if (muted) session?.send(LiveProtocol.audioEnd()) else keepAlive()
        if (!closing) _ui.update { it.copy(phase = if (muted) VoicePhase.IDLE else VoicePhase.LISTENING, level = 0f) }
    }

    /** Tocar la esfera en vivo: calla al asistente si está hablando; si no, pausa o reactiva el micrófono. */
    fun onOrbLive() {
        val a = audio ?: return
        if (a.playing) {
            a.flush()
            if (!closing) _ui.update { it.copy(phase = VoicePhase.LISTENING) }
        } else {
            setMuted(!a.muted)
        }
    }

    /** Se cortó la conexión: sigue en el modo normal con lo que ya se había dicho. */
    private fun liveLost() {
        if (!_ui.value.live) return
        val finished = closing
        endLive()
        if (finished) {
            _ui.update { it.copy(phase = VoicePhase.DONE, options = emptyList()) }
            return
        }
        val next = confirmText ?: pending?.text ?: AppText.get(R.string.voice_ask_home)
        say(AppText.get(R.string.voice_live_fallback) + " " + next, listen = true)
    }

    private fun endLive() {
        idleJob?.cancel()
        audio?.release()
        session?.close()
        audio = null
        session = null
        userTurn = ""
        _ui.update { it.copy(live = false, partial = "", level = 0f) }
    }

    /** La app pasó a segundo plano o se cerró la pantalla: se suelta el micrófono. */
    fun onLeave() {
        if (!_ui.value.live) return
        val finished = closing
        endLive()
        _ui.update { it.copy(phase = if (finished) VoicePhase.DONE else VoicePhase.IDLE) }
    }

    override fun onCleared() {
        audio?.release()
        session?.close()
    }

    private fun flushUserTurn() {
        val text = userTurn.trim()
        userTurn = ""
        if (text.isNotEmpty()) addMessage(VoiceMessage(fromUser = true, text = text))
        _ui.update { it.copy(partial = "") }
    }

    /** Va completando la burbuja del asistente a medida que habla. */
    private fun appendAssistant(piece: String) {
        val last = _ui.value.messages.lastOrNull()
        if (assistantTurn && last != null && !last.fromUser) {
            _ui.update { it.copy(messages = it.messages.dropLast(1) + last.copy(text = last.text + piece)) }
        } else if (piece.isNotBlank()) {
            // Si está leyendo el resumen, ese texto ya está escrito exacto en pantalla
            if (last?.text != null && last.text == confirmText) return
            addMessage(VoiceMessage(fromUser = false, text = piece.trimStart()))
            assistantTurn = true
        }
    }

    // ------------------------------------------------------------------ eventos de la pantalla

    fun onListening() = _ui.update { it.copy(phase = VoicePhase.LISTENING, partial = "") }
    fun onPartial(text: String) = _ui.update { it.copy(partial = text) }
    fun onLevel(level: Float) = _ui.update { it.copy(level = level) }
    fun onSpeaking() = _ui.update { it.copy(phase = VoicePhase.SPEAKING) }
    fun onIdle() = _ui.update { if (it.phase != VoicePhase.DONE) it.copy(phase = VoicePhase.IDLE, partial = "", level = 0f) else it }

    /** Se tocó una opción en pantalla: es como decirla. */
    fun choose(option: VoiceOption) = onHeard(option.label)

    /** La persona dijo (o escribió) algo. */
    fun onHeard(raw: String) {
        val heard = raw.trim()
        if (heard.isEmpty() || busy || _ui.value.phase == VoicePhase.DONE) return
        // En vivo, lo escrito o tocado entra a la misma conversación
        if (_ui.value.live) {
            audio?.flush()
            flushUserTurn()
            heardSinceSummary += " $heard"
            heardTurn = heard
            addMessage(VoiceMessage(fromUser = true, text = heard))
            _ui.update { it.copy(options = emptyList(), phase = VoicePhase.THINKING) }
            session?.send(LiveProtocol.text(heard))
            keepAlive()
            return
        }
        addMessage(VoiceMessage(fromUser = true, text = heard))
        _ui.update { it.copy(partial = "", options = emptyList(), phase = VoicePhase.THINKING) }
        if (VoiceBrain.isCancel(heard)) {
            finishWith(AppText.get(R.string.voice_cancelled))
            return
        }
        // En la confirmación, un «sí» o «no» claro no necesita a la IA
        if (confirmText != null) {
            when (VoiceBrain.quickYesNo(heard)) {
                true -> { create(); return }
                false -> { confirmText = null; say(AppText.get(R.string.voice_what_change), listen = true); return }
                null -> Unit
            }
        }
        // ¿Pidió ayuda o información? Se responde con sus datos reales, sin la IA
        LocalVoiceParser.help(heard)?.let { help ->
            say(helpText(help), listen = true)
            return
        }
        busy = true
        viewModelScope.launch {
            try {
                val p = understand(heard)
                busy = false
                if (!p.hasData && p.intent !in listOf("cancel", "confirm_yes", "confirm_no")) {
                    // Ni la IA ni el intérprete local sacaron nada: se explica cómo decirlo
                    say(AppText.get(R.string.voice_not_understood) + " " + helpText(VoiceHelp.HOW), listen = true)
                    return@launch
                }
                when (p.intent) {
                    "cancel" -> { finishWith(AppText.get(R.string.voice_cancelled)); return@launch }
                    "confirm_yes" -> if (confirmText != null) { create(); return@launch }
                    "confirm_no" -> if (confirmText != null) {
                        confirmText = null
                        say(AppText.get(R.string.voice_what_change), listen = true)
                        return@launch
                    }
                }
                draft = VoiceBrain.merge(draft, p, pending, heard)
                confirmText = null
                advance()
            } catch (e: Exception) {
                busy = false
                say(AppText.get(R.string.voice_error_retry, e.friendlyMessage()), listen = true)
            }
        }
    }

    /**
     * Entiende una frase: primero la IA; si tarda, falla o no saca nada útil, el intérprete local
     * del celular. Así la conversación no se corta nunca por la red o por la IA.
     */
    private suspend fun understand(heard: String): VoiceParse {
        val local = LocalVoiceParser.parse(heard, pending?.field, LocalDate.now(ZoneId.of("America/Lima")))
        val ai = runCatching {
            container.voice.parse(heard, confirmText ?: pending?.text, pending?.options.orEmpty().map { it.label })
        }.getOrNull()
        return when {
            ai == null || ai.error != null -> local
            !ai.hasData && ai.intent == "other" -> local
            else -> ai
        }
    }

    /** Ayuda hablada con ejemplos reales (sus equipos y academias) y la pregunta que estaba pendiente. */
    private fun helpText(help: VoiceHelp): String {
        val w = world
        val teams = w?.myTeams.orEmpty()
        val again = pending?.text ?: AppText.get(R.string.voice_ask_home)
        val body = when (help) {
            VoiceHelp.MY_TEAMS -> AppText.get(R.string.voice_help_teams, teams.joinToString(", ") { listOfNotNull(it.name, it.category).joinToString(" ") })
            VoiceHelp.ACADEMIES -> AppText.get(R.string.voice_help_academies, w?.academies.orEmpty().take(8).joinToString(", ") { it.name })
            VoiceHelp.HOW -> AppText.get(
                R.string.voice_help_how,
                teams.firstOrNull()?.let { listOfNotNull(it.name, it.category).joinToString(" ") } ?: "mi equipo",
                w?.academies?.firstOrNull()?.name ?: "otra academia",
            )
        }
        return "$body $again"
    }

    // ------------------------------------------------------------------ conversación

    /** Modo normal: resuelve el siguiente paso y lo dice. */
    private suspend fun advance() {
        when (val step = resolveStep()) {
            is VoiceStep.Ask -> say(step.text, listen = true)
            is VoiceStep.Confirm -> say(step.text, listen = true)
            else -> Unit
        }
    }

    /** Resuelve lo que se pueda; si faltan rivales los trae; y devuelve la siguiente pregunta o el resumen. */
    private suspend fun resolveStep(): VoiceStep? {
        var w = world ?: return null
        repeat(6) {   // como mucho unas pocas cargas de rivales seguidas
            // Si cambió mi equipo, los rivales posibles (por división) son otros
            if (draft.homeTeamId != rivalsForHome) {
                w = w.copy(rivals = emptyMap())
                rivalsForHome = draft.homeTeamId
            }
            val (d, step) = VoiceBrain.next(draft, w, LocalDateTime.now(ZoneId.of("America/Lima")))
            draft = d
            when (step) {
                is VoiceStep.LoadRivals -> {
                    val home = draft.homeTeamId ?: return null
                    val loaded = step.academyIds.associateWith { academy ->
                        runCatching { container.challenges.rivalTeams(home, academy) }.getOrDefault(emptyList())
                    }
                    w = w.copy(rivals = w.rivals + loaded)
                    world = w
                }
                is VoiceStep.Ask -> {
                    world = w
                    pending = step
                    _ui.update { it.copy(options = step.options) }
                    return step
                }
                is VoiceStep.Confirm -> {
                    world = w
                    pending = null
                    confirmText = step.text
                    _ui.update { it.copy(options = listOf(VoiceOption(AppText.get(R.string.voice_yes), "yes"), VoiceOption(AppText.get(R.string.voice_no), "no"))) }
                    return step
                }
            }
        }
        return null
    }

    /** Crea el partido (o envía el desafío / la propuesta) con lo confirmado. Devuelve el resultado y qué decir. */
    private suspend fun createNow(): Pair<VoiceResult, String> {
        val w = world ?: error("sin datos")
        val d = draft
        val start = LocalDateTime.of(d.date, d.time).atZone(ZoneId.systemDefault()).toOffsetDateTime().toString()
        val venue = d.venue?.takeIf { it.isNotBlank() }
        val path = VoiceBrain.route(d, w)
        val id = if (path == VoicePath.DIRECT) {
            container.matches.createMatch(
                homeTeamId = d.homeTeamId!!, awayTeamId = d.awayTeamId, awayExternalName = null,
                formatPlayers = d.format!!, halfMinutes = d.minutes!!, scheduledAtIso = start,
                venue = venue, visibility = "followers", externalRoster = emptyList(),
            )
        } else {
            container.challenges.create(d.homeTeamId!!, d.awayTeamId!!, d.format!!, d.minutes!!, start, venue, "followers")
        }
        // 1 uso de IA por partido creado por voz (si falla, el partido igual ya existe)
        runCatching { container.voice.recordUsage(if (path == VoicePath.DIRECT) id else null) }
        val result = if (path == VoicePath.DIRECT) VoiceResult.Match(id) else VoiceResult.Sent
        return result to when (path) {
            VoicePath.DIRECT -> AppText.get(R.string.voice_done_direct)
            VoicePath.CHALLENGE -> AppText.get(R.string.voice_done_challenge)
            VoicePath.PROPOSAL -> AppText.get(R.string.voice_done_proposal)
        }
    }

    /** Modo normal: crea, lo dice y termina. */
    private fun create() {
        busy = true
        _ui.update { it.copy(phase = VoicePhase.THINKING, options = emptyList()) }
        viewModelScope.launch {
            try {
                val (result, done) = createNow()
                busy = false
                addMessage(VoiceMessage(false, done))
                _ui.update { it.copy(phase = VoicePhase.DONE, result = result) }
                _speech.trySend(Speech(done, listenAfter = false))
            } catch (e: Exception) {
                busy = false
                confirmText = null
                // El servidor rechazó algo (por ejemplo, ya hay un desafío pendiente): se explica y se sigue
                say(AppText.get(R.string.voice_create_failed, e.friendlyMessage()), listen = true)
            }
        }
    }

    // ------------------------------------------------------------------ utilidades

    private fun say(text: String, listen: Boolean) {
        addMessage(VoiceMessage(fromUser = false, text = text))
        _speech.trySend(Speech(text, listen))
    }

    private fun finishWith(text: String) {
        addMessage(VoiceMessage(fromUser = false, text = text))
        _ui.update { it.copy(phase = VoicePhase.DONE, options = emptyList()) }
        _speech.trySend(Speech(text, listenAfter = false))
    }

    private fun addMessage(m: VoiceMessage) = _ui.update { it.copy(messages = it.messages + m) }

}
