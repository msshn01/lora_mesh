package com.example.lorameshapp.util

import java.util.Locale

// Paylaşılan kimlik: bir kişiye mesaj atmak için gereken her şey.
data class SharedIdentity(
    val name: String?,
    val cardId: String,      // 12 hex: kişinin bağlı olduğu kart
    val userId: String,      // 8 hex: kişi kimliği
    val lat: Double?,        // kartın konumu (bilinmiyorsa null)
    val lon: Double?,
    val place: String? = null  // kartın yer adı ("Sanayi Camii onu"): sadece insan için
)

// Kimliği QR koduna ve paylaşılan metne çevirir, ikisini de geri okur.
// Android'e bağımlı değil: bilgisayarda birim testiyle denenebilir.
object IdentityCode {

    // QR içeriği (makine için): LORAMESH:1;K=F024F99182C0;U=7A3F91C2;L=38.355400,38.261000;N=Ayse
    // Takma ad sadece [A-Za-z0-9 ] olduğu için ';' ve '=' ile karışmaz.
    private const val QR_PREFIX = "LORAMESH:1;"

    fun toQr(id: SharedIdentity): String = buildString {
        append(QR_PREFIX)
        append("K=").append(id.cardId.uppercase(Locale.ROOT))
        append(";U=").append(id.userId.uppercase(Locale.ROOT))
        if (id.lat != null && id.lon != null) {
            append(";L=").append(String.format(Locale.US, "%.6f,%.6f", id.lat, id.lon))
        }
        if (!id.name.isNullOrBlank()) append(";N=").append(id.name.trim())
        cleanPlace(id.place)?.let { append(";P=").append(it) }
    }

    // Yer adında ';', '=' ve '·' olmasın (alan ayırıcılarıyla karışmasın)
    private fun cleanPlace(p: String?): String? =
        p?.filter { it.isLetterOrDigit() || it in " .,-/" }?.trim()?.take(24)?.takeIf { it.isNotEmpty() }

    // Paylaşılan metin (insan için): "Ayse · Kart: F024F99182C0 · Konum: 38.355400,38.261000 · Kişi: 7A3F91C2"
    fun toText(id: SharedIdentity): String = buildString {
        append(id.name ?: "").append(" · Kart: ").append(id.cardId.uppercase(Locale.ROOT))
        if (id.lat != null && id.lon != null) {
            append(" · Konum: ").append(String.format(Locale.US, "%.6f,%.6f", id.lat, id.lon))
        }
        append(" · Kişi: ").append(id.userId.uppercase(Locale.ROOT))
        cleanPlace(id.place)?.let { append(" · Yer: ").append(it) }
    }

    // QR içeriğini ya da kopyalanmış metni okur. Kart ve kişi kimliği bulunamazsa null.
    fun parse(raw: String): SharedIdentity? {
        val text = raw.trim()
        return if (text.startsWith("LORAMESH:", ignoreCase = true)) parseQr(text) else parseText(text)
    }

    private fun parseQr(text: String): SharedIdentity? {
        val fields = text.substringAfter(';', "").split(';').mapNotNull { f ->
            val i = f.indexOf('=')
            if (i <= 0) null else f.substring(0, i).trim().uppercase(Locale.ROOT) to f.substring(i + 1).trim()
        }.toMap()
        val card = fields["K"]?.uppercase(Locale.ROOT)?.takeIf { HEX12.matches(it) } ?: return null
        val user = fields["U"]?.uppercase(Locale.ROOT)?.takeIf { HEX8.matches(it) } ?: return null
        val loc = fields["L"]?.let { parseLatLon(it) }
        val name = fields["N"]?.take(12)?.takeIf { it.isNotBlank() }
        return SharedIdentity(name, card, user, loc?.first, loc?.second, cleanPlace(fields["P"]))
    }

    private fun parseText(text: String): SharedIdentity? {
        val card = Regex("Kart[:\\s]*([0-9A-Fa-f]{12})", RegexOption.IGNORE_CASE).find(text)
            ?.groupValues?.get(1)?.uppercase(Locale.ROOT) ?: return null
        val user = Regex("Ki[şs]i[:\\s]*([0-9A-Fa-f]{8})", RegexOption.IGNORE_CASE).find(text)
            ?.groupValues?.get(1)?.uppercase(Locale.ROOT) ?: return null
        val loc = Regex("Konum[:\\s]*(-?[0-9.]+\\s*,\\s*-?[0-9.]+)", RegexOption.IGNORE_CASE).find(text)
            ?.groupValues?.get(1)?.let { parseLatLon(it) }
        // Ad, ilk "·" işaretinden önceki kısım ("Ayse · Kart: ...")
        val name = text.substringBefore('·', "").trim().take(12)
            .takeIf { it.isNotEmpty() && !it.contains("Kart", ignoreCase = true) }
        val place = Regex("\\bYer:\\s*([^·\\n]+)", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)
        return SharedIdentity(name, card, user, loc?.first, loc?.second, cleanPlace(place))
    }

    private fun parseLatLon(s: String): Pair<Double, Double>? {
        val parts = s.split(',')
        if (parts.size != 2) return null
        val lat = parts[0].trim().toDoubleOrNull() ?: return null
        val lon = parts[1].trim().toDoubleOrNull() ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return lat to lon
    }

    private val HEX12 = Regex("[0-9A-F]{12}")
    private val HEX8 = Regex("[0-9A-F]{8}")
}
