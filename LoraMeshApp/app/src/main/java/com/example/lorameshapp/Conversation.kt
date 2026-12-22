package com.example.lorameshapp

import com.example.lorameshapp.model.Message

data class Conversation(
    val peerId: String,           // karşı tarafın 12 haneli hex kart kimliği (ör. "F024F99182C0")
    val lastMessage: Message,     // listede görünecek son mesaj
    val messageCount: Int
)