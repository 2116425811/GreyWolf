package org.json

/** 运行测试用的最小 JSON 实现：能真正序列化/反序列化，保证持久化路径被测到 */
class JSONObject {
    private val map = LinkedHashMap<String, Any?>()

    constructor()

    @Suppress("UNCHECKED_CAST")
    constructor(json: String) {
        val parsed = Json.parse(json) as Map<String, Any?>
        map.putAll(parsed)
    }

    fun put(key: String, value: Any?): JSONObject {
        map[key] = value
        return this
    }

    fun opt(key: String): Any? = when (val v = map[key]) {
        is Map<*, *> -> {
            val o = JSONObject()
            @Suppress("UNCHECKED_CAST")
            (v as Map<String, Any?>).forEach { (k, value) -> o.put(k, value) }
            o
        }
        is List<*> -> {
            val a = JSONArray()
            v.forEach { a.put(it) }
            a
        }
        else -> v
    }

    fun optString(key: String): String = map[key]?.toString() ?: ""
    fun optString(key: String, fallback: String): String = map[key]?.toString() ?: fallback
    fun optLong(key: String): Long = (map[key] as? Number)?.toLong() ?: 0L
    fun optDouble(key: String, fallback: Double = 0.0): Double = (map[key] as? Number)?.toDouble() ?: fallback
    fun optInt(key: String): Int = (map[key] as? Number)?.toInt() ?: 0
    fun optInt(key: String, fallback: Int): Int = (map[key] as? Number)?.toInt() ?: fallback
    fun optBoolean(key: String): Boolean = map[key] as? Boolean ?: false

    fun optJSONObject(key: String): JSONObject? = when (val v = map[key]) {
        is JSONObject -> v
        is Map<*, *> -> {
            val o = JSONObject()
            @Suppress("UNCHECKED_CAST")
            (v as Map<String, Any?>).forEach { (k, value) -> o.put(k, value) }
            o
        }
        else -> null
    }

    fun optJSONArray(key: String): JSONArray? = when (val v = map[key]) {
        is JSONArray -> v
        is List<*> -> {
            val a = JSONArray()
            v.forEach { a.put(it) }
            a
        }
        else -> null
    }

    override fun toString(): String = Json.write(map)
}

class JSONArray {
    private val list = ArrayList<Any?>()

    constructor()

    constructor(json: String) {
        val parsed = Json.parse(json) as List<Any?>
        list.addAll(parsed)
    }

    fun put(value: Any?): JSONArray {
        list.add(value)
        return this
    }

    fun length(): Int = list.size
    @Suppress("UNCHECKED_CAST")
    fun getJSONObject(index: Int): JSONObject {
        val v = list[index]
        if (v is JSONObject) return v
        val o = JSONObject()
        (v as Map<String, Any?>).forEach { (k, value) -> o.put(k, value) }
        return o
    }

    fun optJSONObject(index: Int): JSONObject? {
        val v = list.getOrNull(index) ?: return null
        if (v is JSONObject) return v
        if (v !is Map<*, *>) return null
        val o = JSONObject()
        @Suppress("UNCHECKED_CAST")
        (v as Map<String, Any?>).forEach { (k, value) -> o.put(k, value) }
        return o
    }

    fun opt(index: Int): Any? = when (val v = list.getOrNull(index)) {
        is Map<*, *> -> {
            val o = JSONObject()
            @Suppress("UNCHECKED_CAST")
            (v as Map<String, Any?>).forEach { (k, value) -> o.put(k, value) }
            o
        }
        is List<*> -> {
            val a = JSONArray()
            v.forEach { a.put(it) }
            a
        }
        else -> v
    }

    fun optString(index: Int, fallback: String): String = (list.getOrNull(index) as? String) ?: fallback

    override fun toString(): String = Json.write(list)
}

private object Json {

    fun write(value: Any?): String = when (value) {
        null -> "null"
        is String -> "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        is JSONObject -> value.toString()
        is JSONArray -> value.toString()
        is Boolean -> value.toString()
        is Number -> value.toString()
        is Map<*, *> -> value.entries.joinToString(",", "{", "}") {
            write(it.key.toString()) + ":" + write(it.value)
        }
        is List<*> -> value.joinToString(",", "[", "]") { write(it) }
        else -> write(value.toString())
    }

    fun parse(text: String): Any? {
        val p = Parser(text)
        val v = p.value()
        return v
    }

    private class Parser(val s: String) {
        var i = 0

        fun ws() {
            while (i < s.length && s[i].isWhitespace()) i++
        }

        fun value(): Any? {
            ws()
            if (i >= s.length) return null
            return when (s[i]) {
                '{' -> obj()
                '[' -> arr()
                '"' -> str()
                't' -> { i += 4; true }
                'f' -> { i += 5; false }
                'n' -> { i += 4; null }
                else -> num()
            }
        }

        fun obj(): MutableMap<String, Any?> {
            val o = LinkedHashMap<String, Any?>()
            i++ // {
            ws()
            if (i < s.length && s[i] == '}') { i++; return o }
            while (i < s.length) {
                ws()
                val k = str()
                ws()
                i++ // :
                o[k] = value()
                ws()
                if (i < s.length && s[i] == ',') { i++; continue }
                if (i < s.length && s[i] == '}') { i++; break }
                break
            }
            return o
        }

        fun arr(): MutableList<Any?> {
            val a = ArrayList<Any?>()
            i++ // [
            ws()
            if (i < s.length && s[i] == ']') { i++; return a }
            while (i < s.length) {
                a.add(value())
                ws()
                if (i < s.length && s[i] == ',') { i++; continue }
                if (i < s.length && s[i] == ']') { i++; break }
                break
            }
            return a
        }

        fun str(): String {
            val sb = StringBuilder()
            i++ // "
            while (i < s.length && s[i] != '"') {
                if (s[i] == '\\') {
                    i++
                    when (s[i]) {
                        'n' -> sb.append('\n')
                        't' -> sb.append('\t')
                        'r' -> sb.append('\r')
                        else -> sb.append(s[i])
                    }
                } else {
                    sb.append(s[i])
                }
                i++
            }
            i++ // closing "
            return sb.toString()
        }

        fun num(): Any {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] == '-' || s[i] == '+' || s[i] == '.' || s[i] == 'e' || s[i] == 'E')) i++
            val raw = s.substring(start, i)
            return if (raw.contains('.') || raw.contains('e') || raw.contains('E')) raw.toDouble() else raw.toLong()
        }
    }
}
