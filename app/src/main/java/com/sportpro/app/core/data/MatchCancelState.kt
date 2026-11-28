package com.sportpro.app.core.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Estado de cancelación de un partido (migración 027), tal como lo devuelve match_cancel_state. */
@Serializable
data class MatchCancelState(
    @SerialName("can_cancel") val canCancel: Boolean = false,
    @SerialName("needs_agreement") val needsAgreement: Boolean = false,
    val pending: Boolean = false,
    val reason: String? = null,
    @SerialName("requested_by_name") val requestedByName: String? = null,
    @SerialName("requested_by_me") val requestedByMe: Boolean = false,
    @SerialName("can_respond") val canRespond: Boolean = false,
)
