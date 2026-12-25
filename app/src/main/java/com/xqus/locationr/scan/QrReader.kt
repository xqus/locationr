package com.xqus.locationr.scan

import com.google.zxing.Binarizer
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/**
 * Reads QR codes on the phone, without a Google service.
 *
 * The code on a post has text close above it and little white around it, which makes it hard to
 * find. So each picture is tried in a few sizes and with two ways to tell dark from light.
 */
class QrReader {
  private val reader = QRCodeReader()
  private val hints = mapOf(DecodeHintType.TRY_HARDER to true)

  /**
   * Looks in the middle square of the picture, which is what the screen shows.
   *
   * @param luminance the brightness plane of a camera image, in rows of [rowStride] bytes
   */
  fun read(luminance: ByteArray, rowStride: Int, width: Int, height: Int): String? {
    val side = minOf(width, height)
    val left = (width - side) / 2
    val top = (height - side) / 2
    for (size in listOf(side, side * 3 / 4, side / 2, side / 3)) {
      val pixels = scaled(luminance, rowStride, left, top, side, size)
      val source = PlanarYUVLuminanceSource(pixels, size, size, 0, 0, size, size, false)
      read(source, ::GlobalHistogramBinarizer)?.let { return it }
      read(source, ::HybridBinarizer)?.let { return it }
      // Light on dark.
      read(source.invert(), ::HybridBinarizer)?.let { return it }
    }
    return null
  }

  private fun read(source: LuminanceSource, binarizer: (LuminanceSource) -> Binarizer): String? =
      try {
        reader.decode(BinaryBitmap(binarizer(source)), hints).text
      } catch (_: ReaderException) {
        null
      } finally {
        reader.reset()
      }

  /** The square of [side] pixels, made [size] pixels wide by averaging. */
  private fun scaled(from: ByteArray, rowStride: Int, left: Int, top: Int, side: Int, size: Int): ByteArray {
    val result = ByteArray(size * size)
    for (y in 0 until size) {
      val y0 = y * side / size
      val y1 = (y + 1) * side / size
      for (x in 0 until size) {
        val x0 = x * side / size
        val x1 = (x + 1) * side / size
        var sum = 0
        for (row in y0 until y1) {
          for (column in x0 until x1) sum += from[(top + row) * rowStride + left + column].toInt() and 0xFF
        }
        result[y * size + x] = (sum / ((y1 - y0) * (x1 - x0))).toByte()
      }
    }
    return result
  }
}
