package com.anthonyla.paperize.domain.model

data class PhotoCredit(
    val unsplashId: String,
    val photographer: String,
    val photographerUrl: String,
    val photoUrl: String
)

/** A photo saved under [uri], ready to join its rule's album. */
data class SavedPhoto(val uri: String, val credit: PhotoCredit, val glare: Float? = null)

data class UnmeasuredPhoto(val wallpaperId: String, val uri: String)

enum class SeasonalOutcome { READY, NO_KEY, NETWORK_ERROR, HTTP_ERROR, RATE_LIMITED, NO_RESULTS }

data class SeasonalStatus(
    val outcome: SeasonalOutcome,
    val query: String?,
    val httpCode: Int?,
    val at: Long
)
