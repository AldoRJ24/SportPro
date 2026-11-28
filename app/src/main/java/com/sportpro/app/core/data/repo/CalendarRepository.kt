package com.sportpro.app.core.data.repo

import com.sportpro.app.core.data.TeamEvent
import com.sportpro.app.core.data.decodeRows
import io.github.jan.supabase.SupabaseClient
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Eventos de equipo del calendario (migración 025). Quién puede publicar o cancelar (DT o
 * administración del equipo) y quién los ve (el equipo y sus familias) lo decide el servidor.
 */
class CalendarRepository(private val client: SupabaseClient) {

    suspend fun events(fromIso: String, toIso: String): List<TeamEvent> =
        client.postgrest.rpc("my_team_events", buildJsonObject {
            put("p_from", fromIso)
            put("p_to", toIso)
        }).decodeRows()

    suspend fun create(
        teamId: String, kind: String, title: String, description: String?,
        startsAtIso: String, endsAtIso: String?, location: String?,
    ) {
        client.postgrest.rpc("team_event_create", buildJsonObject {
            put("p_team", teamId)
            put("p_kind", kind)
            put("p_title", title)
            put("p_description", description)
            put("p_starts_at", startsAtIso)
            put("p_ends_at", endsAtIso)
            put("p_location", location)
        })
    }

    suspend fun cancel(eventId: String, reason: String) {
        client.postgrest.rpc("team_event_cancel", buildJsonObject {
            put("p_event", eventId)
            put("p_reason", reason)
        })
    }
}
