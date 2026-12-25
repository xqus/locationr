package com.xqus.locationr.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LicensesTest {
  private val assets = File("src/main/assets/licenses")

  @Test
  fun `the app shows the same licenses as the source`() {
    assertEquals(File("../LICENSE").readText(), File(assets, LicenseText.Mit.file).readText())
    assertEquals(File("../recorder/LICENSE.md").readText(), File(assets, LicenseText.Epl.file).readText())
  }

  @Test
  fun `every license text is in the app`() {
    for (text in LicenseText.entries) assertTrue(text.file, paragraphs(File(assets, text.file).readText()).size > 3)
    assertEquals(LicenseText.entries.size, assets.list()!!.size)
  }

  @Test
  fun `paragraphs flow to the width of the phone`() {
    assertEquals(listOf("Title", "One two", "Three"), paragraphs("### Title\n\n```\n\nOne\n  two\n \nThree\n"))
  }
}
