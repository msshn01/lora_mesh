package com.example.lorameshapp

import com.example.lorameshapp.util.AdminCrypto
import com.example.lorameshapp.util.Directory
import com.example.lorameshapp.util.IdentityCode
import com.example.lorameshapp.util.SharedIdentity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DirectoryTest {

    // Kartın dir_norm fonksiyonuyla aynı sonuçlar (firmware'de bilgisayar testiyle denendi)
    @Test
    fun normMatchesFirmware() {
        assertEquals("ayse", Directory.norm("Ayse"))
        assertEquals("ayse", Directory.norm("  ayse  "))
        assertEquals("ayse", Directory.norm("AYSE"))
        assertEquals("ayse kaya", Directory.norm("Ayse Kaya"))
        assertEquals("ayse kaya", Directory.norm("ayse  kaya"))
        assertEquals("aliveli", Directory.norm("Ali?Veli"))
    }

    @Test
    fun parsesResultLine() {
        val r = Directory.parseResult("DIRRES 2 7A3F91C2 38.360000 38.310000 0 11223344 - - 5 ayse kaya")!!
        assertEquals("ayse kaya", r.first)
        assertEquals(2, r.second.size)
        assertEquals("7A3F91C2", r.second[0].userId)
        assertEquals(38.36, r.second[0].lat!!, 1e-9)
        assertNull(r.second[1].lat)
        assertEquals(5, r.second[1].ageHours)
        assertEquals(0, Directory.parseResult("DIRRES 0 ayse")!!.second.size)
        assertNull(Directory.parseResult("DIRRES 2 7A3F91C2 38.36 ayse"))
    }

    // Python hashlib ile hesaplanan değerler: telefon ve kart aynı özeti üretmeli
    @Test
    fun adminHashVectors() {
        val salt = "00112233445566778899AABBCCDDEEFF"
        val nonce = "FFEEDDCCBBAA99887766554433221100"
        assertEquals(
            "9D983C22AA53B3F1BB49CEBC36D6E85EAE9783510FB1D5513090914B12A24922",
            AdminCrypto.toHex(AdminCrypto.passwordHash(salt, "Sifre123"))
        )
        assertEquals(
            "90BD7BFD3806C7535D57D0A0375AB50B0725F60A837DDF59835FBA5133C4EB63",
            AdminCrypto.loginResponse(nonce, salt, "Sifre123")
        )
    }

    @Test
    fun placeRoundTrip() {
        val id = SharedIdentity("Ayse", "F024F99182C0", "7A3F91C2", 38.3554, 38.261, "Sanayi Camii onu")
        assertEquals(id, IdentityCode.parse(IdentityCode.toQr(id)))
        assertEquals(id, IdentityCode.parse(IdentityCode.toText(id)))
        // "Yerli" adı yer adı sanılmasın
        val y = SharedIdentity("Yerli", "F024F99182C0", "7A3F91C2", null, null)
        assertEquals(y, IdentityCode.parse(IdentityCode.toText(y)))
    }
}
