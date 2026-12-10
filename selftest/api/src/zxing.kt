package com.google.zxing

enum class BarcodeFormat { QR_CODE }

class BitMatrix(val w: Int, val h: Int) {
    operator fun get(x: Int, y: Int): Boolean = (x + y) % 2 == 0
}
