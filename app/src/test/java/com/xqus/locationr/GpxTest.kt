package com.xqus.locationr

import com.xqus.locationr.track.Gpx
import com.xqus.locationr.vault.Post
import com.xqus.locationr.vault.TrackPoint
import com.xqus.locationr.vault.Zone
import java.io.StringWriter
import java.time.Instant
import java.time.ZoneId
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Document
import org.w3c.dom.Element

class GpxTest {
  private val oslo = ZoneId.of("Europe/Oslo")

  private fun point(time: String, latitude: Double, isNew: Boolean = false, height: Float = Float.NaN) =
      TrackPoint(Instant.parse(time).toEpochMilli(), latitude, 5.32, 7.5f, height, isNew)

  private fun parse(points: List<TrackPoint>, posts: List<Post> = emptyList()): Document {
    val text = StringWriter().also { Gpx.write(points, posts, oslo, it) }.toString()
    return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(text.byteInputStream())
  }

  private fun Document.all(name: String) =
      getElementsByTagName(name).let { nodes -> List(nodes.length) { nodes.item(it) as Element } }

  @Test
  fun `a track for each day of the user and a segment for each recording`() {
    val points =
        listOf(
            point("2026-12-25T10:00:00.750Z", 60.1, isNew = true, height = 12.5f),
            point("2026-12-25T10:01:00Z", 60.2),
            point("2026-12-25T12:00:00Z", 60.3, isNew = true),
            // After midnight in Norway.
            point("2026-12-25T23:30:00Z", 60.4),
        )
    val gpx = parse(points)
    assertEquals(listOf("2026-12-25", "2026-12-26"), gpx.all("name").map { it.textContent })
    assertEquals(listOf(2, 1, 1), gpx.all("trkseg").map { it.getElementsByTagName("trkpt").length })
    val first = gpx.all("trkpt").first()
    assertEquals("60.1", first.getAttribute("lat"))
    assertEquals("5.32", first.getAttribute("lon"))
    assertEquals("2026-12-25T10:00:00Z", first.getElementsByTagName("time").item(0).textContent)
    assertEquals(listOf("12.5"), gpx.all("ele").map { it.textContent })
  }

  @Test
  fun `scanned posts are waypoints`() {
    val posts = listOf(Post("ÆIN", 14, 0, 60.39, 5.32), Post("ABC", null, 0, Double.NaN, Double.NaN))
    val gpx = parse(emptyList(), posts)
    assertEquals(listOf("14 - ÆIN"), gpx.all("wpt").map { it.getElementsByTagName("name").item(0).textContent })
    assertTrue(gpx.all("trk").isEmpty())
  }

  @Test
  fun `private zones and what is older are left out`() {
    val points =
        listOf(
            point("2025-12-31T10:00:00Z", 60.1, isNew = true),
            point("2026-01-01T10:00:00Z", 60.1),
            point("2026-01-01T10:10:00Z", 60.2),
            point("2026-01-01T10:20:00Z", 60.3),
        )
    val posts = listOf(Post("ABC", 1, points[2].timeMillis, 60.2, 5.32), Post("DEF", 2, points[3].timeMillis, 60.3, 5.32))
    val zones = listOf(Zone("Home", 60.2, 5.32, 250, true), Zone("Cabin", 60.3, 5.32, 250, false))
    val from = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli()
    val (kept, keptPosts) = Gpx.select(points, posts, zones, from, hidePrivate = true)
    assertEquals(listOf(60.1, 60.3), kept.map { it.latitude })
    // No line through the zone.
    assertTrue(kept.last().startsNewTrack)
    assertEquals(listOf("DEF"), keptPosts.map { it.code })
    val (all, allPosts) = Gpx.select(points, posts, zones, from, hidePrivate = false)
    assertEquals(points.drop(1), all)
    assertEquals(posts, allPosts)
  }
}
