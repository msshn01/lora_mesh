package com.example.lorameshapp

import com.example.lorameshapp.util.IdentityCode
import com.example.lorameshapp.util.SharedIdentity
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.EncodeHintType
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IdentityCodeTest {

    private val ayse = SharedIdentity("Ayse", "F024F99182C0", "7A3F91C2", 38.3554, 38.261)

    @Test
    fun qrRoundTrip() {
        val qr = IdentityCode.toQr(ayse)
        assertEquals("LORAMESH:1;K=F024F99182C0;U=7A3F91C2;L=38.355400,38.261000;N=Ayse", qr)
        assertEquals(ayse, IdentityCode.parse(qr))
    }

    @Test
    fun textRoundTrip() {
        val text = IdentityCode.toText(ayse)
        assertEquals("Ayse · Kart: F024F99182C0 · Konum: 38.355400,38.261000 · Kişi: 7A3F91C2", text)
        assertEquals(ayse, IdentityCode.parse(text))
    }

    @Test
    fun withoutLocation() {
        val noLoc = ayse.copy(lat = null, lon = null)
        assertEquals(noLoc, IdentityCode.parse(IdentityCode.toQr(noLoc)))
        assertEquals(noLoc, IdentityCode.parse(IdentityCode.toText(noLoc)))
    }

    @Test
    fun nameWithSpaceAndLowercaseHex() {
        val parsed = IdentityCode.parse("LORAMESH:1;K=f024f99182c0;U=7a3f91c2;N=Ali Veli")
        assertEquals(SharedIdentity("Ali Veli", "F024F99182C0", "7A3F91C2", null, null), parsed)
    }

    @Test
    fun oldTextWithMessageAround() {
        // WhatsApp'tan iletilmiş, önünde yazı olan eski biçim
        val parsed = IdentityCode.parse("Bu benim: Kart: F024F99182C0 · Kişi: 7A3F91C2")
        assertEquals("F024F99182C0", parsed?.cardId)
        assertEquals("7A3F91C2", parsed?.userId)
    }

    // Uygulamadaki QrCode ile aynı ayarlarla çizilen kod, okuyucuyla geri çözülebiliyor mu?
    @Test
    fun qrImageDecodesBack() {
        val content = IdentityCode.toQr(ayse.copy(name = "Ali Veli"))
        val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 1)
        val scale = 8
        val m = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 0, 0, hints)
        val w = m.width * scale
        val h = m.height * scale
        val px = IntArray(w * h) { i -> if (m[(i % w) / scale, (i / w) / scale]) 0xFF000000.toInt() else -1 }
        val decoded = QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(w, h, px)))).text
        assertEquals(content, decoded)
        assertEquals("Ali Veli", IdentityCode.parse(decoded)?.name)
        println("QR ${m.width}x${m.height} modul, ${content.length} karakter: $content")
    }

    @Test
    fun rejectsBrokenOrForeign() {
        assertNull(IdentityCode.parse("https://example.com"))
        assertNull(IdentityCode.parse("LORAMESH:1;K=F024F9;U=7A3F91C2"))      // kart kısa
        assertNull(IdentityCode.parse("Kart: F024F99182C0"))                   // kişi yok
        assertEquals(null, IdentityCode.parse("LORAMESH:1;K=F024F99182C0;U=7A3F91C2;L=99,10")?.lat) // aralık dışı
    }
}
