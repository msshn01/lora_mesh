package com.example.lorameshapp.data.db

enum class MessageStatus {
    SENDING,   // Gönderiliyor (Kuyrukta)
    SENT,      // Gönderildi (Tek tik)
    STORED,    // Saklandı (Çift gri tik)
    DELIVERED, // Teslim edildi (Çift mavi tik)
    FAILED     // Başarısız (Kırmızı !)
}
