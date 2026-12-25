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

data class LastCard(val cardId: String, val lat: Double?, val lon: Double?)

class UserPrefs(private val context: Context) {

    companion object {
        val KEY_NICKNAME = stringPreferencesKey("user_nickname")
        val KEY_USER_ID = stringPreferencesKey("user_id")
        val KEY_SALT = stringPreferencesKey("user_salt")
        val KEY_LAST_ADDRESS = stringPreferencesKey("last_address")
        val KEY_USER_DISCONNECTED = androidx.datastore.preferences.core.booleanPreferencesKey("user_disconnected")
        // En son bağlanılan KART (BLE adresi değil): başka karta geçince eski karta haber vermek için
        val KEY_LAST_CARD_ID = stringPreferencesKey("last_card_id")
        val KEY_LAST_CARD_LAT = stringPreferencesKey("last_card_lat")
        val KEY_LAST_CARD_LON = stringPreferencesKey("last_card_lon")
        // Taşındığımı henüz onaylamamış eski kartlar: "id;lat;lon|id;lat;lon"
        val KEY_OWED_CARDS = stringPreferencesKey("owed_prev_cards")
        const val OWED_MAX = 5
        // Rehber: "adımla bulunabilirim" (varsayılan kapalı) ve en son nereye/hangi adla kaydolduk
        val KEY_DIR_VISIBLE = androidx.datastore.preferences.core.booleanPreferencesKey("dir_visible")
        val KEY_DIR_REG_NAME = stringPreferencesKey("dir_reg_name")
        val KEY_DIR_REG_CARD = stringPreferencesKey("dir_reg_card")
        val KEY_DIR_REG_AT = androidx.datastore.preferences.core.longPreferencesKey("dir_reg_at")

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

    val lastCardFlow: Flow<LastCard?> = context.dataStore.data.map { prefs ->
        prefs[KEY_LAST_CARD_ID]?.let { id ->
            LastCard(id, prefs[KEY_LAST_CARD_LAT]?.toDoubleOrNull(), prefs[KEY_LAST_CARD_LON]?.toDoubleOrNull())
        }
    }

    suspend fun saveLastCard(card: LastCard) {
        context.dataStore.edit { prefs ->
            prefs[KEY_LAST_CARD_ID] = card.cardId
            if (card.lat != null && card.lon != null) {
                prefs[KEY_LAST_CARD_LAT] = card.lat.toString()
                prefs[KEY_LAST_CARD_LON] = card.lon.toString()
            } else {
                prefs.remove(KEY_LAST_CARD_LAT)
                prefs.remove(KEY_LAST_CARD_LON)
            }
        }
    }

    // Taşındığımı haber vermem gereken eski kartlar (MOVED onayı gelene kadar listede kalır)
    val owedCardsFlow: Flow<List<LastCard>> = context.dataStore.data.map { prefs ->
        prefs[KEY_OWED_CARDS].orEmpty().split('|').mapNotNull { item ->
            val f = item.split(';')
            if (f.size != 3 || f[0].isBlank()) null
            else LastCard(f[0], f[1].toDoubleOrNull(), f[2].toDoubleOrNull())
        }
    }

    suspend fun saveOwedCards(cards: List<LastCard>) {
        context.dataStore.edit { prefs ->
            val text = cards.take(OWED_MAX).joinToString("|") { c ->
                "${c.cardId};${c.lat?.toString() ?: ""};${c.lon?.toString() ?: ""}"
            }
            if (text.isEmpty()) prefs.remove(KEY_OWED_CARDS) else prefs[KEY_OWED_CARDS] = text
        }
    }

    val dirVisibleFlow: Flow<Boolean> = context.dataStore.data.map { it[KEY_DIR_VISIBLE] ?: false }

    data class DirRegistration(val name: String, val cardId: String, val at: Long)

    val dirRegistrationFlow: Flow<DirRegistration?> = context.dataStore.data.map { prefs ->
        val name = prefs[KEY_DIR_REG_NAME] ?: return@map null
        DirRegistration(name, prefs[KEY_DIR_REG_CARD] ?: "", prefs[KEY_DIR_REG_AT] ?: 0L)
    }

    suspend fun saveDirVisible(visible: Boolean) {
        context.dataStore.edit { it[KEY_DIR_VISIBLE] = visible }
    }

    suspend fun saveDirRegistration(reg: DirRegistration?) {
        context.dataStore.edit { prefs ->
            if (reg == null) {
                prefs.remove(KEY_DIR_REG_NAME); prefs.remove(KEY_DIR_REG_CARD); prefs.remove(KEY_DIR_REG_AT)
            } else {
                prefs[KEY_DIR_REG_NAME] = reg.name
                prefs[KEY_DIR_REG_CARD] = reg.cardId
                prefs[KEY_DIR_REG_AT] = reg.at
            }
        }
    }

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
