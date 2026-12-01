package com.sportpro.app.core.data.repo

import com.sportpro.app.core.data.decodeRows
import com.sportpro.app.core.data.TagHit
import com.sportpro.app.core.data.PersonHit
import com.sportpro.app.core.data.BlockedPerson
import com.sportpro.app.core.data.FollowEntry
import com.sportpro.app.core.data.FollowResult
import com.sportpro.app.core.data.PublicProfile
import com.sportpro.app.core.data.decodeScalar
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Perfiles públicos de personas, clubes y equipos; seguir y descripción (migración 032). */
class ProfileRepository(private val client: SupabaseClient) {

    /** [kind]: user, academy o team. El servidor solo devuelve datos públicos. */
    suspend fun profile(kind: String, id: String): PublicProfile =
        client.postgrest.rpc("public_profile", buildJsonObject { put("p_kind", kind); put("p_id", id) }).decodeScalar()

    suspend fun toggleFollow(kind: String, id: String): FollowResult =
        client.postgrest.rpc("toggle_follow", buildJsonObject { put("p_kind", kind); put("p_id", id) }).decodeScalar()

    /** Mis seguidores («followers») o a quién sigo («following»). Solo los míos: el servidor no lista los de otros. */
    suspend fun followList(list: String): List<FollowEntry> =
        client.postgrest.rpc("my_follow_list", buildJsonObject { put("p_list", list) }).decodeRows()

    /** Descripción (máx. 160). Vacía = quitarla. El servidor valida permiso, largo y lenguaje. */
    suspend fun setBio(kind: String, id: String, bio: String) {
        client.postgrest.rpc("set_bio", buildJsonObject { put("p_kind", kind); put("p_id", id); put("p_bio", bio) })
    }

    /** Nombre de usuario para las menciones. Devuelve cómo quedó. */
    suspend fun setUsername(username: String): String =
        client.postgrest.rpc("set_username", buildJsonObject { put("p_username", username) }).decodeScalar()

    suspend fun searchPeople(query: String): List<PersonHit> =
        client.postgrest.rpc("search_people", buildJsonObject { put("p_q", query) }).decodeRows()

    /** Hashtags de los últimos 30 días, del más usado al menos usado. */
    suspend fun searchTags(query: String = ""): List<TagHit> =
        client.postgrest.rpc("search_tags", buildJsonObject { put("p_q", query) }).decodeRows()

    /** Id de la persona mencionada (null si no existe o hay un bloqueo). */
    suspend fun resolveUsername(username: String): String? =
        client.postgrest.rpc("resolve_username", buildJsonObject { put("p_username", username) }).decodeScalar()

    /** Bloquear / desbloquear. Devuelve si quedó bloqueada. */
    suspend fun toggleBlock(userId: String): Boolean =
        client.postgrest.rpc("toggle_block", buildJsonObject { put("p_user", userId) }).decodeScalar()

    suspend fun blocks(): List<BlockedPerson> = client.postgrest.rpc("my_blocks").decodeRows()

    /** Descripción en la ficha de un jugador (null si no tiene cuenta o no puedo verla). */
    suspend fun playerBio(playerId: String): String? =
        client.postgrest.rpc("player_bio", buildJsonObject { put("p_player", playerId) }).decodeScalar()
}
