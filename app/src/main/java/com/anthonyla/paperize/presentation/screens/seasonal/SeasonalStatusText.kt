package com.anthonyla.paperize.presentation.screens.seasonal

import android.content.Context
import com.anthonyla.paperize.R
import com.anthonyla.paperize.domain.model.SeasonalOutcome
import com.anthonyla.paperize.domain.model.SeasonalStatus

fun statusText(context: Context, status: SeasonalStatus): String {
    val query = status.query.orEmpty()
    return when (status.outcome) {
        SeasonalOutcome.READY -> context.getString(R.string.seasonal_status_ready, query)
        SeasonalOutcome.NO_KEY -> context.getString(R.string.seasonal_status_no_key, query)
        SeasonalOutcome.NETWORK_ERROR -> context.getString(R.string.seasonal_status_network, query)
        SeasonalOutcome.HTTP_ERROR -> context.getString(R.string.seasonal_status_http, query, status.httpCode ?: 0)
        SeasonalOutcome.RATE_LIMITED -> context.getString(R.string.seasonal_status_rate_limited, query)
        SeasonalOutcome.NO_RESULTS -> context.getString(R.string.seasonal_status_no_results, query)
    }
}
