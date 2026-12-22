package com.example.lorameshapp.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "cards")
data class CardEntity(
    @PrimaryKey val cardId: String, // 12-hex
    val shortName: String,          // ör. "ESP-82C0"
    val lastSeen: Long = System.currentTimeMillis()
)
