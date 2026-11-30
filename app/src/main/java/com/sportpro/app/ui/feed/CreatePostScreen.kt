package com.sportpro.app.ui.feed

import com.sportpro.app.core.data.AppMessageException
import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.sportpro.app.R
import com.sportpro.app.core.AppContainer
import com.sportpro.app.core.AppText
import com.sportpro.app.core.data.PostAudience
import com.sportpro.app.core.data.PostMedia
import com.sportpro.app.core.data.PublicProfile
import com.sportpro.app.core.data.friendlyMessage
import com.sportpro.app.core.media.clearUploadDir
import com.sportpro.app.core.media.isVideo
import com.sportpro.app.core.media.preparePhoto
import com.sportpro.app.core.media.prepareVideo
import com.sportpro.app.ui.components.Avatar
import com.sportpro.app.ui.components.Button
import com.sportpro.app.ui.components.FilterChip
import com.sportpro.app.ui.components.GroupedSection
import com.sportpro.app.ui.components.SpScaffold
import com.sportpro.app.ui.components.Switch
import com.sportpro.app.ui.navigation.LocalAppContainer
import com.sportpro.app.ui.theme.rememberHaptics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

const val MAX_POST_PHOTOS = 5

/** Una historia en video dura 60 s como máximo (con un pequeño margen). */
const val MAX_STORY_MS = 61_000

/** Club en cuyo nombre puedo publicar y los equipos míos de ese club. */
data class PublishAs(val academyId: String, val academy: String, val teams: List<Pair<String, String>>)

data class CreatePostUi(
    val loading: Boolean = true,
    val places: List<PublishAs> = emptyList(),
    /** null = no se está publicando. */
    val step: String? = null,
    val progress: Float? = null,
    val done: Boolean = false,
    val message: String? = null,
)

/** Prepara los archivos, los sube y crea la publicación. Si algo falla, limpia lo que ya había subido. */
class CreatePostViewModel(private val container: AppContainer, private val userId: String, private val adminTeams: Map<String, List<Pair<String, String>>>) : ViewModel() {
    private val _ui = MutableStateFlow(CreatePostUi())
    val ui: StateFlow<CreatePostUi> = _ui.asStateFlow()
    private var job: Job? = null

    init { load() }

    fun load() {
        viewModelScope.launch {
            try {
                val me: PublicProfile = container.profiles.profile("user", userId)
                val places = me.roles.groupBy { it.academyId }.map { (id, roles) ->
                    // El administrador publica para cualquier equipo del club; el DT, para los suyos
                    val teams = if (roles.any { it.role == "adm" }) adminTeams[id].orEmpty() else roles.flatMap { r -> r.teams.map { it.id to it.name } }
                    PublishAs(id, roles.first().academy, teams.distinct())
                }
                _ui.update { it.copy(loading = false, places = places) }
            } catch (e: Exception) {
                _ui.update { it.copy(loading = false, message = e.friendlyMessage()) }
            }
        }
    }

