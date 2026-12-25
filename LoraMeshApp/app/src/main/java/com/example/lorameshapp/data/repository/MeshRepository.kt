package com.example.lorameshapp.data.repository

import android.content.Context
import com.example.lorameshapp.data.UserData
import com.example.lorameshapp.data.UserPrefs
import com.example.lorameshapp.data.db.AppDatabase
import com.example.lorameshapp.data.db.IntroEntity
import com.example.lorameshapp.data.db.CardEntity
import com.example.lorameshapp.data.db.ContactEntity
import com.example.lorameshapp.data.db.MessageEntity
import com.example.lorameshapp.data.db.MessageStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

class MeshRepository private constructor(context: Context) {

    private val db = AppDatabase.getDatabase(context)
    private val contactDao = db.contactDao()
    private val cardDao = db.cardDao()
    private val messageDao = db.messageDao()
    private val introDao = db.introDao()
    val userPrefs = UserPrefs(context)

    val activeChatPeer = MutableStateFlow<String?>(null)
    val appInForeground = MutableStateFlow(false)

    val userDataFlow: Flow<UserData> = userPrefs.userDataFlow
    val contactsFlow: Flow<List<ContactEntity>> = contactDao.getAllContactsFlow()
    val cardsFlow: Flow<List<CardEntity>> = cardDao.getAllCardsFlow()
    val messagesFlow: Flow<List<MessageEntity>> = messageDao.getAllMessagesFlow()
    val pendingIntrosFlow: Flow<List<IntroEntity>> = introDao.getPendingFlow()

    fun getMessagesForUserFlow(peerUserId: String): Flow<List<MessageEntity>> =
        messageDao.getMessagesForUserFlow(peerUserId)

    fun getContactFlow(userId: String): Flow<ContactEntity?> =
        contactDao.getContactByIdFlow(userId)

    suspend fun getContact(userId: String): ContactEntity? =
        contactDao.getContactById(userId)

    fun getUnreadCountFlow(peerUserId: String): Flow<Int> =
        messageDao.getUnreadCountFlow(peerUserId)

    // Konumu bilinmeyen (null) bir kayıt, aynı karttaki eski bilinen konumu silmesin
    suspend fun saveContact(contact: ContactEntity) {
        val old = contactDao.getContactById(contact.userId)
        val keepLoc = contact.cardLat == null && old != null && old.cardId == contact.cardId
        contactDao.upsertContact(
            if (keepLoc) contact.copy(cardLat = old!!.cardLat, cardLon = old.cardLon) else contact
        )
    }

    suspend fun saveCard(card: CardEntity) {
        val old = cardDao.getCardById(card.cardId)
        var merged = card
        if (card.lat == null && old != null) merged = merged.copy(lat = old.lat, lon = old.lon)
        if (card.label == null && old != null) merged = merged.copy(label = old.label)
        cardDao.upsertCard(merged)
    }

    // Kartın yer adını yaz (ID ya da OK SETLOC... cevabından), null = yer adı yok
    suspend fun setCardLabel(cardId: String, label: String?) {
        val old = cardDao.getCardById(cardId)
        cardDao.upsertCard(
            (old ?: CardEntity(cardId = cardId, shortName = "ESP-${cardId.takeLast(4)}"))
                .copy(label = label, lastSeen = System.currentTimeMillis())
        )
    }

    // Tanışma isteği geldi. Daha önce reddedilen kişiden gelen yeni istek yine gösterilir;
    // kabul edilmiş (zaten rehberde olan) kişiden geliyorsa yeniden sorulmaz.
    // true = yeni bekleyen istek oluştu (bildirim göster)
    suspend fun saveIntro(intro: IntroEntity): Boolean {
        val old = introDao.get(intro.fromUserId)
        if (old?.status == IntroEntity.STATUS_ACCEPTED && contactDao.getContactById(intro.fromUserId) != null) {
            return false
        }
        introDao.upsert(intro)
        return old?.status != IntroEntity.STATUS_PENDING
    }

    suspend fun setIntroStatus(userId: String, status: String) = introDao.setStatus(userId, status)

    // Kart konumunu açıkça değiştir/sil (SETLOC cevabı): birleştirme yapmaz
    suspend fun setCardLocation(cardId: String, lat: Double?, lon: Double?) {
        val old = cardDao.getCardById(cardId)
        cardDao.upsertCard(
            (old ?: CardEntity(cardId = cardId, shortName = "ESP-${cardId.takeLast(4)}"))
                .copy(lat = lat, lon = lon, lastSeen = System.currentTimeMillis())
        )
    }

    suspend fun getCardById(cardId: String): CardEntity? {
        return cardDao.getCardById(cardId)
    }

    suspend fun insertMessage(message: MessageEntity): Long {
        return messageDao.insertMessage(message)
    }

    suspend fun updateMessageSent(localId: Long, msgId: Int) {
        messageDao.updateMessageSent(localId, msgId, MessageStatus.SENT)
    }

    suspend fun updateMessageStatus(localId: Long, status: MessageStatus) {
        messageDao.updateMessageStatusByLocalId(localId, status)
    }

    suspend fun getLatestMessageByMsgIdAndUser(msgId: Int, peerUserId: String): MessageEntity? {
        return messageDao.getLatestMessageByMsgIdAndUser(msgId, peerUserId)
    }

    suspend fun getLatestSentMessageByMsgId(msgId: Int): MessageEntity? {
        return messageDao.getLatestSentMessageByMsgId(msgId)
    }

    suspend fun updateMessageStatusAndHops(localId: Long, status: MessageStatus, hops: Int) {
        messageDao.updateMessageStatusAndHops(localId, status, hops)
    }

    suspend fun updateMessageStatusOnly(localId: Long, status: MessageStatus) {
        messageDao.updateMessageStatusOnly(localId, status)
    }

    suspend fun markSendingAsFailed() {
        messageDao.markSendingAsFailed()
    }

    suspend fun markChatAsRead(peerUserId: String) {
        messageDao.markChatAsRead(peerUserId)
    }

    suspend fun countRecentIncoming(peer: String, msgId: Int, since: Long): Int {
        return messageDao.countRecentIncoming(peer, msgId, since)
    }

    suspend fun saveNicknameAndSetup(rawNickname: String): UserData {
        return userPrefs.saveNicknameAndSetup(rawNickname)
    }

    suspend fun updateNickname(newRawNickname: String) {
        userPrefs.updateNickname(newRawNickname)
    }

    companion object {
        @Volatile
        private var INSTANCE: MeshRepository? = null

        fun get(context: Context): MeshRepository {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: MeshRepository(context.applicationContext).also { INSTANCE = it }
            }
        }
    }
}
