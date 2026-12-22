package com.example.lorameshapp.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "messages")
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val localId: Long = 0,
    val msgId: Int? = null,         // 16-bit mesaj numarası
    val peerUserId: String,         // Karşı tarafın 8 haneli hex kişi kimliği
    val peerCardId: String,         // Mesajın gittiği/geldiği kart kimliği (12-hex)
    val fromMe: Boolean,            // true = ben gönderdim, false = bana geldi
    val text: String,               // Mesaj içeriği (en fazla 47 karakter ASCII)
    val time: Long = System.currentTimeMillis(),
    val status: MessageStatus,      // SENDING, SENT, STORED, DELIVERED, FAILED
    val hops: Int = 0,              // Kaç atlamayla geldi/gitti (0 = doğrudan)
    val relayCardId: String? = null,// Son aktaran kart kimliği
    val isRead: Boolean = false     // Okundu bilgisi
)
