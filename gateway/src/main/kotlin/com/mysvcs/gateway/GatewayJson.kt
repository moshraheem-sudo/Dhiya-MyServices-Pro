package com.mysvcs.gateway

/**
 * Minimal JSON reader/writer for the gateway↔broker control frames
 * (Phase 7C.2-B). Zero dependencies by design: the gateway runtime must
 * stay independently auditable like the broker. Parses to
 * Map<String, Any?> / List<Any?> / String / Double / Boolean / null and
 * fails soft (null) on malformed input — callers treat null as an error
 * frame, never as partial trust.
 */
object GatewayJson {

    fun parse(text: String): Any? = try {
        val p = Parser(text)
        val v = p.value()
        p.ws()
        if (p.pos != text.length) null else v
    } catch (_: Exception) {
        null
    }

    @Suppress("UNCHECKED_CAST")
    fun asObject(v: Any?): Map<String, Any?>? = v as? Map<String, Any?>

    fun str(obj: Map<String, Any?>?, key: String): String? =
        (obj?.get(key) as? String)?.takeIf { it.isNotBlank() }

    fun long(obj: Map<String, Any?>?, key: String, default: Long = 0L): Long =
        (obj?.get(key) as? Number)?.toLong() ?: default

    fun escape(s: String): String = buildString {
        for (c in s) {
            when (c) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> if (c.code < 0x20) append("\\u%04x".format(c.code)) else append(c)
            }
        }
    }

    /** Flat object builder for the control frames this runtime sends. */
    fun obj(vararg pairs: Pair<String, Any?>): String = buildString {
        append("{")
        pairs.forEachIndexed { i, (k, v) ->
            if (i > 0) append(",")
            append('"').append(escape(k)).append("\":")
            when (v) {
                null -> append("null")
                is String -> append('"').append(escape(v)).append('"')
                is Number, is Boolean -> append(v.toString())
                else -> append('"').append(escape(v.toString())).append('"')
            }
        }
        append("}")
    }

    private class Parser(private val s: String) {
        var pos = 0

        fun ws() { while (pos < s.length && s[pos].isWhitespace()) pos++ }

        fun value(): Any? {
            ws()
            if (pos >= s.length) throw IllegalArgumentException("eof")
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

        private fun obj(): Map<String, Any?> {
            pos++ // {
            val out = LinkedHashMap<String, Any?>()
            ws()
            if (pos < s.length && s[pos] == '}') { pos++; return out }
            while (true) {
                ws()
                val key = string()
                ws()
                expect(':')
                out[key] = value()
                ws()
                if (pos < s.length && s[pos] == ',') { pos++; continue }
                expect('}')
                return out
            }
        }

        private fun arr(): List<Any?> {
            pos++ // [
            val out = ArrayList<Any?>()
            ws()
            if (pos < s.length && s[pos] == ']') { pos++; return out }
            while (true) {
                out.add(value())
                ws()
                if (pos < s.length && s[pos] == ',') { pos++; continue }
                expect(']')
                return out
            }
        }

        private fun string(): String {
            expect('"')
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= s.length) throw IllegalArgumentException("bad escape")
                        when (val e = s[pos++]) {
                            '"', '\\', '/' -> sb.append(e)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > s.length) throw IllegalArgumentException("bad \\u")
                                sb.append(s.substring(pos, pos + 4).toInt(16).toChar())
                                pos += 4
                            }
                            else -> throw IllegalArgumentException("bad escape $e")
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw IllegalArgumentException("unterminated string")
        }

        private fun number(): Double {
            val start = pos
            while (pos < s.length && s[pos] in "-+0123456789.eE") pos++
            if (start == pos) throw IllegalArgumentException("bad value")
            return s.substring(start, pos).toDouble()
        }

        private fun lit(word: String, v: Any?): Any? {
            if (!s.startsWith(word, pos)) throw IllegalArgumentException("bad literal")
            pos += word.length
            return v
        }

        private fun expect(c: Char) {
            ws()
            if (pos >= s.length || s[pos] != c) throw IllegalArgumentException("expected $c")
            pos++
        }
    }
}
