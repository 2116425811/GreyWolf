package android.net

class Uri(val value: String = "") {
    companion object {
        fun parse(text: String): Uri = Uri(text)
        fun fromFile(file: java.io.File): Uri = Uri("file://" + file.absolutePath)
    }

    override fun toString(): String = value
}
