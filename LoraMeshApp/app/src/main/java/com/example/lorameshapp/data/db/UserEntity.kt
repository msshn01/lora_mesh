package com.example.lorameshapp.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "users")
data class UserEntity(
    @PrimaryKey val userId: String, // 8 haneli büyük harf hex (ör. "7A3F91C2")
    val name: String,               // Takma ad (ör. "Ali")
    val cardId: String,             // 12 haneli hex kart kimliği (ör. "F024F99182C0")
    val hops: Int = 0,              // 0 = aynı kartta / doğrudan
    val lastSeen: Long = System.currentTimeMillis(),
    val online: Boolean = true
)