package io.github.aftercolour.lyra.ui

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder

/** The QR code in a picture given by its brightness, or null. */
internal fun readCode(light: ByteArray, stride: Int, width: Int, height: Int): String? {
    val picture = PlanarYUVLuminanceSource(light, stride, height, 0, 0, width, height, false)
    // A dark theme can turn the colors around.
    return read(picture) ?: read(picture.invert())
}

private fun read(picture: LuminanceSource) = try {
    QRCodeReader().decode(BinaryBitmap(HybridBinarizer(picture)), mapOf(DecodeHintType.TRY_HARDER to true)).text
} catch (_: ReaderException) { null }

/** Row by row, true where it is dark. */
internal fun drawCode(text: String): List<BooleanArray> {
    if (text.isEmpty()) return emptyList()
    val code = Encoder.encode(text, ErrorCorrectionLevel.M).matrix
    return List(code.height) { y -> BooleanArray(code.width) { x -> code[x, y] == 1.toByte() } }
}
