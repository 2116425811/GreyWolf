package com.google.zxing.qrcode

import com.google.zxing.BarcodeFormat
import com.google.zxing.BitMatrix

class QRCodeWriter {
    fun encode(text: String, format: BarcodeFormat, w: Int, h: Int): BitMatrix = BitMatrix(w, h)
}
