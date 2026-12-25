package com.example.lorameshapp.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [ContactEntity::class, CardEntity::class, MessageEntity::class, IntroEntity::class],
    version = 5,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun contactDao(): ContactDao
    abstract fun cardDao(): CardDao
    abstract fun messageDao(): MessageDao
    abstract fun introDao(): IntroDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        // 3 -> 4: kart ve kişi kartı konumları eklendi. Göç yazıldığı için mesaj geçmişi
        // silinmez (eskiden şema değişince fallbackToDestructiveMigration her şeyi siliyordu).
        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE contacts ADD COLUMN cardLat REAL")
                db.execSQL("ALTER TABLE contacts ADD COLUMN cardLon REAL")
                db.execSQL("ALTER TABLE cards ADD COLUMN lat REAL")
                db.execSQL("ALTER TABLE cards ADD COLUMN lon REAL")
            }
        }

        // 4 -> 5: kartın yer adı ve rehberden gelen tanışma istekleri
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cards ADD COLUMN label TEXT")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS intros (" +
                        "fromUserId TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, cardId TEXT NOT NULL, " +
                        "lat REAL, lon REAL, text TEXT NOT NULL, receivedAt INTEGER NOT NULL, status TEXT NOT NULL)"
                )
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "lora_mesh_database"
                )
                .addMigrations(MIGRATION_3_4, MIGRATION_4_5)
                .fallbackToDestructiveMigration(dropAllTables = true)   // sadece göçü olmayan çok eski sürümler için
                .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
