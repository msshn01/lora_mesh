package com.example.lorameshapp.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

private val Context.dataStore by preferencesDataStore(name = "user_preferences")

data class UserData(
    val nickname: String?,
    val userId: String?,
    val salt: String?
)

class UserPrefs(private val context: Context) {

    companion object {
        val KEY_NICKNAME = stringPreferencesKey("user_nickname")
        val KEY_USER_ID = stringPreferencesKey("user_id")
        val KEY_SALT = stringPreferencesKey("user_salt")
        val KEY_LAST_ADDRESS = stringPreferencesKey("last_address")
        val KEY_USER_DISCONNECTED = androidx.datastore.preferences.core.booleanPreferencesKey("user_disconnected")

        // Restrict to [A-Za-z0-9 ] only, trim leading/trailing spaces, max 12 chars
        fun sanitizeNickname(input: String): String {
            val replaced = input
                .replace('ç', 'c').replace('Ç', 'C')
                .replace('ğ', 'g').replace('Ğ', 'G')
                .replace('ı', 'i').replace('İ', 'I')
                .replace('ö', 'o').replace('Ö', 'O')
                .replace('ş', 's').replace('Ş', 'S')
                .replace('ü', 'u').replace('Ü', 'U')

            val filtered = replaced.filter { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == ' ' }
            return filtered.trim().take(12)
        }

        // SHA-256(takmaAd + ":" + salt) -> İlk 4 bayt 8 haneli Hex
        fun generateUserId(nickname: String, saltHex: String): Pair<String, String> {
            var currentSalt = saltHex
            var userId: String

            while (true) {
                val inputStr = "$nickname:$currentSalt"
                val digest = MessageDigest.getInstance("SHA-256").digest(inputStr.toByteArray(Charsets.UTF_8))
                val hexStr = digest.take(4).joinToString("") { "%02X".format(it) }.uppercase(Locale.ROOT)

                // 00000000 ve FFFFFFFF geçersizdir; çıkarsa tuzu yenile
                if (hexStr != "00000000" && hexStr != "FFFFFFFF") {
                    userId = hexStr
                    break
                }
                currentSalt = generateNewSaltHex()
            }
            return Pair(userId, currentSalt)
        }

        fun generateNewSaltHex(): String {
            val bytes = ByteArray(16)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { "%02X".format(it) }
        }
    }

    val userDataFlow: Flow<UserData> = context.dataStore.data.map { prefs ->
        UserData(
            nickname = prefs[KEY_NICKNAME],
            userId = prefs[KEY_USER_ID],
            salt = prefs[KEY_SALT]
        )
    }

    val lastAddressFlow: Flow<String?> = context.dataStore.data.map { prefs -> prefs[KEY_LAST_ADDRESS] }
    val isUserDisconnectedFlow: Flow<Boolean> = context.dataStore.data.map { prefs -> prefs[KEY_USER_DISCONNECTED] ?: false }

    suspend fun saveLastAddress(address: String?) {
        context.dataStore.edit { prefs ->
            if (address != null) prefs[KEY_LAST_ADDRESS] = address else prefs.remove(KEY_LAST_ADDRESS)
        }
    }

    suspend fun saveUserDisconnected(disconnected: Boolean) {
        context.dataStore.edit { prefs ->
            prefs[KEY_USER_DISCONNECTED] = disconnected
        }
    }

    suspend fun saveNicknameAndSetup(rawNickname: String): UserData {
        val cleanNickname = sanitizeNickname(rawNickname).trim()

        var existingSalt = ""
        context.dataStore.edit { prefs ->
            existingSalt = prefs[KEY_SALT] ?: ""
        }

        if (existingSalt.isEmpty()) {
            existingSalt = generateNewSaltHex()
        }

        val (userId, finalSalt) = generateUserId(cleanNickname, existingSalt)

        context.dataStore.edit { prefs ->
            prefs[KEY_NICKNAME] = cleanNickname
            prefs[KEY_USER_ID] = userId
            prefs[KEY_SALT] = finalSalt
        }

        return UserData(cleanNickname, userId, finalSalt)
    }

    suspend fun updateNickname(newRawNickname: String) {
        val cleanNickname = sanitizeNickname(newRawNickname).trim()
        context.dataStore.edit { prefs ->
            prefs[KEY_NICKNAME] = cleanNickname
        }
    }
}
