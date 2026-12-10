package com.example.pachong.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File

/** 下载保存位置设置：相册、应用私有目录、自定义文件夹（SAF） */
object DownloadPrefs {

    const val MODE_GALLERY = "gallery"
    const val MODE_PRIVATE = "private"
    const val MODE_TREE = "tree"

    private const val SP = "download"

    private var appContext: Context? = null

    var mode by mutableStateOf(MODE_GALLERY)
        private set

    var treeUri by mutableStateOf("")
        private set

    fun init(context: Context) {
        appContext = context.applicationContext
        val sp = context.getSharedPreferences(SP, Context.MODE_PRIVATE)
        mode = sp.getString("mode", MODE_GALLERY) ?: MODE_GALLERY
        treeUri = sp.getString("tree", "") ?: ""
    }

    fun chooseMode(value: String) {
        mode = value
        appContext?.getSharedPreferences(SP, Context.MODE_PRIVATE)?.edit()?.putString("mode", value)?.apply()
    }

    fun chooseTree(value: String) {
        treeUri = value
        appContext?.getSharedPreferences(SP, Context.MODE_PRIVATE)?.edit()?.putString("tree", value)?.apply()
        if (value.isNotEmpty()) chooseMode(MODE_TREE)
    }

    /** 下载过程中的暂存目录；最终文件会按设置搬走 */
    fun stagingDir(context: Context): File =
        File(context.getExternalFilesDir(null), "Movies").apply { mkdirs() }

    fun describe(context: Context): String = when (mode) {
        MODE_PRIVATE -> "应用私有目录"
        MODE_TREE -> {
            val name = runCatching {
                android.provider.DocumentsContract.getTreeDocumentId(android.net.Uri.parse(treeUri))
                    ?.substringAfter(':')
            }.getOrNull()
            if (name.isNullOrEmpty()) "自定义文件夹" else "自定义文件夹：$name"
        }
        else -> "相册 Movies/GreyWolf"
    }
}
