package android.graphics

class Bitmap(val width: Int, val height: Int) {
    enum class Config { RGB_565, ARGB_8888 }
    fun setPixel(x: Int, y: Int, color: Int) {}
    companion object {
        fun createBitmap(w: Int, h: Int, cfg: Config): Bitmap = Bitmap(w, h)
    }
}

object Color {
    const val BLACK = -16777216
    const val WHITE = -1
}
