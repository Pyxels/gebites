package de.gebites.core.gpx

import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GpxTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun parse(xml: String) = Gpx.parse(xml.byteInputStream())

    private fun parse(bytes: ByteArray) = Gpx.parse(bytes.inputStream())

    private fun reason(xml: String) = assertFailsWith<GpxException> { parse(xml) }.reason

    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    private val twoPoints =
        """
        <trk><name>Morning run</name><trkseg>
          <trkpt lat="50.1" lon="8.6"><ele>100</ele><time>2026-12-06T07:00:00Z</time></trkpt>
          <trkpt lat="50.2" lon="8.7"><time>2026-12-06T07:00:10Z</time></trkpt>
        </trkseg></trk>
        """.trimIndent()

    private fun assertTwoPoints(track: GpxTrack) {
        assertEquals(1, track.segments.size)
        val points = track.segments.single()
        assertEquals(listOf(50.1, 50.2), points.map { it.lat })
        assertEquals(listOf(8.6, 8.7), points.map { it.lon })
        assertEquals(listOf(ms("2026-12-06T07:00:00Z"), ms("2026-12-06T07:00:10Z")), points.map { it.tMs })
        assertTrue(points.all { it.acc == null })
        assertEquals(0, track.untimed)
    }

    @Test
    fun gpx11DefaultNamespace() {
        val track =
            parse(
                """<?xml version="1.0" encoding="UTF-8"?>
                <gpx version="1.1" creator="x" xmlns="http://www.topografix.com/GPX/1/1">$twoPoints</gpx>""",
            )
        assertTwoPoints(track)
        assertEquals("Morning run", track.name)
    }

    @Test
    fun gpx10Namespace() {
        assertTwoPoints(parse("""<gpx version="1.0" xmlns="http://www.topografix.com/GPX/1/0">$twoPoints</gpx>"""))
    }

    @Test
    fun prefixedNamespace() {
        val prefixed =
            twoPoints
                .replace(Regex("<(/?)(trk|trkseg|trkpt|time|name|ele)\\b"), "<$1gpx:$2")
        assertTwoPoints(parse("""<gpx:gpx xmlns:gpx="http://www.topografix.com/GPX/1/1">$prefixed</gpx:gpx>"""))
    }

    @Test
    fun noNamespace() {
        assertTwoPoints(parse("<gpx>$twoPoints</gpx>"))
    }

    @Test
    fun utf8Bom() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "<gpx>$twoPoints</gpx>".toByteArray()
        assertTwoPoints(parse(bytes))
    }

    @Test
    fun segmentsPerTrackAndLoosePoints() {
        fun seg(lat: Double) =
            """<trkseg><trkpt lat="$lat" lon="8"><time>2026-12-06T07:00:00Z</time></trkpt>
               <trkpt lat="$lat" lon="8.001"><time>2026-12-06T07:00:01Z</time></trkpt></trkseg>"""
        val track =
            parse(
                """<gpx><trk>${seg(1.0)}${seg(2.0)}</trk><trk>${seg(3.0)}${seg(4.0)}</trk>
                   <trk><trkpt lat="5" lon="8"><time>2026-12-06T07:00:02Z</time></trkpt>
                   <trkpt lat="5" lon="8.1"/></trk>
                   <rte><rtept lat="9" lon="9"/></rte><wpt lat="9" lon="9"/></gpx>""",
            )
        assertEquals(listOf(1.0, 2.0, 3.0, 4.0, 5.0), track.segments.map { it.first().lat })
        assertEquals(listOf(2, 2, 2, 2, 2), track.segments.map { it.size })
        assertEquals(1, track.untimed)
    }

    @Test
    fun timeFormats() {
        fun t(time: String) =
            parse(
                """<gpx><trk><trkseg><trkpt lat="1" lon="1"><time>$time</time></trkpt>
                   <trkpt lat="1" lon="1"><time>2026-12-06T08:00:00Z</time></trkpt></trkseg></trk></gpx>""",
            ).segments[0][0].tMs
        assertEquals(ms("2026-12-06T07:00:00Z"), t("2026-12-06T07:00:00Z"))
        assertEquals(ms("2026-12-06T07:00:00.250Z"), t(" 2026-12-06T07:00:00.250Z "))
        assertEquals(ms("2026-12-06T05:00:00Z"), t("2026-12-06T07:00:00+02:00"))
        assertEquals(ms("2026-12-06T07:00:00Z"), t("2026-12-06T07:00:00"))
    }

    @Test
    fun missingTimesAreInterpolated() {
        val track =
            parse(
                """<gpx><trk><trkseg>
                <trkpt lat="1" lon="1"/>
                <trkpt lat="1" lon="1"><time>2026-12-06T07:00:00Z</time></trkpt>
                <trkpt lat="1" lon="1"/>
                <trkpt lat="1" lon="1"><time>not a time</time></trkpt>
                <trkpt lat="1" lon="1"/>
                <trkpt lat="1" lon="1"><time>2026-12-06T07:00:40Z</time></trkpt>
                <trkpt lat="1" lon="1"/>
                </trkseg></trk></gpx>""",
            )
        val t0 = ms("2026-12-06T07:00:00Z")
        assertEquals(
            listOf(0L, 0L, 10_000L, 20_000L, 30_000L, 40_000L, 40_000L).map { t0 + it },
            track.segments[0].map { it.tMs },
        )
        assertEquals(5, track.untimed)
    }

    @Test
    fun errors() {
        assertEquals(
            GpxException.Reason.NoTimes,
            reason("""<gpx><trk><trkseg><trkpt lat="1" lon="1"/><trkpt lat="1" lon="2"/></trkseg></trk></gpx>"""),
        )
        assertEquals(
            GpxException.Reason.NoTimes,
            reason(
                """<gpx><trk><trkseg><trkpt lat="1" lon="1"><time>2026-12-06T07:00:00Z</time></trkpt>
                   <trkpt lat="1" lon="2"/></trkseg></trk></gpx>""",
            ),
        )
        assertEquals(
            GpxException.Reason.NoTrack,
            reason("""<gpx><wpt lat="1" lon="1"><time>2026-12-06T07:00:00Z</time></wpt></gpx>"""),
        )
        assertEquals(GpxException.Reason.Malformed, reason(""))
        assertEquals(GpxException.Reason.Malformed, reason("this is not xml"))
        assertEquals(GpxException.Reason.Malformed, reason("<gpx><trk>"))
        assertEquals(
            GpxException.Reason.Malformed,
            assertFailsWith<GpxException> { parse(byteArrayOf(0x50, 0x4B, 3, 4, -1, -2)) }.reason,
        )
    }

    @Test
    fun badCoordinatesAreSkipped() {
        val track =
            parse(
                """<gpx><trk><trkseg>
                <trkpt lat="91" lon="1"><time>2026-12-06T07:00:00Z</time></trkpt>
                <trkpt lat="x" lon="1"><time>2026-12-06T07:00:00Z</time></trkpt>
                <trkpt lat="NaN" lon="1"><time>2026-12-06T07:00:00Z</time></trkpt>
                <trkpt lon="1"><time>2026-12-06T07:00:00Z</time></trkpt>
                <trkpt lat="1" lon="181"><time>2026-12-06T07:00:00Z</time></trkpt>
                <trkpt lat="1" lon="1"><time>2026-12-06T07:00:00Z</time></trkpt>
                <trkpt lat="1" lon="2"><time>2026-12-06T07:00:01Z</time></trkpt>
                </trkseg></trk></gpx>""",
            )
        assertEquals(listOf(1.0, 2.0), track.segments.single().map { it.lon })
    }

    private val body =
        """<gpx><trk><name>n</name><trkseg>
        <trkpt lat="1" lon="1"><time>2026-12-06T07:00:00Z</time></trkpt>
        <trkpt lat="1" lon="2"><time>2026-12-06T07:00:01Z</time></trkpt>
        </trkseg></trk></gpx>"""

    /** [xml] through both guards: the prolog scan, and the parser's startDTD alone. */
    private fun assertRefused(xml: String) {
        for (prescan in listOf(true, false)) {
            val e = assertFailsWith<GpxException>("prescan $prescan") { Gpx.parse(xml.byteInputStream(), prescan) }
            assertEquals(GpxException.Reason.Malformed, e.reason)
        }
    }

    @Test
    fun doctypeIsRefused() {
        assertRefused("""<?xml version="1.0"?><!DOCTYPE gpx>$body""")
        assertRefused(
            """<?xml version="1.0"?>
            <!-- a comment --><?pi x?>
            <!doctype gpx [<!ENTITY a "b">]>$body""",
        )
        // Without the DOCTYPE the same file reads
        assertEquals(2, parse(body).segments.single().size)
    }

    @Test
    fun externalEntityIsRefused() {
        val secret = tmp.newFile("secret.txt").apply { writeText("TOP-SECRET") }
        assertRefused(
            """<?xml version="1.0"?><!DOCTYPE gpx [<!ENTITY xxe SYSTEM "${secret.toURI()}">]>
            ${body.replace("<name>n</name>", "<name>&xxe;</name>")}""",
        )
        val dtd = tmp.newFile("evil.dtd").apply { writeText("<!ENTITY dtdent \"FROM-DTD\">") }
        assertRefused(
            """<?xml version="1.0"?><!DOCTYPE gpx SYSTEM "${dtd.toURI()}">
            ${body.replace("<name>n</name>", "<name>&dtdent;</name>")}""",
        )
    }

    @Test
    fun billionLaughsIsRefusedQuickly() {
        val entities =
            (1..9).joinToString("\n") { i ->
                "<!ENTITY lol$i \"" + "&lol${i - 1};".repeat(10) + "\">"
            }
        val xml =
            """<?xml version="1.0"?><!DOCTYPE gpx [<!ENTITY lol0 "lol">
            $entities]>${body.replace("<name>n</name>", "<name>&lol9;</name>")}"""
        val started = System.nanoTime()
        assertRefused(xml)
        assertTrue((System.nanoTime() - started) / 1_000_000 < 2_000)
    }

    @Test
    fun prologScan() {
        fun refused(
            text: String,
            complete: Boolean = true,
        ) = text.toByteArray().let { Gpx.prologRefused(it, it.size, complete) }
        assertFalse(refused("<gpx/>"))
        assertFalse(refused("\uFEFF<?xml version=\"1.0\"?>\n<!-- c --><gpx>"))
        assertTrue(refused("<?xml version=\"1.0\"?><!DOCTYPE gpx>"))
        assertTrue(refused("\uFEFF  <!-- <gpx> --> <!doctype gpx>"))
        // A prolog longer than the scanned head: refused unless the file ended there
        assertTrue(refused("<!-- unterminated", complete = false))
        assertFalse(refused("<!-- unterminated", complete = true))
        val utf16 = "\uFEFF<!DOCTYPE gpx><gpx/>".toByteArray(Charsets.UTF_16LE)
        assertTrue(Gpx.prologRefused(utf16, utf16.size, complete = true))
    }

    @Test
    fun absurdTimesAreUntimed() {
        assertNull(Gpx.parseTime("+300000000-01-01T00:00:00Z"))
        assertNull(Gpx.parseTime("+300000000-01-01T00:00:00"))
        val track =
            parse(
                """<gpx><trk><trkseg>
                <trkpt lat="1" lon="1"><time>-292275055-05-17T00:00:00Z</time></trkpt>
                <trkpt lat="1" lon="1"><time>+300000000-01-01T00:00:00Z</time></trkpt>
                <trkpt lat="1" lon="2"><time>+292278994-08-17T07:12:55Z</time></trkpt>
                </trkseg></trk></gpx>""",
            )
        assertEquals(3, track.segments.single().size)
        assertEquals(1, track.untimed)
    }

    @Test
    fun longTextIsCapped() {
        val track = parse(body.replace("<name>n</name>", "<name>${"x".repeat(100_000)}</name>"))
        assertEquals(256, track.name?.length)
    }

    @Test
    fun manyPointsParseQuickly() {
        val xml =
            buildString {
                append("<gpx xmlns=\"http://www.topografix.com/GPX/1/1\"><trk><trkseg>")
                for (i in 0 until 50_000) {
                    val s = i % 60
                    val m = (i / 60) % 60
                    val h = i / 3600
                    append("<trkpt lat=\"50.${i % 1000}\" lon=\"8.${i % 997}\"><ele>100.0</ele>")
                    append("<time>2026-12-06T%02d:%02d:%02dZ</time></trkpt>\n".format(h, m, s))
                }
                append("</trkseg></trk></gpx>")
            }.toByteArray()
        // Guards against quadratic parsing (minutes at this size), not against a slow machine:
        // a warm-up parse first, and a bound that a busy CI runner still meets.
        parse(xml)
        val started = System.nanoTime()
        val track = parse(xml)
        val ms = (System.nanoTime() - started) / 1_000_000
        assertEquals(50_000, track.segments.single().size)
        assertTrue(ms < 10_000, "took $ms ms")
    }

    @Test
    fun noName() {
        assertNull(parse("<gpx>${twoPoints.replace("<name>Morning run</name>", "")}</gpx>").name)
    }
}
