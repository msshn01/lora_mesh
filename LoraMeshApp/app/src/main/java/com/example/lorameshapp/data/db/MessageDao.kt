package com.example.lorameshapp.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface MessageDao {
    @Query("SELECT * FROM messages ORDER BY time ASC")
    fun getAllMessagesFlow(): Flow<List<MessageEntity>>

    @Query("SELECT * FROM messages WHERE peerUserId = :peerUserId ORDER BY time ASC")
    fun getMessagesForUserFlow(peerUserId: String): Flow<List<MessageEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMessage(message: MessageEntity): Long

    @Query("UPDATE messages SET msgId = :msgId, status = :status WHERE localId = :localId")
    suspend fun updateMessageSent(localId: Long, msgId: Int, status: MessageStatus = MessageStatus.SENT)

    @Query("UPDATE messages SET status = :status WHERE localId = :localId")
    suspend fun updateMessageStatusByLocalId(localId: Long, status: MessageStatus)

    @Query("UPDATE messages SET status = 'FAILED' WHERE status = 'SENDING'")
    suspend fun markSendingAsFailed()

    @Query("SELECT * FROM messages WHERE fromMe = 1 AND msgId = :msgId AND peerUserId = :peerUserId ORDER BY time DESC LIMIT 1")
    suspend fun getLatestMessageByMsgIdAndUser(msgId: Int, peerUserId: String): MessageEntity?

    @Query("SELECT * FROM messages WHERE fromMe = 1 AND msgId = :msgId AND status = 'SENT' ORDER BY time DESC LIMIT 1")
    suspend fun getLatestSentMessageByMsgId(msgId: Int): MessageEntity?

    @Query("UPDATE messages SET status = :status, hops = :hops WHERE localId = :localId")
    suspend fun updateMessageStatusAndHops(localId: Long, status: MessageStatus, hops: Int)

    @Query("UPDATE messages SET status = :status WHERE localId = :localId")
    suspend fun updateMessageStatusOnly(localId: Long, status: MessageStatus)

    @Query("UPDATE messages SET isRead = 1 WHERE peerUserId = :peerUserId AND isRead = 0")
    suspend fun markChatAsRead(peerUserId: String)

    @Query("SELECT COUNT(*) FROM messages WHERE peerUserId = :peerUserId AND fromMe = 0 AND isRead = 0")
    fun getUnreadCountFlow(peerUserId: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM messages WHERE fromMe = 0 AND peerUserId = :peer AND msgId = :msgId AND time > :since")
    suspend fun countRecentIncoming(peer: String, msgId: Int, since: Long): Int
}
