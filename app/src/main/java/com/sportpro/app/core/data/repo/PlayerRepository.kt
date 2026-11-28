package com.sportpro.app.core.data.repo

import com.sportpro.app.core.data.FollowResult
import com.sportpro.app.core.data.LikeResult
import com.sportpro.app.core.data.PlayerProfile
import com.sportpro.app.core.data.decodeScalar
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Perfil público del jugador, seguir jugadores y «me gusta» en comentarios (migración 026). */
class PlayerRepository(private val client: SupabaseClient) {

    suspend fun profile(playerId: String): PlayerProfile =
        client.postgrest.rpc("player_profile", buildJsonObject { put("p_player", playerId) }).decodeScalar()

    suspend fun toggleFollow(playerId: String): FollowResult =
        client.postgrest.rpc("toggle_player_follow", buildJsonObject { put("p_player", playerId) }).decodeScalar()

    /** Datos físicos. Los puede cambiar el apoderado, el entrenador o el jugador mayor de edad. */
    suspend fun updateBody(playerId: String, heightCm: Double?, weightKg: Double?, sex: String?, foot: String?) {
        client.postgrest.rpc("player_body_update", buildJsonObject {
            put("p_player", playerId)
            put("p_height_cm", heightCm)
            put("p_weight_kg", weightKg)
            put("p_sex", sex)
            put("p_foot", foot)
        })
    }

    /** Mis contadores: a cuántos sigo, cuántos me siguen y «me gusta» de mis comentarios. */
    suspend fun myCounts(): com.sportpro.app.core.data.ProfileCounts =
        client.postgrest.rpc("my_profile_counts").decodeScalar()

    suspend fun toggleCommentLike(commentId: String): LikeResult =
        client.postgrest.rpc("toggle_comment_like", buildJsonObject { put("p_comment", commentId) }).decodeScalar()
}
