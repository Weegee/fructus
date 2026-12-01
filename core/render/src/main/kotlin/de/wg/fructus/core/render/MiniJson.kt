// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.core.render

/**
 * A small JSON reader for sliders.json. It exists because `org.json` of android.jar is a stub in
 * JVM unit tests, and the mapping from slider values to shader numbers must be testable there.
 * Objects become `Map<String, Any?>`, arrays `List<Any?>`, numbers `Double`.
 */
internal object MiniJson {
    fun parse(text: String): Any? {
        val reader = Reader(text)
        val value = reader.value()
        reader.skipSpace()
        require(reader.atEnd()) { "JSON: text after the value at ${reader.pos}" }
        return value
    }

    private class Reader(val s: String) {
        var pos = 0

        fun atEnd() = pos >= s.length

        fun skipSpace() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        fun value(): Any? {
            skipSpace()
            require(pos < s.length) { "JSON: unexpected end" }
            return when (val c = s[pos]) {
                '{' -> obj()
                '[' -> array()
                '"' -> string()
                't' -> literal("true", true)
                'f' -> literal("false", false)
                'n' -> literal("null", null)
                else -> if (c == '-' || c.isDigit()) number() else error("JSON: unexpected '$c' at $pos")
            }
        }

        private fun literal(word: String, v: Any?): Any? {
            require(s.startsWith(word, pos)) { "JSON: bad literal at $pos" }
            pos += word.length
            return v
        }

        private fun number(): Double {
            val start = pos
            while (pos < s.length && (s[pos].isDigit() || s[pos] in "+-.eE")) pos++
            return s.substring(start, pos).toDouble()
        }

        private fun string(): String {
            pos++ // opening quote
            val out = StringBuilder()
            while (true) {
                require(pos < s.length) { "JSON: unterminated string" }
                val c = s[pos++]
                when (c) {
                    '"' -> return out.toString()
                    '\\' -> {
                        val e = s[pos++]
                        when (e) {
                            'n' -> out.append('\n')
                            't' -> out.append('\t')
                            'r' -> out.append('\r')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000c')
                            'u' -> {
                                out.append(s.substring(pos, pos + 4).toInt(16).toChar())
                                pos += 4
                            }
                            else -> out.append(e)
                        }
                    }
                    else -> out.append(c)
                }
            }
        }

        private fun array(): List<Any?> {
            pos++
            val list = ArrayList<Any?>()
            skipSpace()
            if (s[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                list.add(value())
                skipSpace()
                when (s[pos++]) {
                    ',' -> continue
                    ']' -> return list
                    else -> error("JSON: expected ',' or ']' at ${pos - 1}")
                }
            }
        }

        private fun obj(): Map<String, Any?> {
            pos++
            val map = LinkedHashMap<String, Any?>()
            skipSpace()
            if (s[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipSpace()
                require(s[pos] == '"') { "JSON: expected a key at $pos" }
                val key = string()
                skipSpace()
                require(s[pos++] == ':') { "JSON: expected ':' at ${pos - 1}" }
                map[key] = value()
                skipSpace()
                when (s[pos++]) {
                    ',' -> continue
                    '}' -> return map
                    else -> error("JSON: expected ',' or '}' at ${pos - 1}")
                }
            }
        }
    }
}
