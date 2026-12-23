package org.hddq.softkeystore.data

/**
 * Lightweight inspector for `softkeystore-keys` JSON files (version 1):
 *
 *     { "format": "softkeystore-keys", "version": 1,
 *       "packages": { "<package>": [ <key>, ... ] } }
 *
 * Only reads the header and per-package key counts so the app can validate a file
 * and let the user pick which apps to import; the full file is passed to the
 * `softkeystore` CLI untouched.
 */
object KeysFile {
    const val FORMAT = "softkeystore-keys"
    const val VERSION = 1

    class InvalidKeysFileException(message: String) : Exception(message)

    /** Returns packageName -> key count for every package in the file. */
    fun parseSummary(bytes: ByteArray): Map<String, Int> {
        val text = try {
            bytes.decodeToString(throwOnInvalidSequence = true)
        } catch (_: CharacterCodingException) {
            throw InvalidKeysFileException("not UTF-8")
        }
        val root = try {
            JsonReader(text).readDocument()
        } catch (e: InvalidKeysFileException) {
            throw e
        } catch (e: RuntimeException) {
            throw InvalidKeysFileException(e.message ?: "invalid JSON")
        }
        if (root !is Map<*, *>) throw InvalidKeysFileException("root is not an object")
        val format = root["format"] as? String
        if (format != FORMAT) throw InvalidKeysFileException("unexpected format")
        val version = (root["version"] as? Number)?.toLong()
        if (version != VERSION.toLong()) throw InvalidKeysFileException("unsupported version")
        val packages = root["packages"] as? Map<*, *>
            ?: throw InvalidKeysFileException("missing packages")

        val out = linkedMapOf<String, Int>()
        for ((k, v) in packages) {
            val pkg = k as? String ?: continue
            val keys = v as? List<*> ?: throw InvalidKeysFileException("invalid key list for $pkg")
            if (keys.isNotEmpty()) out[pkg] = keys.size
        }
        return out
    }

    /** Minimal RFC 8259 JSON parser (pure Kotlin so it runs in JVM unit tests without Android stubs). */
    private class JsonReader(private val s: String) {
        private var pos = 0

        fun readDocument(): Any? {
            val value = readValue()
            skipWhitespace()
            if (pos != s.length) error("trailing characters")
            return value
        }

        private fun readValue(): Any? {
            skipWhitespace()
            if (pos >= s.length) error("unexpected end of input")
            return when (s[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't' -> readLiteral("true", true)
                'f' -> readLiteral("false", false)
                'n' -> readLiteral("null", null)
                '-', in '0'..'9' -> readNumber()
                else -> error("unexpected char '${s[pos]}'")
            }
        }

        private fun readObject(): Map<String, Any?> {
            pos++ // '{'
            skipWhitespace()
            val map = linkedMapOf<String, Any?>()
            if (peek() == '}') {
                pos++
                return map
            }
            while (true) {
                skipWhitespace()
                if (peek() != '"') error("expected string key")
                val key = readString()
                skipWhitespace()
                expect(':')
                map[key] = readValue()
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> error("expected ',' or '}'")
                }
            }
        }

        private fun readArray(): List<Any?> {
            pos++ // '['
            skipWhitespace()
            val list = mutableListOf<Any?>()
            if (peek() == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(readValue())
                skipWhitespace()
                when (peek()) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> error("expected ',' or ']'")
                }
            }
        }

        private fun readString(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= s.length) error("unterminated escape")
                        when (val e = s[pos++]) {
                            '"', '\\', '/' -> sb.append(e)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > s.length) error("invalid unicode escape")
                                val hex = s.substring(pos, pos + 4)
                                pos += 4
                                sb.append(hex.toInt(16).toChar())
                            }
                            else -> error("invalid escape '\\$e'")
                        }
                    }
                    else -> {
                        if (c.code < 0x20) error("unescaped control character")
                        sb.append(c)
                    }
                }
            }
            error("unterminated string")
        }

        private fun readNumber(): Number {
            val start = pos
            if (peek() == '-') pos++
            if (pos >= s.length || s[pos] !in '0'..'9') error("invalid number")
            if (s[pos] == '0') {
                pos++
            } else {
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            var isFloat = false
            if (peek() == '.') {
                isFloat = true
                pos++
                if (pos >= s.length || s[pos] !in '0'..'9') error("invalid fraction")
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            if (peek() == 'e' || peek() == 'E') {
                isFloat = true
                pos++
                if (peek() == '+' || peek() == '-') pos++
                if (pos >= s.length || s[pos] !in '0'..'9') error("invalid exponent")
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            val token = s.substring(start, pos)
            return if (isFloat) {
                token.toDoubleOrNull() ?: error("invalid double")
            } else {
                token.toLongOrNull() ?: token.toDoubleOrNull() ?: error("invalid number")
            }
        }

        private fun readLiteral(expected: String, value: Any?): Any? {
            if (!s.startsWith(expected, pos)) error("expected '$expected'")
            pos += expected.length
            return value
        }

        private fun skipWhitespace() {
            while (pos < s.length && (s[pos] == ' ' || s[pos] == '\t' || s[pos] == '\n' || s[pos] == '\r')) {
                pos++
            }
        }

        private fun peek(): Char? = if (pos < s.length) s[pos] else null

        private fun expect(c: Char) {
            if (pos >= s.length || s[pos] != c) error("expected '$c'")
            pos++
        }
    }
}
