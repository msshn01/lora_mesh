package com.example.lorameshapp.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

// Rehberden gelen tanışma isteği: "X seninle konuşmak istiyor".
// Kişi başına tek kayıt (aynı kişi yeniden isterse güncellenir).
@Entity(tableName = "intros")
data class IntroEntity(
    @PrimaryKey val fromUserId: String,   // 8 hex
    val name: String,
    val cardId: String,                    // isteyenin kartı (kabul edince mesaj buraya gider)
    val lat: Double?,
    val lon: Double?,
    val text: String,
    val receivedAt: Long = System.currentTimeMillis(),
    val status: String = STATUS_PENDING
) {
    companion object {
        const val STATUS_PENDING = "PENDING"
        const val STATUS_ACCEPTED = "ACCEPTED"
        const val STATUS_REJECTED = "REJECTED"
    }
}
