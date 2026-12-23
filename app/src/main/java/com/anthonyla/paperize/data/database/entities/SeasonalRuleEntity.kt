package com.anthonyla.paperize.data.database.entities

import androidx.room.Entity
import androidx.room.PrimaryKey

/** Days are "MM-DD" text, as in the import and export JSON. */
@Entity(tableName = "seasonal_rules")
data class SeasonalRuleEntity(
    @PrimaryKey
    val id: String,
    val query: String,
    val fromDay: String,
    val toDay: String,
    val priority: Int,
    val enabled: Boolean
)
