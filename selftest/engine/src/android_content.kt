package android.content

open class Context {
    val cacheDir: java.io.File =
        java.io.File(System.getProperty("test.appdir") ?: "/tmp/rtapp", "cache").apply { mkdirs() }
    open val applicationContext: Context get() = this

    open fun getExternalFilesDir(type: String?): java.io.File? =
        java.io.File(System.getProperty("test.appdir") ?: "/tmp/gw-app")

    open fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        SharedPreferences(name)

    open val contentResolver: ContentResolver get() = ContentResolver()

    companion object {
        const val MODE_PRIVATE = 0
    }
}

class SharedPreferences(private val name: String) {
    private fun file(): java.io.File {
        val dir = java.io.File(System.getProperty("test.appdir") ?: "/tmp/gw-app")
        dir.mkdirs()
        return java.io.File(dir, "prefs_$name.txt")
    }

    private fun load(): MutableMap<String, String> {
        val map = LinkedHashMap<String, String>()
        val f = file()
        if (!f.exists()) return map
        f.readLines().forEach { line ->
            val idx = line.indexOf('\t')
            if (idx > 0) map[line.substring(0, idx)] = line.substring(idx + 1)
        }
        return map
    }

    fun getString(key: String, defValue: String?): String? = load()[key] ?: defValue

    fun edit(): Editor = Editor()

    inner class Editor {
        private val pending = LinkedHashMap<String, String>()

        fun putString(key: String, value: String?): Editor {
            if (value != null) pending[key] = value
            return this
        }

        fun commit(): Boolean {
            apply()
            return true
        }

        fun apply() {
            val map = load()
            map.putAll(pending)
            file().writeText(map.entries.joinToString("\n") { "${it.key}\t${it.value}" })
        }
    }
}

class ContentValues {
    val map = HashMap<String, String>()
    fun put(key: String, value: String?) { map[key] = value ?: "" }
    fun put(key: String, value: Int) { map[key] = value.toString() }
    fun put(key: String, value: Long) { map[key] = value.toString() }
    fun clear() { map.clear() }
}

class ContentResolver {
    companion object {
        val files = HashMap<String, java.io.File>()
        val history = ArrayList<ContentValues>()
        private var seq = 0
    }

    fun insert(url: android.net.Uri, values: ContentValues?): android.net.Uri? {
        val dir = System.getProperty("test.gallerydir") ?: return null
        val name = values?.map?.get("_display_name") ?: "file${++seq}.mp4"
        val f = java.io.File(dir, name)
        f.parentFile?.mkdirs()
        val u = android.net.Uri("content://media/external/video/${++seq}")
        files[u.value] = f
        history.add(ContentValues().also { c -> c.map.putAll(values?.map.orEmpty()) })
        return u
    }

    fun openOutputStream(uri: android.net.Uri): java.io.OutputStream? =
        files[uri.value]?.outputStream()

    fun update(
        uri: android.net.Uri,
        values: ContentValues?,
        where: String?,
        args: Array<String>?
    ): Int = 1

    fun delete(uri: android.net.Uri, where: String?, args: Array<String>?): Int {
        val f = files.remove(uri.value)
        f?.delete()
        return 1
    }
}