    fun publish(context: Context, place: PublishAs, teamId: String?, audience: PostAudience, text: String, uris: List<Uri>, comments: Boolean, consent: Boolean) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        job = viewModelScope.launch {
            val postId = UUID.randomUUID().toString()
            val uploaded = mutableListOf<String>()
            try {
                _ui.update { it.copy(step = AppText.get(R.string.post_step_preparing), progress = null) }
                val media = uris.mapIndexed { i, uri ->
                    val ready = if (isVideo(app, uri)) {
                        prepareVideo(app, uri, "$postId-$i") { p -> _ui.update { it.copy(step = AppText.get(R.string.post_step_compressing), progress = p) } }
                    } else {
                        preparePhoto(app, uri, "$postId-$i")
                    }
                    _ui.update { it.copy(step = AppText.get(R.string.post_step_uploading), progress = 0f) }
                    val ext = if (ready.video) "mp4" else "jpg"
                    val path = container.feed.uploadMedia(postId, "$i.$ext", ready.file, ready.video) { p ->
                        _ui.update { it.copy(progress = if (ready.video) p else (i + p) / uris.size) }
                    }
                    uploaded += path
                    val thumb = container.feed.uploadMedia(postId, "$i-thumb.jpg", ready.thumb, video = false) {}
                    uploaded += thumb
                    PostMedia(if (ready.video) "video" else "image", path, thumb, ready.width, ready.height, ready.durationMs)
                }
                _ui.update { it.copy(step = AppText.get(R.string.post_step_publishing), progress = null) }
                container.feed.create(postId, place.academyId, teamId, audience, text.trim(), media, comments, consent)
                _ui.update { it.copy(step = null, done = true) }
            } catch (e: CancellationException) {
                withContext(NonCancellable) { container.feed.discardMedia(uploaded) }
                _ui.update { it.copy(step = null) }
                throw e
            } catch (e: Exception) {
                container.feed.discardMedia(uploaded)
                _ui.update { it.copy(step = null, message = e.friendlyMessage()) }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { clearUploadDir(app) }
            }
        }
    }

    /** Historia: un solo archivo, se ve 24 horas. */
    fun publishStory(context: Context, place: PublishAs, teamId: String?, audience: PostAudience, caption: String, uri: Uri, consent: Boolean) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        job = viewModelScope.launch {
            val id = UUID.randomUUID().toString()
            val uploaded = mutableListOf<String>()
            try {
                _ui.update { it.copy(step = AppText.get(R.string.post_step_preparing), progress = null) }
                container.feed.purgeOldStories()
                val ready = if (isVideo(app, uri)) {
                    prepareVideo(app, uri, id) { p -> _ui.update { it.copy(step = AppText.get(R.string.post_step_compressing), progress = p) } }
                } else {
                    preparePhoto(app, uri, id)
                }
                if ((ready.durationMs ?: 0) > MAX_STORY_MS) throw AppMessageException(AppText.get(R.string.story_too_long))
                _ui.update { it.copy(step = AppText.get(R.string.post_step_uploading), progress = 0f) }
                val path = container.feed.uploadMedia(id, if (ready.video) "0.mp4" else "0.jpg", ready.file, ready.video) { p -> _ui.update { it.copy(progress = p) } }
                uploaded += path
                val thumb = container.feed.uploadMedia(id, "0-thumb.jpg", ready.thumb, video = false) {}
                uploaded += thumb
                container.feed.createStory(
                    id, place.academyId, teamId, audience, caption.trim(),
                    PostMedia(if (ready.video) "video" else "image", path, thumb, ready.width, ready.height, ready.durationMs), consent,
                )
                _ui.update { it.copy(step = null, done = true) }
            } catch (e: CancellationException) {
                withContext(NonCancellable) { container.feed.discardMedia(uploaded) }
                _ui.update { it.copy(step = null) }
                throw e
            } catch (e: Exception) {
                container.feed.discardMedia(uploaded)
                _ui.update { it.copy(step = null, message = e.friendlyMessage()) }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { clearUploadDir(app) }
            }
        }
    }

    fun cancel() {
        job?.cancel()
    }

    fun consumeMessage() = _ui.update { it.copy(message = null) }
}

/**
 * Nueva publicación: texto, hasta 5 fotos o un video; en nombre de qué club y quién la puede ver.
 * [adminTeams]: equipos que administro, por club.
 */
