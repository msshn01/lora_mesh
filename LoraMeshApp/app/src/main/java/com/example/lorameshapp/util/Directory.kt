package com.example.lorameshapp.util

import java.security.MessageDigest
import java.util.Locale

// Rehberden dönen bir kişi. Konum ~1 km'ye yuvarlanmış, kartı gizli: kişiye ancak
// tanışma isteğini kabul ederse ulaşılır.
data class DirHit(
    val userId: String,
    val lat: Double?,
    val lon: Double?,
    val ageHours: Int
)

object Directory {
    // Kartın "dir_norm" fonksiyonuyla AYNI olmalı: "  Ayse  Kaya " -> "ayse kaya"
    fun norm(name: String): String {
        val out = StringBuilder()
        var space = false
        for (c in name) {
            if (out.length >= 12) break
            val ok = c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9'
            if (ok) {
                if (space && out.isNotEmpty()) out.append(' ')
                if (out.length < 12) out.append(c.lowercaseChar())
                space = false
            } else if (c == ' ') {
                space = true
            }
        }
        return out.toString()
    }

    // DIRRES <sayı> [<kişi> <enlem> <boylam> <saat>]... <aranan ad>
    fun parseResult(line: String): Pair<String, List<DirHit>>? {
        val p = line.trim().split(Regex("\\s+"))
        if (p.size < 2 || p[0] != "DIRRES") return null
        val n = p[1].toIntOrNull() ?: return null
        if (p.size < 2 + 4 * n) return null
        val hits = (0 until n).mapNotNull { i ->
            val b = 2 + 4 * i
            val user = p[b].uppercase(Locale.ROOT).takeIf { it.length == 8 } ?: return@mapNotNull null
            DirHit(
                userId = user,
                lat = p[b + 1].takeIf { it != "-" }?.toDoubleOrNull(),
                lon = p[b + 2].takeIf { it != "-" }?.toDoubleOrNull(),
                ageHours = p[b + 3].toIntOrNull() ?: 0
            )
        }
        val name = p.drop(2 + 4 * n).joinToString(" ")
        return name to hits
    }
}

// Kart kurulumunun şifre hesabı. Şifre karta hiç gitmez:
//   kurulumda:   özet  = SHA-256(kartın tuzu || şifre)          -> CLAIM / SETPASS
//   girişte:     cevap = SHA-256(kartın tek kullanımlık sayısı || özet)  -> ADMIN
object AdminCrypto {
    fun passwordHash(saltHex: String, password: String): ByteArray =
        sha256(hexToBytes(saltHex), password.toByteArray(Charsets.UTF_8))

    fun loginResponse(nonceHex: String, saltHex: String, password: String): String =
        toHex(sha256(hexToBytes(nonceHex), passwordHash(saltHex, password)))

    fun toHex(b: ByteArray): String = b.joinToString("") { "%02X".format(it) }

    private fun sha256(a: ByteArray, b: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").run { update(a); update(b); digest() }

    private fun hexToBytes(hex: String): ByteArray =
        ByteArray(hex.length / 2) { i -> hex.substring(2 * i, 2 * i + 2).toInt(16).toByte() }
}
