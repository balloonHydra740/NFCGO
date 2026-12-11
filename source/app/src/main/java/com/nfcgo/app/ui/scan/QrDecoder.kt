package com.nfcgo.app.ui.scan

import android.graphics.Bitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer

/**
 * 二维码解码：只解 QR，尽量提高容错。
 *
 * 相机预览给的是 NV21 的 Y 平面，直接构造 [PlanarYUVLuminanceSource]；
 * 传感器方向和相册图片方向都可能不一致，所以原图 + 三个旋转方向都试一遍。
 */
object QrDecoder {

    private fun reader(): MultiFormatReader = MultiFormatReader().apply {
        setHints(
            mapOf(
                DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
                DecodeHintType.TRY_HARDER to true,
                DecodeHintType.CHARACTER_SET to "UTF-8",
            ),
        )
    }

    fun decodeYuv(data: ByteArray, width: Int, height: Int): String? {
        if (width <= 0 || height <= 0) return null
        val source = runCatching {
            PlanarYUVLuminanceSource(data, width, height, 0, 0, width, height, false)
        }.getOrNull() ?: return null
        return decodeSource(source)
    }

    fun decodeBitmap(bitmap: Bitmap): String? {
        val w = bitmap.width
        val h = bitmap.height
        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)
        return decodeSource(RGBLuminanceSource(w, h, pixels))
    }

    private fun decodeSource(source: LuminanceSource): String? {
        val multi = reader()
        fun attempt(src: LuminanceSource): String? = runCatching {
            multi.decodeWithState(BinaryBitmap(HybridBinarizer(src)))
        }.getOrNull()?.text

        var current = source
        for (i in 0 until 4) {
            attempt(current)?.let { return it }
            val next = if (current.isRotateSupported) {
                runCatching { current.rotateCounterClockwise() }.getOrNull()
            } else {
                null
            }
            if (next == null) break
            current = next
        }
        return null
    }
}
