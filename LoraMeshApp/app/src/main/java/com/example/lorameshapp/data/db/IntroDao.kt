package com.example.lorameshapp.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface IntroDao {
    @Query("SELECT * FROM intros WHERE status = 'PENDING' ORDER BY receivedAt DESC")
    fun getPendingFlow(): Flow<List<IntroEntity>>

    @Query("SELECT * FROM intros WHERE fromUserId = :userId LIMIT 1")
    suspend fun get(userId: String): IntroEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(intro: IntroEntity)

    @Query("UPDATE intros SET status = :status WHERE fromUserId = :userId")
    suspend fun setStatus(userId: String, status: String)
}
