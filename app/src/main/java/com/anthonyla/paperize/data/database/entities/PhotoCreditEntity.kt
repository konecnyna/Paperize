package com.anthonyla.paperize.data.database.entities

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey

@Entity(
    tableName = "photo_credits",
    foreignKeys = [
        ForeignKey(
            entity = WallpaperEntity::class,
            parentColumns = ["id"],
            childColumns = ["wallpaperId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class PhotoCreditEntity(
    @PrimaryKey
    val wallpaperId: String,
    val unsplashId: String,
    val photographer: String,
    val photographerUrl: String,
    val photoUrl: String
)
