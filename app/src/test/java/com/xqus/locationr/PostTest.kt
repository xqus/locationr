package com.xqus.locationr

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.xqus.locationr.scan.QrReader
import com.xqus.locationr.vault.Post
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PostTest {
  @Test
  fun postSurvivesStorage() {
    val post = Post("ÆIN", 14, 1_766_000_000_000, 60.39, 5.32)
    assertEquals(post, Post.decode(post.encode()))
    assertEquals("14 - ÆIN", post.label)
    val bare = Post.decode(Post("ABC", null, 1, Double.NaN, Double.NaN).encode())
    assertEquals("ABC", bare.label)
    assertEquals(false, bare.hasPosition)
  }

  @Test
  fun onlyThreeLettersAreAPost() {
    assertEquals("ÆIN", Post.codeIn(" æin "))
    assertNull(Post.codeIn("https://example.com"))
    assertNull(Post.codeIn("ABCD"))
    assertNull(Post.codeIn("12A"))
  }

  @Test
  fun readsNorwegianLettersInEitherEncoding() {
    for (encoding in listOf("UTF-8", "ISO-8859-1")) {
      for (light in listOf(255, 0)) {
        assertEquals("ØÅÆ", QrReader().read(image("ØÅÆ", encoding, light), STRIDE, SIZE, SIZE)?.let(Post::codeIn))
      }
    }
  }

  @Test
  fun emptyImageHasNoCode() {
    assertNull(QrReader().read(ByteArray(STRIDE * SIZE), STRIDE, SIZE, SIZE))
  }

  /** A camera image: rows are longer than the picture is wide. */
  private fun image(text: String, encoding: String, light: Int): ByteArray {
    val matrix =
        QRCodeWriter()
            .encode(text, BarcodeFormat.QR_CODE, SIZE, SIZE, mapOf(EncodeHintType.CHARACTER_SET to encoding))
    return ByteArray(STRIDE * SIZE) { i ->
      val isDark = i % STRIDE < SIZE && matrix[i % STRIDE, i / STRIDE]
      (if (isDark) 255 - light else light).toByte()
    }
  }

  private companion object {
    const val SIZE = 300
    const val STRIDE = 320
  }
}
