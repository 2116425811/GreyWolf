package android.provider

object MediaStore {
    const val VOLUME_EXTERNAL_PRIMARY: String = "external_primary"

    object Video {
        object Media {
            val EXTERNAL_CONTENT_URI: android.net.Uri = android.net.Uri()
            fun getContentUri(volumeName: String): android.net.Uri = android.net.Uri()

            const val DISPLAY_NAME: String = "_display_name"
            const val MIME_TYPE: String = "mime_type"
            const val RELATIVE_PATH: String = "relative_path"
            const val IS_PENDING: String = "is_pending"
        }
    }
}

object DocumentsContract {
    fun getTreeDocumentId(uri: android.net.Uri): String = uri.value
}
