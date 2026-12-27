package com.xqus.locationr.track

import com.xqus.locationr.vault.Post
import com.xqus.locationr.vault.TrackPoint
import com.xqus.locationr.vault.Zone
import java.io.Writer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** The history as GPX 1.1, which most map and training apps can read. It is not encrypted. */
object Gpx {
  /** What was recorded since [from], and with [hidePrivate] only what lies outside the private zones. */
  fun select(
      points: List<TrackPoint>,
      posts: List<Post>,
      zones: List<Zone>,
      from: Long,
      hidePrivate: Boolean,
  ): Pair<List<TrackPoint>, List<Post>> {
    val hidden = if (hidePrivate) zones.filter { it.isPrivate } else emptyList()
    return points.withoutPrivate(hidden).filter { it.timeMillis >= from } to
        posts.filter { post ->
          post.timeMillis >= from && post.hasPosition && hidden.none { it.contains(post.latitude, post.longitude) }
        }
  }

  /**
   * One track for each day, with a new segment wherever the recording was interrupted. Does not
   * close [output].
   *
   * @param points in the order of time
   */
  fun write(points: List<TrackPoint>, posts: List<Post>, zone: ZoneId, output: Writer) {
    output.write("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
    output.write("<gpx version=\"1.1\" creator=\"Locationr\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
    for (post in posts) {
      if (!post.hasPosition) continue
      // The label is only letters and digits.
      output.write("<wpt lat=\"${post.latitude}\" lon=\"${post.longitude}\">")
      output.write("<time>${time(post.timeMillis)}</time><name>${post.label}</name></wpt>\n")
    }
    var day: LocalDate? = null
    for (point in points) {
      val pointDay = Instant.ofEpochMilli(point.timeMillis).atZone(zone).toLocalDate()
      if (pointDay != day) {
        if (day != null) output.write("</trkseg></trk>\n")
        output.write("<trk><name>$pointDay</name><trkseg>\n")
        day = pointDay
      } else if (point.startsNewTrack) {
        output.write("</trkseg><trkseg>\n")
      }
      output.write("<trkpt lat=\"${point.latitude}\" lon=\"${point.longitude}\">")
      if (!point.altitudeMeters.isNaN()) output.write("<ele>${point.altitudeMeters}</ele>")
      output.write("<time>${time(point.timeMillis)}</time></trkpt>\n")
    }
    if (day != null) output.write("</trkseg></trk>\n")
    output.write("</gpx>\n")
    output.flush()
  }

  /** Some apps don't read fractions of a second. */
  private fun time(millis: Long) = Instant.ofEpochMilli(millis).truncatedTo(ChronoUnit.SECONDS)
}
