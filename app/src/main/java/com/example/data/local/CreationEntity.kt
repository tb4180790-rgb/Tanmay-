package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "creations")
data class CreationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: String,
    val prompt: String,
    val enhancedPrompt: String,
    val stylePreset: String,
    val aspectRatio: String,
    val durationSeconds: Int?,
    val seed: Int,
    val mediaPath: String,
    val thumbnailPath: String,
    val hasAudio: Boolean,
    val hasCaptions: Boolean,
    val scenesJson: String,
    val usedFallbackStoryboard: Boolean,
    val createdAt: Long = System.currentTimeMillis()
)
