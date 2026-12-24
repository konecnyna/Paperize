package com.anthonyla.paperize.data.database.entities

import androidx.room.Entity

@Entity(tableName = "photo_candidates", primaryKeys = ["albumId", "unsplashId"])
data class PhotoCandidateEntity(
    val albumId: String,
    val unsplashId: String,
    val rawUrl: String,
    val thumbUrl: String,
    val creditName: String,
    val creditUrl: String,
    val photoUrl: String,
    val downloadLocation: String,
    val colorHex: String?,
    val glare: Float?,
    val fetchedAt: Long,
    val usedCount: Int,
    val lastUsedAt: Long?
)
