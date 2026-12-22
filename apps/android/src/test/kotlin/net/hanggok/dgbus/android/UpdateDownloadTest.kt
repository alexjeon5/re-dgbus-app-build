package net.hanggok.dgbus.android

import net.hanggok.dgbus.android.update.copyHashed
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream

class UpdateDownloadTest {
    @Test
    fun copiesEverythingAndHashesIt() {
        val data = ByteArray(200_000) { (it * 7).toByte() }
        val out = ByteArrayOutputStream()
        val seen = mutableListOf<Long>()
        val hash = copyHashed(data.inputStream(), out) { seen += it }
        assertArrayEquals(data, out.toByteArray())
        assertEquals(200_000L, seen.last())
        assertEquals(java.security.MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }, hash)
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            copyHashed("abc".byteInputStream(), ByteArrayOutputStream()) {},
        )
    }
}
