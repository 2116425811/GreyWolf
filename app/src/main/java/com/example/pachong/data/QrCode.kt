package com.example.pachong.data

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

/**
 * 纯 JVM 二维码矩阵（不依赖 android.graphics），Android 与桌面端共用。
 * 返回 size×size 布尔数组，matrix[x][y] 为 true 表示黑色模块。
 */
object QrCode {
    fun matrix(text: String, size: Int = 512): Array<BooleanArray> {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size)
        return Array(size) { x -> BooleanArray(size) { y -> m[x, y] } }
    }
}
