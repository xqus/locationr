package com.xqus.locationr.scan

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.xqus.locationr.live.Invite
import com.xqus.locationr.live.Protocol
import org.junit.Assert.assertEquals
import org.junit.Test

class InviteCodeTest {
  @Test
  fun `the camera can read a friend's code`() {
    val text = Invite(Protocol.newIdentity().publicKey, ByteArray(16) { 9 }, "https://relay.example.com", "Åse Bø").toString()
    val hints = mapOf(EncodeHintType.MARGIN to 3, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M)
    val code = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
    // A code that fills between half and most of the picture, off the center.
    for (cell in listOf(8.0, 11.3, 14.0)) {
      val picture = ByteArray(1280 * 960) { 120 }
      val side = (code.width * cell).toInt()
      for (y in 0 until side) {
        for (x in 0 until side) {
          val isDark = code[(x / cell).toInt(), (y / cell).toInt()]
          picture[(y + 30) * 1280 + x + 190] = if (isDark) 40 else 215.toByte()
        }
      }
      assertEquals("$cell", text, QrReader().read(picture, 1280, 1280, 960))
    }
  }
}
