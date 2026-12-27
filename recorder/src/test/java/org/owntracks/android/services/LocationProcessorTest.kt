package org.owntracks.android.services

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Test

class LocationProcessorTest {
  /** Test positions lie on one meridian, and "latitude" is simply meters. */
  private val processor = LocationProcessor { a, b -> abs(a.latitude - b.latitude).toFloat() }

  private fun fix(seconds: Int, meters: Double, accuracy: Float = 8f, provider: String = "gps") =
      Fix(1_000_000 + seconds * 1000L, meters, 0.0, accuracy, provider)

  private fun process(
      fix: Fix,
      mode: MonitoringMode = MonitoringMode.Move,
      startsNewTrack: Boolean = false,
  ) = processor.process(fix, mode, startsNewTrack)

  private fun startAtZero() =
      assertEquals(Verdict.RecordAsNewTrack, process(fix(0, 0.0), startsNewTrack = true))

  @Test
  fun `inaccurate fix is dropped even when first`() =
      assertEquals(Verdict.Drop, process(fix(0, 0.0, 500f), startsNewTrack = true))

  @Test
  fun `walking is recorded in move mode`() {
    startAtZero()
    assertEquals(Verdict.Record, process(fix(10, 12.0)))
    assertEquals(Verdict.Record, process(fix(20, 24.0)))
  }

  @Test
  fun `jitter while still is dropped`() {
    startAtZero()
    assertEquals(Verdict.Drop, process(fix(60, 35.0, 40f), MonitoringMode.Everyday))
  }

  @Test
  fun `significant mode waits for 500 m, unless it is checking where the phone is`() {
    startAtZero()
    assertEquals(Verdict.Drop, process(fix(60, 450.0), MonitoringMode.Significant))
    assertEquals(Verdict.Record, process(fix(120, 510.0), MonitoringMode.Significant))
    assertEquals(
        Verdict.Record,
        processor.process(fix(420, 700.0), MonitoringMode.Significant, false, displacementMeters = 30f),
    )
  }

  @Test
  fun `network fix right after gps is dropped, long after it is recorded`() {
    startAtZero()
    assertEquals(Verdict.Drop, process(fix(30, 200.0, 20f, "network")))
    assertEquals(Verdict.Record, process(fix(600, 200.0, 20f, "network")))
  }

  @Test
  fun `airliner speed is recorded`() {
    startAtZero()
    assertEquals(Verdict.Record, process(fix(60, 15_000.0)))
  }

  @Test
  fun `older fix is dropped`() {
    startAtZero()
    assertEquals(Verdict.Drop, process(fix(-5, 100.0)))
  }

  @Test
  fun `one impossible jump is dropped and the track goes on`() {
    startAtZero()
    assertEquals(Verdict.Drop, process(fix(5, 8_000_000.0)))
    assertEquals(Verdict.Record, process(fix(10, 14.0)))
  }

  @Test
  fun `a wrong first fix does not block the ones after it`() {
    assertEquals(Verdict.RecordAsNewTrack, process(fix(0, 8_000_000.0), startsNewTrack = true))
    assertEquals(Verdict.Drop, process(fix(5, 0.0)))
    assertEquals(Verdict.RecordAsNewTrack, process(fix(10, 7.0)))
    assertEquals(Verdict.Record, process(fix(20, 18.0)))
  }
}
