package com.example.lorameshapp.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "cards")
data class CardEntity(
    @PrimaryKey val cardId: String, // 12-hex
    val shortName: String,          // ör. "ESP-82C0"
    val lastSeen: Long = System.currentTimeMillis(),
    val lat: Double? = null,        // kartın konumu (SETLOC ile yazılan); null = bilinmiyor
    val lon: Double? = null,
    val label: String? = null       // kartı kuranın girdiği yer adı ("Sanayi Camii onu")
)
