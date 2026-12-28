package org.json

/** 测试用最小 JSON：够 BiliApi 用的那部分语义，序列化/反序列化都是真的 */
class JSONObject {
    private val map = LinkedHashMap<String, Any?>()

    constructor()

    @Suppress("UNCHECKED_CAST")
    constructor(json: String) {
        map.putAll(Json.parse(json) as Map<String, Any?>)
    }

    fun put(key: String, value: Any?): JSONObject {
        map[key] = value
        return this
    }

    fun has(key: String): Boolean = map.containsKey(key)

    private fun raw(key: String): Any? = map[key]

    /** 与 Android org.json 一致：返回原始值（JSONObject / JSONArray / String / Number / Boolean / null） */
    fun opt(key: String): Any? = when (val v = raw(key)) {
        is Map<*, *> -> wrap(v)
        is List<*> -> wrapArray(v)
        else -> v
    }

    fun getString(key: String): String =
        raw(key) as? String ?: throw RuntimeException("no string: $key")

    fun optString(key: String): String = raw(key)?.toString() ?: ""
    fun optString(key: String, fallback: String): String = raw(key)?.toString() ?: fallback

    fun getInt(key: String): Int = (raw(key) as Number).toInt()
    fun getLong(key: String): Long = (raw(key) as Number).toLong()

    fun optInt(key: String): Int = (raw(key) as? Number)?.toInt() ?: 0
    fun optInt(key: String, fallback: Int): Int = (raw(key) as? Number)?.toInt() ?: fallback
    fun optLong(key: String): Long = (raw(key) as? Number)?.toLong() ?: 0L
    fun optLong(key: String, fallback: Long): Long = (raw(key) as? Number)?.toLong() ?: fallback
    fun optDouble(key: String, fallback: Double = 0.0): Double = (raw(key) as? Number)?.toDouble() ?: fallback
    fun optBoolean(key: String): Boolean = raw(key) as? Boolean ?: false

    fun getJSONObject(key: String): JSONObject =
        wrap(raw(key) ?: throw RuntimeException("no object: $key"))

    fun optJSONObject(key: String): JSONObject? = when (val v = raw(key)) {
        is JSONObject -> v
        is Map<*, *> -> wrap(v)
        else -> null
    }

    fun getJSONArray(key: String): JSONArray =
        wrapArray(raw(key) ?: throw RuntimeException("no array: $key"))

    fun optJSONArray(key: String): JSONArray? = raw(key)?.let { wrapArray(it) }

    override fun toString(): String = Json.write(map)

    companion object {
        fun wrap(v: Any?): JSONObject {
            if (v is JSONObject) return v
            val o = JSONObject()
            @Suppress("UNCHECKED_CAST")
            (v as Map<String, Any?>).forEach { (k, value) -> o.put(k, value) }
            return o
        }

        fun wrapArray(v: Any?): JSONArray {
            if (v is JSONArray) return v
            val a = JSONArray()
            @Suppress("UNCHECKED_CAST")
            (v as List<Any?>).forEach { a.put(it) }
            return a
        }
    }
}

class JSONArray {
    private val list = ArrayList<Any?>()

    constructor()

    constructor(json: String) {
        @Suppress("UNCHECKED_CAST")
        list.addAll(Json.parse(json) as List<Any?>)
    }

    fun put(value: Any?): JSONArray {
        list.add(value)
        return this
    }

    fun length(): Int = list.size

    fun getJSONObject(index: Int): JSONObject = JSONObject.wrap(list[index])
    fun getInt(index: Int): Int = (list[index] as Number).toInt()
    fun getLong(index: Int): Long = (list[index] as Number).toLong()
    fun getString(index: Int): String = list[index] as String
    /** 与 Android org.json 一致：返回原始元素 */
    fun opt(index: Int): Any? = when (val v = list.getOrNull(index)) {
        is Map<*, *> -> JSONObject.wrap(v)
        is List<*> -> JSONObject.wrapArray(v)
        else -> v
    }
    fun optJSONObject(index: Int): JSONObject? = when (val v = list.getOrNull(index)) {
        is JSONObject -> v
        is Map<*, *> -> JSONObject.wrap(v)
        else -> null
    }
    fun optInt(index: Int, fallback: Int): Int =
        (list.getOrNull(index) as? Number)?.toInt() ?: fallback
    fun optString(index: Int, fallback: String): String =
        (list.getOrNull(index) as? String) ?: fallback

    override fun toString(): String = Json.write(list)
}

private object Json {

    fun write(value: Any?): String = when (value) {
        null -> "null"
        is String -> "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
        is JSONObject, is JSONArray -> value.toString()
        is Boolean, is Number -> value.toString()
        is Map<*, *> -> value.entries.joinToString(",", "{", "}") {
            write(it.key.toString()) + ":" + write(it.value)
        }
        is List<*> -> value.joinToString(",", "[", "]") { write(it) }
        else -> write(value.toString())
    }

    fun parse(text: String): Any? = Parser(text).value()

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
            i++
            ws()
            if (i < s.length && s[i] == '}') { i++; return o }
            while (i < s.length) {
                ws()
                val k = str()
                ws()
                i++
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
            i++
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
            i++
            while (i < s.length && s[i] != '"') {
                if (s[i] == '\\') {
                    i++
                    when (s[i]) {
                        'n' -> sb.append('\n')
                        't' -> sb.append('\t')
                        'r' -> sb.append('\r')
                        'u' -> {
                            sb.append(s.substring(i + 1, i + 5).toInt(16).toChar())
                            i += 4
                        }
                        else -> sb.append(s[i])
                    }
                } else {
                    sb.append(s[i])
                }
                i++
            }
            i++
            return sb.toString()
        }

        fun num(): Any {
            val start = i
            while (i < s.length && (s[i].isDigit() || s[i] in "-+.eE")) i++
            val raw = s.substring(start, i)
            return if (raw.contains('.') || raw.contains('e') || raw.contains('E')) raw.toDouble() else raw.toLong()
        }
    }
}
