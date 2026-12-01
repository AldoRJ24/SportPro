package com.sportpro.app.ui.navigation

import kotlinx.serialization.Serializable

// Rutas con tipos (Navigation Compose 2.10): cada pantalla es una clase y sus parámetros son sus campos.
@Serializable data object LoginRoute
@Serializable data object RegisterRoute

@Serializable data object HomeRoute
@Serializable data object MatchesRoute
@Serializable data object ExploreRoute
@Serializable data object CalendarRoute
@Serializable data object ProfileRoute

@Serializable data class MatchDetailRoute(val matchId: String)
@Serializable data object CreateMatchRoute
@Serializable data class MatchSetupRoute(val matchId: String)
// Editor de alineación en la cancha (migración 018); side = "home" o "away"
@Serializable data class LineupEditorRoute(val matchId: String, val side: String)
@Serializable data object NotificationsRoute
@Serializable data class SummaryRoute(val matchId: String)
@Serializable data class PlayerStatsRoute(val playerId: String, val name: String)
@Serializable data class TeamStatsRoute(val teamId: String, val name: String)
@Serializable data object AddChildRoute
@Serializable data class TeamRosterRoute(val teamId: String, val name: String)
@Serializable data class InvitesRoute(val kind: String, val academyId: String? = null, val academyName: String? = null)
@Serializable data class AcademyTeamsRoute(val academyId: String, val name: String)
@Serializable data object EditProfileRoute
/** Menú ☰ del perfil: todo lo que no es «lo importante» (administración, planes, ajustes…). */
@Serializable data object ProfileMenuRoute
@Serializable data object JoinTeamRoute

// Mensualidades (migración 008)
@Serializable data object FeesOverviewRoute
@Serializable data class TeamFeesRoute(val teamId: String, val name: String)
// teamId y playerId nulos = «Mis mensualidades» (lo que paga el usuario)
@Serializable data class FeeStatementRoute(val teamId: String? = null, val playerId: String? = null, val title: String? = null)

// Documentos del jugador (migración 009)
// name vacío = se llegó desde una notificación (no se conoce el nombre)
@Serializable data class PlayerDocsRoute(val playerId: String, val name: String = "")
@Serializable data class TeamDocsRoute(val teamId: String, val name: String)

// Ajustes de notificaciones (migración 010)
@Serializable data object NotificationSettingsRoute

// Desafíos entre equipos (migración 015)
@Serializable data object ChallengesRoute

// Avisos de pruebas (migración 011)
@Serializable data object TryoutsRoute
@Serializable data class TryoutDetailRoute(val tryoutId: String)
@Serializable data object CreateTryoutRoute

// Planes de la academia (migración 023). required = la academia aún no eligió plan
@Serializable data class SubscriptionRoute(val academyId: String, val name: String, val required: Boolean = false)

// Modo manos libres: crear un partido conversando (migración 024)
@Serializable data object VoiceAssistantRoute

// Publicaciones (migración 031): crear y ver una sola
@Serializable data class CreatePostRoute(val story: Boolean = false)
@Serializable data class StoryRoute(val kind: String, val id: String)
@Serializable data class TagRoute(val tag: String)
@Serializable data object BlockedAccountsRoute

// Mensajes directos (migración 036)
@Serializable data object ChatsRoute
@Serializable data class ChatRoute(val chatId: String)
@Serializable data class PostRoute(val postId: String)

// Perfil público de una persona (user), un club (academy) o un equipo (team). Migración 032
@Serializable data class PublicProfileRoute(val kind: String, val id: String)

// Mis seguidores y a quién sigo (migración 039)
@Serializable data class FollowListRoute(val following: Boolean = false)

// Perfil público de un jugador (migración 026)
@Serializable data class PlayerProfileRoute(val playerId: String)
