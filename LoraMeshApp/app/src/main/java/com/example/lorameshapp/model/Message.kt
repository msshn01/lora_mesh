package com.example.lorameshapp.model

data class Message(
    val msgId: Int,                 // 16 bit (0..65535)
    val senderId: String,           // 12 haneli büyük harf hex String
    val receiverId: String,         // 12 haneli büyük harf hex String
    val content: String,
    val hopCount: Int = 0,          // 0 ise doğrudan
    val relayId: String? = null,    // son aktaran kart; doğrudan ise null
    val type: MessageType,
    val time: Long = System.currentTimeMillis()
)

// Kısa ad gösterimi için tek yardımcı fonksiyon: "ESP-" + son 4 hane
fun shortName(id: String?): String {
    if (id.isNullOrEmpty()) return "Bilinmeyen"
    val clean = id.uppercase()
    return if (clean.startsWith("ESP-")) clean else "ESP-" + clean.takeLast(4)
}