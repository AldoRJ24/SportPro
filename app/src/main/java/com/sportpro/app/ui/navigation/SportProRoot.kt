package com.sportpro.app.ui.navigation
import com.sportpro.app.ui.update.UpdateGate
import androidx.compose.ui.res.stringResource
import com.sportpro.app.R

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import com.sportpro.app.ui.components.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.sportpro.app.SportProApp
import com.sportpro.app.core.AppContainer
import com.sportpro.app.core.GuestMode
import com.sportpro.app.core.InviteLinks
import com.sportpro.app.core.PostLinks
import com.sportpro.app.ui.auth.AuthViewModel
import com.sportpro.app.ui.auth.LoginScreen
import com.sportpro.app.ui.auth.RegisterScreen
import com.sportpro.app.ui.family.GuardianLinkScreen
import com.sportpro.app.ui.components.AppSkeleton
import com.sportpro.app.ui.session.SessionState
import com.sportpro.app.ui.session.SessionViewModel

val LocalAppContainer = staticCompositionLocalOf<AppContainer> { error("AppContainer no disponible") }

/**
 * Raíz de la app: decide qué mostrar según la sesión (las «puertas»):
 * - sin configuración (local.properties) → aviso;
 * - cargando → silueta (skeleton) de Inicio; sin sesión → login / registro;
 * - con sesión: si es un jugador menor sin apoderado aprobado → solo la pantalla de vínculo;
 *   en otro caso → MainShell (menú principal con pestañas).
 */
@Composable
fun SportProRoot() {
    val app = LocalContext.current.applicationContext as SportProApp
    val container = app.container
    // La actualización obligatoria va antes que todo, incluso sin sesión
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { UpdateGate {
        if (container == null) {
            MisconfiguredScreen()
            return@UpdateGate
        }
        CompositionLocalProvider(LocalAppContainer provides container) {
            val session: SessionViewModel = viewModel { SessionViewModel(container) }
            val state by session.state.collectAsStateWithLifecycle()
            val ctx by session.context.collectAsStateWithLifecycle()
            val ctxError by session.contextError.collectAsStateWithLifecycle()
            // Se registró desde una publicación que miraba como invitado: vuelve a ella
            LaunchedEffect(state) {
                if (state is SessionState.SignedIn) pendingReturn?.let { pendingReturn = null; PostLinks.offerId(it) }
            }
            when (state) {
                SessionState.Loading -> AppSkeleton()
                SessionState.SignedOut -> {
                    // Un enlace compartido se puede mirar sin cuenta
                    val guest by GuestMode.on.collectAsStateWithLifecycle()
                    val shared by PostLinks.pending.collectAsStateWithLifecycle()
                    LaunchedEffect(shared) { if (shared != null) GuestMode.set(true) }
                    if (guest) GuestShell(container) else AuthNav(container)
                }
                is SessionState.SignedIn -> when {
                    ctx == null && ctxError != null -> ContextErrorScreen(ctxError!!, session)
                    ctx == null -> AppSkeleton()
                    // Jugador menor sin apoderado aprobado: no entra a ningún apartado (migración 003)
                    ctx?.account?.needsGuardian == true -> GuardianLinkScreen(session)
                    else -> MainShell(session)
                }
            }
        }
    } }
}

/** Navegación sin sesión: login ↔ registro. Si llega un QR de invitación, abre el registro con el código ya validado. */
@Composable
private fun AuthNav(container: AppContainer) {
    val nav = rememberNavController()
    val vm: AuthViewModel = viewModel { AuthViewModel(container) }
    val pendingInvite by InviteLinks.pending.collectAsStateWithLifecycle()
    // QR escaneado con la cámara del teléfono → registro con la invitación ya validada
    LaunchedEffect(pendingInvite) {
        val code = InviteLinks.consume()
        if (code != null) {
            vm.applyInvite(code)
            nav.navigate(RegisterRoute) { launchSingleTop = true }
        }
    }
    NavHost(
        nav, startDestination = LoginRoute,
        enterTransition = { ScreenMotion.pushEnter },
        exitTransition = { ScreenMotion.pushExit },
        popEnterTransition = { ScreenMotion.popEnter },
        popExitTransition = { ScreenMotion.popExit },
        predictivePopEnterTransition = { edge -> ScreenMotion.gestureEnter(edge) },
        predictivePopExitTransition = { edge -> ScreenMotion.gestureExit(edge) },
    ) {
        composable<LoginRoute> { LoginScreen(vm, onRegister = { nav.navigate(RegisterRoute) }, onGuest = { GuestMode.set(true) }) }
        composable<RegisterRoute> { RegisterScreen(vm, onBackToLogin = { nav.popBackStack() }) }
    }
}

@Composable
private fun ContextErrorScreen(message: String, session: SessionViewModel) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, androidx.compose.ui.Alignment.CenterVertically),
    ) {
        Text(stringResource(R.string.sport_pro_root_no_se_pudo_cargar_tu), style = MaterialTheme.typography.headlineSmall)
        Text(message)
        Button(onClick = { session.refreshContext() }) { Text(stringResource(R.string.sport_pro_root_reintentar)) }
        TextButton(onClick = { session.signOut() }) { Text(stringResource(R.string.sport_pro_root_cerrar_sesion)) }
    }
}

@Composable
private fun MisconfiguredScreen() {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center) {
        Text(stringResource(R.string.sport_pro_root_falta_configuracion), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.sport_pro_root_agrega_supabase_url_y_supabase))
    }
}
