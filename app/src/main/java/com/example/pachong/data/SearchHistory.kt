package com.example.pachong.data

import android.content.Context
import org.json.JSONArray

/** 搜索关键词历史：最近 10 条，去重，最新在前 */
object SearchHistory {

    private const val PREFS = "search_history"
    private const val KEY = "items"
    private const val MAX = 10

    private var appContext: Context? = null
    private var cache: MutableList<String>? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    @Synchronized
    fun list(): List<String> {
        cache?.let { return it.toList() }
        val ctx = appContext ?: return emptyList()
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        val items = mutableListOf<String>()
        if (!raw.isNullOrEmpty()) {
            runCatching {
                val arr = JSONArray(raw)
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i)
                    if (s.isNotEmpty()) items.add(s)
                }
            }
        }
        cache = items
        return items.toList()
    }

    @Synchronized
    fun add(keyword: String) {
        val k = keyword.trim()
        if (k.isEmpty()) return
        val items = list().toMutableList()
        items.removeAll { it.equals(k, ignoreCase = true) }
        items.add(0, k)
        while (items.size > MAX) items.removeAt(items.size - 1)
        cache = items
        write(items)
    }

    @Synchronized
    fun clear() {
        cache = mutableListOf()
        write(emptyList())
    }

    private fun write(items: List<String>) {
        val ctx = appContext ?: return
        val arr = JSONArray()
        items.forEach { arr.put(it) }
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY, arr.toString()).commit()
    }
}
