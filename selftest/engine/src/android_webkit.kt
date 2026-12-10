package android.webkit

class CookieManager {
    fun getCookie(url: String): String? = null

    companion object {
        fun getInstance(): CookieManager = CookieManager()
    }
}
