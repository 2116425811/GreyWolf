package android.os

class Looper private constructor() {
    companion object {
        private val instance = Looper()
        fun getMainLooper(): Looper = instance
        fun myLooper(): Looper? = instance
    }
}

class Handler(looper: Looper) {
    fun post(r: Runnable): Boolean {
        r.run()
        return true
    }
}

object Build {
    object VERSION {
        const val SDK_INT: Int = 34
    }

    object VERSION_CODES {
        const val Q: Int = 29
    }
}

object Environment {
    const val DIRECTORY_MOVIES: String = "Movies"
    const val DIRECTORY_PICTURES: String = "Pictures"
}
