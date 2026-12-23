package org.hddq.softkeystore.data

import org.junit.Assert.assertEquals
import org.junit.Test

class KeysFileTest {
    @Test
    fun parsesValidKeysFile() {
        val json = """
            {
              "format": "softkeystore-keys",
              "version": 1,
              "packages": {
                "com.example.one": [{"alias": "a", "blobs": []}],
                "com.example.two": [{"alias": "b"}, {"alias": "c"}],
                "com.example.empty": []
              }
            }
        """.trimIndent()
        assertEquals(
            mapOf("com.example.one" to 1, "com.example.two" to 2),
            KeysFile.parseSummary(json.toByteArray())
        )
    }

    @Test(expected = KeysFile.InvalidKeysFileException::class)
    fun rejectsWrongFormat() {
        val json = """{"format": "other", "version": 1, "packages": {}}"""
        KeysFile.parseSummary(json.toByteArray())
    }

    @Test(expected = KeysFile.InvalidKeysFileException::class)
    fun rejectsWrongVersion() {
        val json = """{"format": "softkeystore-keys", "version": 2, "packages": {}}"""
        KeysFile.parseSummary(json.toByteArray())
    }

    @Test(expected = KeysFile.InvalidKeysFileException::class)
    fun rejectsFractionalVersion() {
        val json = """{"format": "softkeystore-keys", "version": 1.5, "packages": {}}"""
        KeysFile.parseSummary(json.toByteArray())
    }

    @Test(expected = KeysFile.InvalidKeysFileException::class)
    fun rejectsNonJson() {
        KeysFile.parseSummary("not json".toByteArray())
    }
}
