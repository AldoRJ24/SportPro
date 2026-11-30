package com.sportpro.app.core.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// ---------------- Perfil del jugador (migración 026) ----------------
// Lo arma el servidor con player_profile: los datos privados de un menor (edad, físico, foto,
// apellido completo) solo llegan a su apoderado, su staff o él mismo.

@Serializable
data class PlayerProfileTeam(
    @SerialName("team_id") val teamId: String,
    val name: String,
    val category: String? = null,
    val jersey: Int? = null,
    val academy: String? = null,
    val crest: String? = null,
)

@Serializable
data class PlayerProfileStats(
    val goals: Int = 0,
    val assists: Int = 0,
    @SerialName("yellow_cards") val yellowCards: Int = 0,
    @SerialName("red_cards") val redCards: Int = 0,
    val saves: Int = 0,
)

@Serializable
data class PlayerRecord(val played: Int = 0, val wins: Int = 0, val draws: Int = 0, val losses: Int = 0)

@Serializable
data class PlayerBody(
    @SerialName("height_cm") val heightCm: Double? = null,
    @SerialName("weight_kg") val weightKg: Double? = null,
    /** M, F o X */
    val sex: String? = null,
    /** right, left o both */
    val foot: String? = null,
)

@Serializable
data class PlayerProfile(
    val id: String,
    val name: String,
    val photo: String? = null,
    val position: String? = null,
    val age: Int? = null,
    @SerialName("is_minor") val isMinor: Boolean = true,
    @SerialName("has_account") val hasAccount: Boolean = false,
    @SerialName("is_me") val isMe: Boolean = false,
    val teams: List<PlayerProfileTeam> = emptyList(),
    val stats: PlayerProfileStats = PlayerProfileStats(),
    val record: PlayerRecord = PlayerRecord(),
    /** % de partidos ganados (null = aún no jugó partidos finalizados). */
    @SerialName("win_rate") val winRate: Int? = null,
    val followers: Int = 0,
    /** A cuántos jugadores, equipos y academias sigue (null = el jugador no tiene cuenta). */
    val following: Int? = null,
    /** «Me gusta» que recibieron sus comentarios. */
    val likes: Int = 0,
    @SerialName("i_follow") val iFollow: Boolean = false,
    @SerialName("can_edit") val canEdit: Boolean = false,
    /** null = no tengo permiso para ver sus datos físicos (menor de otra familia). */
    val body: PlayerBody? = null,
)

@Serializable
data class FollowResult(val following: Boolean = false, val followers: Int = 0)

/** Contadores del perfil (migración 028). */
@Serializable
data class ProfileCounts(
    val following: Int = 0,
    val followers: Int = 0,
    val likes: Int = 0,
    val posts: Int = 0,
    val bio: String? = null,
    /** Puedo publicar (entrenador o administrador de un club). Migración 032. */
    @SerialName("can_publish") val canPublish: Boolean = false,
)
