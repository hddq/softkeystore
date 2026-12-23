package org.hddq.softkeystore.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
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

    @Test
    fun countsTopLevelKeysInCliShapedBackup() {
        val json = """
            {
              "packages": {
                "com.example.\u0061pp": [
                  {
                    "alias": "café \"work\" \\ key 😺",
                    "key_type": 0,
                    "km_uuid": {"blob": "AA=="},
                    "blobs": [
                      {"subcomponent_type": 0, "blob": {"blob": "AQ=="}, "metadata": []},
                      {"subcomponent_type": 1, "blob": null, "metadata": []}
                    ],
                    "parameters": [
                      {"tag": 1, "data": {"int": -7}, "security_level": 0},
                      {"tag": 2, "data": {"real": 1.25e-3}, "security_level": 0}
                    ],
                    "metadata": [{"tag": 1, "data": {"text": "note\n[with braces {}]"}}]
                  }
                ]
              },
              "version": 1,
              "format": "softkeystore-keys",
              "extra": {"flags": [true, false, null]}
            }
        """.trimIndent()

        assertEquals(mapOf("com.example.app" to 1), KeysFile.parseSummary("\t$json\r\n".toByteArray()))
    }

    @Test
    fun returnsEmptySummaryWhenNoPackagesContainKeys() {
        for (packages in listOf("{}", """{"android": [], "com.example.app": []}""")) {
            assertEquals(emptyMap<String, Int>(), KeysFile.parseSummary(backup(packages).toByteArray()))
        }
    }

    @Test
    fun rejectsInvalidEnvelope() {
        val invalid = mapOf(
            "non-object root" to "[]",
            "missing format" to """{"version": 1, "packages": {}}""",
            "missing version" to """{"format": "softkeystore-keys", "packages": {}}""",
            "missing packages" to """{"format": "softkeystore-keys", "version": 1}""",
            "null packages" to backup("null"),
            "array packages" to backup("[]"),
            "string version" to backup("{}", version = "\"1\""),
            "floating point version equal to one" to backup("{}", version = "1.0"),
        )

        for ((description, json) in invalid) {
            assertInvalid(description, json)
        }
    }

    @Test
    fun rejectsEntireBackupIfAnyPackageHasNoKeyArray() {
        for (value in listOf("null", "{}", "3")) {
            assertInvalid("package value $value", backup("""{"com.valid": [{}], "com.invalid": $value}"""))
        }
    }

    @Test
    fun rejectsTruncatedOrMalformedDocuments() {
        val invalid = mapOf(
            "truncated document" to backup("{}").dropLast(1),
            "extra top-level value" to (backup("{}") + " {}"),
            "trailing array comma" to backup("""{"com.example.app": [{},]}"""),
            "invalid escape within a key" to backup("""{"com.example.app": [{"alias": "\q"}]}"""),
            "invalid number within a key" to backup("""{"com.example.app": [{"key_type": 01}]}"""),
        )

        for ((description, json) in invalid) {
            assertInvalid(description, json)
        }
    }

    @Test
    fun rejectsMalformedUtf8EvenInsideAnOpaqueKey() {
        val (prefix, suffix) = backup("""{"com.example.app": [{"alias": "PLACEHOLDER"}]}""").split("PLACEHOLDER")
        val bytes = prefix.toByteArray() + byteArrayOf(0xc3.toByte(), 0x28) + suffix.toByteArray()

        assertThrows(KeysFile.InvalidKeysFileException::class.java) {
            KeysFile.parseSummary(bytes)
        }
    }

    private fun backup(packages: String, version: String = "1"): String =
        """{"format": "softkeystore-keys", "version": $version, "packages": $packages}"""

    private fun assertInvalid(description: String, json: String) {
        assertThrows(description, KeysFile.InvalidKeysFileException::class.java) {
            KeysFile.parseSummary(json.toByteArray())
        }
    }
}
