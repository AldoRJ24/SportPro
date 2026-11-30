package com.sportpro.app.core

import com.sportpro.app.core.data.repo.ChatRepository
import com.sportpro.app.core.chat.ChatOutbox
import com.sportpro.app.SportProApp
import android.content.Context
import com.sportpro.app.SupabaseProvider
import com.sportpro.app.core.data.offline.PendingEventQueue
import com.sportpro.app.core.data.repo.AccountRepository
import com.sportpro.app.core.data.repo.AuthRepository
import com.sportpro.app.core.data.repo.ChallengeRepository
import com.sportpro.app.core.data.repo.SubscriptionRepository
import com.sportpro.app.core.data.repo.VoiceRepository
import com.sportpro.app.core.data.repo.CalendarRepository
import com.sportpro.app.core.data.repo.PlayerRepository
import com.sportpro.app.core.data.repo.ProfileRepository
import com.sportpro.app.core.data.repo.ClubRepository
import com.sportpro.app.core.data.repo.DocumentRepository
import com.sportpro.app.core.data.repo.FeeRepository
import com.sportpro.app.core.data.repo.FeedRepository
import com.sportpro.app.core.data.repo.MatchRepository
import com.sportpro.app.core.data.repo.TryoutRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

 /**
  * Contenedor de dependencias manual (simple y explícito; sin anotaciones ni Hilt).
  * Una sola instancia por proceso, creada en [com.sportpro.app.SportProApp].
  * Las pantallas lo obtienen con LocalAppContainer y se lo pasan a sus ViewModels.
  * appScope vive más que las pantallas: la cola sin conexión sigue enviando aunque cierres el partido.
  */
class AppContainer(context: Context) {
    val app: SportProApp = context.applicationContext as SportProApp
    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = SupabaseProvider.client

    val auth: AuthRepository = AuthRepository(client)
    val club: ClubRepository = ClubRepository(client)
    val matches: MatchRepository = MatchRepository(client)
    val account: AccountRepository = AccountRepository(client)
    val feed: FeedRepository = FeedRepository(client)
    val fees: FeeRepository = FeeRepository(client)
    val documents: DocumentRepository = DocumentRepository(client)
    val tryouts: TryoutRepository = TryoutRepository(client)
    val challenges: ChallengeRepository = ChallengeRepository(client)
    val subscriptions: SubscriptionRepository = SubscriptionRepository(client)
    val voice: VoiceRepository = VoiceRepository(client)
    val calendar: CalendarRepository = CalendarRepository(client)
    val players: PlayerRepository = PlayerRepository(client)
    val profiles: ProfileRepository = ProfileRepository(client)
    val chat: ChatRepository = ChatRepository(client)
    /** Mensajes que se están enviando (siguen aunque se salga del chat). */
    val outbox: ChatOutbox = ChatOutbox(this)
    val queue: PendingEventQueue = PendingEventQueue(context.applicationContext, matches, appScope)
}
