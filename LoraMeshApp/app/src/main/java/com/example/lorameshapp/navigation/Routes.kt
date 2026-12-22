package com.example.lorameshapp.navigation

object Routes {
    const val NETWORKS = "networks"
    const val CHAT = "chat"
    const val LOG = "logscreen"
    const val CHAT_DETAIL = "chat/{peerId}"           // detay sayfası, kişi kimliğiyle (12-char hex)

    fun chatDetail(peerId: String) = "chat/$peerId"   // gidilecek adres: "chat/F024F99182C0"
}