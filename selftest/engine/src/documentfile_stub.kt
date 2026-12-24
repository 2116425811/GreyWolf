package androidx.documentfile.provider

import android.net.Uri

/** 测试用：SAF 未参与 JVM 场景，只保证编译 */
class DocumentFile(val uri: Uri) {
    val isFile: Boolean get() = true
    val isDirectory: Boolean get() = false
    fun findFile(name: String): DocumentFile? = null
    fun createDirectory(name: String): DocumentFile? = null
    fun createFile(mime: String, name: String): DocumentFile? = null
    fun delete(): Boolean = true

    companion object {
        fun fromTreeUri(context: android.content.Context, uri: Uri): DocumentFile? = null
        fun fromSingleUri(context: android.content.Context, uri: Uri): DocumentFile? = null
    }
}