@Composable
fun CreatePostScreen(
    userId: String,
    userName: String,
    userAvatar: String?,
    adminTeams: Map<String, List<Pair<String, String>>>,
    /** true = historia de 24 horas (una foto o un video y un texto corto). */
    story: Boolean,
    onBack: () -> Unit,
    onPublished: () -> Unit,
) {
    val container = LocalAppContainer.current
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val vm: CreatePostViewModel = viewModel { CreatePostViewModel(container, userId, adminTeams) }
    val ui by vm.ui.collectAsStateWithLifecycle()
    val snack = remember { SnackbarHostState() }
    var text by rememberSaveable { mutableStateOf("") }
    var uris by rememberSaveable { mutableStateOf<List<Uri>>(emptyList()) }
    var placeId by rememberSaveable { mutableStateOf<String?>(null) }
    var audience by rememberSaveable { mutableStateOf(PostAudience.PUBLIC) }
    var teamId by rememberSaveable { mutableStateOf<String?>(null) }
    var comments by rememberSaveable { mutableStateOf(true) }
    var consent by rememberSaveable { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    LaunchedEffect(ui.message) { ui.message?.let { haptics.reject(); snack.showSnackbar(it); vm.consumeMessage() } }
    LaunchedEffect(ui.done) { if (ui.done) { haptics.confirm(); onPublished() } }

    val place = ui.places.firstOrNull { it.academyId == placeId } ?: ui.places.firstOrNull()
    val team = place?.teams?.firstOrNull { it.first == teamId }
    val busy = ui.step != null
    val ready = place != null && (uris.isNotEmpty() || (!story && text.isNotBlank())) &&
        (uris.isEmpty() || consent) && (audience != PostAudience.TEAM || team != null)

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_POST_PHOTOS)) { picked ->
        if (picked.isEmpty()) return@rememberLauncherForActivityResult
        val video = picked.firstOrNull { isVideo(context, it) }
        // Un video va solo; las fotos, hasta 5
        uris = if (story) listOf(picked.first()) else if (video != null) listOf(video) else (uris.filterNot { isVideo(context, it) } + picked).distinct().take(MAX_POST_PHOTOS)
    }
    val leave = { if (busy || text.isNotBlank() || uris.isNotEmpty()) leaving = true else onBack() }
    BackHandler { leave() }

    SpScaffold(title = stringResource(if (story) R.string.story_create else R.string.post_create), onBack = { leave() }, snackbarHostState = snack) { pad ->
        Column(
            Modifier.padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Avatar(userName, userAvatar, size = 44.dp)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(userName, style = MaterialTheme.typography.titleSmall)
                    place?.let { Text(it.academy, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
            TextField(
                value = text,
                onValueChange = { text = it.take(if (story) 200 else 2200) },
                placeholder = { Text(stringResource(if (story) R.string.story_text_hint else R.string.post_text_hint)) },
                enabled = !busy,
                shape = RoundedCornerShape(16.dp),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 110.dp),
            )
            if (!story) TokenSuggestions(text, { text = it.take(2200) })
            if (uris.isNotEmpty()) {
                LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    itemsIndexed(uris, key = { _, u -> u.toString() }) { _, uri ->
                        PickedPreview(uri, enabled = !busy) { uris = uris - uri }
                    }
                }
            }
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(
                    onClick = { haptics.select(); picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(painterResource(R.drawable.ic_image), null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.post_add_photos))
                }
                OutlinedButton(
                    onClick = { haptics.select(); picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)) },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(painterResource(R.drawable.ic_videocam), null, Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.post_add_video))
                }
            }
            Text(
                stringResource(if (story) R.string.story_media_hint else R.string.post_media_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )

            // En nombre de qué club (solo si hay más de uno)
            if (ui.places.size > 1) {
                Label(stringResource(R.string.post_as))
                ChipRow {
                    ui.places.forEach { p ->
                        FilterChip(selected = p == place, onClick = { placeId = p.academyId; teamId = null }, label = { Text(p.academy) }, enabled = !busy)
                    }
                }
            }
            Label(stringResource(R.string.post_audience))
            ChipRow {
                PostAudience.entries.forEach { a ->
                    if (a != PostAudience.TEAM || place?.teams.orEmpty().isNotEmpty()) {
                        FilterChip(selected = audience == a, onClick = { audience = a }, label = { Text(audienceLabel(a.code)) }, enabled = !busy)
                    }
                }
            }
            Text(
                stringResource(
                    when (audience) {
                        PostAudience.PUBLIC -> R.string.post_audience_public_hint
                        PostAudience.FOLLOWERS -> R.string.post_audience_followers_hint
                        PostAudience.CLUB -> R.string.post_audience_club_hint
                        PostAudience.TEAM -> R.string.post_audience_team_hint
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            if (audience == PostAudience.TEAM) {
                ChipRow {
                    place?.teams.orEmpty().forEach { (id, name) ->
                        FilterChip(selected = id == teamId, onClick = { teamId = id }, label = { Text(name) }, enabled = !busy)
                    }
                }
            }
            if (!story) GroupedSection {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.post_allow_comments), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    Switch(checked = comments, onCheckedChange = { comments = it }, enabled = !busy)
                }
            }
            if (uris.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(RoundedCornerShape(12.dp))
                        .clickable(enabled = !busy) { haptics.toggle(!consent); consent = !consent }.padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = consent, onCheckedChange = { consent = it }, enabled = !busy)
                    Text(stringResource(R.string.post_consent), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (busy) {
                Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(ui.step.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                    val p = ui.progress
                    if (p == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ p }, Modifier.fillMaxWidth())
                }
            }
            Button(
                onClick = {
                    val teamSel = team?.first?.takeIf { audience == PostAudience.TEAM }
                    place?.let { if (story) vm.publishStory(context, it, teamSel, audience, text, uris.first(), consent) else vm.publish(context, it, teamSel, audience, text, uris, comments, consent) }
                },
                enabled = ready && !busy,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(52.dp),
            ) { Text(stringResource(R.string.post_card_publicar)) }
        }
    }
    if (leaving) {
        AlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text(stringResource(R.string.post_leave_title)) },
            text = { Text(stringResource(if (busy) R.string.post_leave_uploading else R.string.post_leave_body)) },
            confirmButton = { TextButton(onClick = { leaving = false; vm.cancel(); onBack() }) { Text(stringResource(R.string.post_leave_yes)) } },
            dismissButton = { TextButton(onClick = { leaving = false }) { Text(stringResource(R.string.post_leave_no)) } },
        )
    }
}

@Composable
private fun Label(text: String) =
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(horizontal = 16.dp))

@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

/** Vista previa de lo elegido (en un video, su primer cuadro), con «x» para quitarlo. */
@Composable
private fun PickedPreview(uri: Uri, enabled: Boolean, onRemove: () -> Unit) {
    val context = LocalContext.current
    val video = remember(uri) { isVideo(context, uri) }
    val image by produceState<ImageBitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            runCatching { context.contentResolver.loadThumbnail(uri, android.util.Size(480, 480), null).asImageBitmap() }.getOrNull()
        }
    }
    Box(Modifier.size(132.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.outlineVariant)) {
        image?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
        if (video) {
            Icon(
                Icons.Filled.PlayArrow, null, tint = Color.White,
                modifier = Modifier.align(Alignment.Center).size(44.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f)).padding(8.dp),
            )
        }
        if (enabled) {
            Icon(
                Icons.Filled.Close, contentDescription = stringResource(R.string.photo_remove), tint = Color.White,
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(28.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).clickable(onClick = onRemove).padding(5.dp),
            )
        }
    }
}
