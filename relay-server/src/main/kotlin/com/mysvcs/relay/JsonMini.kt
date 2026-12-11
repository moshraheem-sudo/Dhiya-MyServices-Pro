package com.mysvcs.relay

/**
 * Minimal strict JSON parser/writer for the broker's flat control messages.
 * Deliberately dependency-free (pure JDK) so the broker stays auditable.
 * Parses to Map<String, Any?> / List<Any?> / String / Double / Boolean / null.
 */
object JsonMini {

    class ParseException(message: String) : Exception(message)

    fun parse(text: String): Any? {
        val p = Parser(text)
        val v = p.value()
        p.skipWs()
        if (!p.atEnd()) throw ParseException("trailing characters at ${p.pos}")
        return v
    }

    @Suppress("UNCHECKED_CAST")
    fun asObject(v: Any?): Map<String, Any?> = (v as? Map<String, Any?>) ?: emptyMap()

    fun str(obj: Map<String, Any?>, key: String): String? = obj[key] as? String
    fun int(obj: Map<String, Any?>, key: String, default: Int = 0): Int =
        (obj[key] as? Number)?.toInt() ?: default
    fun long(obj: Map<String, Any?>, key: String, default: Long = 0L): Long =
        (obj[key] as? Number)?.toLong() ?: default
    fun bool(obj: Map<String, Any?>, key: String, default: Boolean = false): Boolean =
        (obj[key] as? Boolean) ?: default

    /** Escape a string for JSON output (including the closing quote context). */
    fun escape(s: String): String {
        val sb = StringBuilder(s.length + 8)
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code < 0x20) sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
            }
        }
        return sb.toString()
    }

    fun objJson(vararg fields: Pair<String, String>): String =
        fields.joinToString(",", "{", "}") { "\"${it.first}\":${it.second}" }

    fun strField(v: String): String = "\"" + escape(v) + "\""

    private class Parser(private val s: String) {
        var pos = 0
        fun atEnd() = pos >= s.length
        fun skipWs() { while (pos < s.length && s[pos].isWhitespace()) pos++ }

        fun value(): Any? {
            skipWs()
            if (atEnd()) throw ParseException("unexpected end")
            return when (s[pos]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> string()
                't' -> lit("true", true)
                'f' -> lit("false", false)
                'n' -> lit("null", null)
                else -> number()
            }
        }

        private fun lit(word: String, v: Any?): Any? {
            if (!s.regionMatches(pos, word, 0, word.length)) throw ParseException("bad literal at $pos")
            pos += word.length
            return v
        }

        private fun obj(): Map<String, Any?> {
            val m = LinkedHashMap<String, Any?>()
            pos++ // {
            skipWs()
            if (!atEnd() && s[pos] == '}') { pos++; return m }
            while (true) {
                skipWs()
                val key = string()
                skipWs()
                if (atEnd() || s[pos] != ':') throw ParseException("expected ':' at $pos")
                pos++
                m[key] = value()
                skipWs()
                if (atEnd()) throw ParseException("unterminated object")
                when (s[pos]) {
                    ',' -> pos++
                    '}' -> { pos++; return m }
                    else -> throw ParseException("expected ',' or '}' at $pos")
                }
            }
        }

        private fun arr(): List<Any?> {
            val l = ArrayList<Any?>()
            pos++ // [
            skipWs()
            if (!atEnd() && s[pos] == ']') { pos++; return l }
            while (true) {
                l.add(value())
                skipWs()
                if (atEnd()) throw ParseException("unterminated array")
                when (s[pos]) {
                    ',' -> pos++
                    ']' -> { pos++; return l }
                    else -> throw ParseException("expected ',' or ']' at $pos")
                }
            }
        }

        private fun string(): String {
            if (atEnd() || s[pos] != '"') throw ParseException("expected string at $pos")
            pos++
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= s.length) throw ParseException("bad escape")
                        when (val e = s[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > s.length) throw ParseException("bad \\u escape")
                                sb.append(s.substring(pos, pos + 4).toInt(16).toChar())
                                pos += 4
                            }
                            else -> throw ParseException("bad escape \\$e")
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw ParseException("unterminated string")
        }

        private fun number(): Double {
            val start = pos
            if (!atEnd() && s[pos] == '-') pos++
            while (!atEnd() && (s[pos].isDigit() || s[pos] == '.' || s[pos] == 'e' || s[pos] == 'E' || s[pos] == '+' || s[pos] == '-')) pos++
            if (start == pos) throw ParseException("bad value at $pos")
            return s.substring(start, pos).toDoubleOrNull() ?: throw ParseException("bad number at $start")
        }
    }
}
