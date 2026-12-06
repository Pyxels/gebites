package de.gebites.core.gpx

import de.gebites.core.TrackPoint
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.SAXException
import org.xml.sax.ext.DefaultHandler2
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.io.StringReader
import java.time.DateTimeException
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import javax.xml.XMLConstants
import javax.xml.parsers.ParserConfigurationException
import javax.xml.parsers.SAXParserFactory

/** The tracks of a GPX file: one list per `trkseg` (in document order), and how many points had no time. */
data class GpxTrack(
    val name: String?,
    val segments: List<List<TrackPoint>>,
    val untimed: Int,
)

/** Why a GPX file gives no track. */
class GpxException(
    val reason: Reason,
    cause: Throwable? = null,
) : Exception(reason.name, cause) {
    enum class Reason {
        /** No track point at all (routes and waypoints do not count). */
        NoTrack,

        /** Fewer than 2 points with a time: freshness cannot be checked. */
        NoTimes,

        /** Not XML, or broken XML. */
        Malformed,
    }
}

/**
 * GPX 1.0 and 1.1 track reading with SAX (streams; Xerces on the JVM, expat on Android). Elements are matched by
 * local name, so any namespace or prefix works.
 *
 * GPX never needs a DTD, so any DOCTYPE makes the file [GpxException.Reason.Malformed]: no external entity (XXE) and
 * no internal entity expansion (billion laughs; old expat on Android has no amplification limit). It is refused
 * twice: by a scan of the prolog before parsing, and by the parser's `startDTD` callback. External entities are
 * also resolved to nothing.
 */
object Gpx {
    /** Reads the track points of [input]; throws [GpxException], or [IOException] when reading fails. */
    fun parse(input: InputStream): GpxTrack = parse(input, prescan = true)

    /** [parse], with the prolog scan switchable for tests of the parser's own DOCTYPE refusal. */
    internal fun parse(
        input: InputStream,
        prescan: Boolean,
    ): GpxTrack {
        val stream = BufferedInputStream(input, PRESCAN_BYTES)
        if (prescan) {
            stream.mark(PRESCAN_BYTES)
            val head = ByteArray(PRESCAN_BYTES)
            var n = 0
            while (n < head.size) {
                val r = stream.read(head, n, head.size - n)
                if (r < 0) break
                n += r
            }
            stream.reset()
            if (prologRefused(head, n, complete = n < head.size)) {
                throw GpxException(GpxException.Reason.Malformed)
            }
        }
        val handler = Handler()
        try {
            val reader = factory().newSAXParser().xmlReader
            reader.contentHandler = handler
            reader.entityResolver = handler
            reader.errorHandler = handler
            // For startDTD; should a parser not support it, the prolog scan still refuses a DOCTYPE
            runCatching { reader.setProperty(LEXICAL_HANDLER, handler) }
            reader.parse(InputSource(stream))
        } catch (e: SAXException) {
            throw GpxException(GpxException.Reason.Malformed, e)
        } catch (e: ParserConfigurationException) {
            throw GpxException(GpxException.Reason.Malformed, e)
        } catch (e: RuntimeException) {
            // A safety net: nothing in a file may crash the caller
            throw GpxException(GpxException.Reason.Malformed, e)
        }
        return handler.result()
    }

    private const val LEXICAL_HANDLER = "http://xml.org/sax/properties/lexical-handler"

    /** How much of the file's start the prolog scan reads. */
    private const val PRESCAN_BYTES = 64 * 1024

    /** Text kept per element (times and names are short). */
    private const val MAX_TEXT_CHARS = 256

    /**
     * Whether the prolog in the first [length] bytes of [head] holds a DOCTYPE (or any other `<!` declaration), or
     * does not end within them although the file goes on ([complete] false): fail closed. Comments, processing
     * instructions, whitespace and a BOM are skipped; the first other `<` ends the prolog.
     */
    internal fun prologRefused(
        head: ByteArray,
        length: Int,
        complete: Boolean,
    ): Boolean {
        val charset =
            when {
                length >= 2 && head[0] == 0xFE.toByte() && head[1] == 0xFF.toByte() -> Charsets.UTF_16
                length >= 2 && head[0] == 0xFF.toByte() && head[1] == 0xFE.toByte() -> Charsets.UTF_16
                length >= 2 && head[0] == 0.toByte() -> Charsets.UTF_16BE
                length >= 2 && head[1] == 0.toByte() -> Charsets.UTF_16LE
                else -> Charsets.ISO_8859_1
            }
        val text = String(head, 0, length, charset)
        var i = 0
        // BOM: U+FEFF when decoded as UTF-16, its three bytes when read as Latin-1
        if (text.startsWith("\uFEFF")) {
            i = 1
        } else if (text.startsWith("\u00EF\u00BB\u00BF")) {
            i = 3
        }
        while (true) {
            while (i < text.length && text[i].isWhitespace()) i++
            if (i >= text.length) return !complete
            val end =
                when {
                    text.startsWith("<?", i) -> text.indexOf("?>", i + 2).let { if (it < 0) -1 else it + 2 }
                    text.startsWith("<!--", i) -> text.indexOf("-->", i + 4).let { if (it < 0) -1 else it + 3 }
                    text.startsWith("<!", i) -> return true
                    else -> return false
                }
            if (end < 0) return !complete
            i = end
        }
    }

    private fun factory(): SAXParserFactory =
        SAXParserFactory.newInstance().apply {
            isNamespaceAware = true
            isValidating = false
            // Each may be unsupported (Android's expat throws): the entity resolver below is the guarantee
            runCatching { setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
        }

    private class Handler : DefaultHandler2() {
        private val segments = ArrayList<ArrayList<RawPoint>>()
        private var segment: ArrayList<RawPoint>? = null

        /** The segment for points of a `trk` outside any `trkseg`. */
        private var looseSegment: ArrayList<RawPoint>? = null
        private var inTrk = false
        private var pointLat = Double.NaN
        private var pointLon = Double.NaN
        private var pointTime: Long? = null
        private var inPoint = false

        /** Element depth, and the depth of the open `trkpt` / `trk`. */
        private var depth = 0
        private var pointDepth = -1
        private var trkDepth = -1
        private var text: StringBuilder? = null
        private var textTarget = Target.None
        private var trackName: String? = null
        private var metadataName: String? = null
        private var inMetadata = false

        private enum class Target { None, Time, TrackName, MetadataName }

        // A GPX file has no DTD: refuse it before any entity is declared
        override fun startDTD(
            name: String?,
            publicId: String?,
            systemId: String?,
        ): Unit = throw SAXException("GPX files have no DOCTYPE")

        // Never load anything from outside the file
        override fun resolveEntity(
            publicId: String?,
            systemId: String?,
        ): InputSource = InputSource(StringReader(""))

        override fun resolveEntity(
            name: String?,
            publicId: String?,
            baseURI: String?,
            systemId: String?,
        ): InputSource = InputSource(StringReader(""))

        override fun getExternalSubset(
            name: String?,
            baseURI: String?,
        ): InputSource? = null

        override fun startElement(
            uri: String?,
            localName: String?,
            qName: String?,
            attributes: Attributes,
        ) {
            depth++
            when (nameOf(localName, qName)) {
                "metadata" -> {
                    inMetadata = true
                }

                "trk" -> {
                    inTrk = true
                    trkDepth = depth
                    looseSegment = null
                }

                "trkseg" -> {
                    if (inTrk) segment = ArrayList<RawPoint>().also(segments::add)
                }

                "trkpt" -> {
                    if (inTrk) {
                        inPoint = true
                        pointDepth = depth
                        pointLat = attribute(attributes, "lat")
                        pointLon = attribute(attributes, "lon")
                        pointTime = null
                    }
                }

                "time" -> {
                    if (inPoint && depth == pointDepth + 1) startText(Target.Time)
                }

                "name" -> {
                    when {
                        inTrk && depth == trkDepth + 1 && trackName == null -> startText(Target.TrackName)
                        inMetadata && metadataName == null -> startText(Target.MetadataName)
                    }
                }
            }
        }

        override fun endElement(
            uri: String?,
            localName: String?,
            qName: String?,
        ) {
            when (nameOf(localName, qName)) {
                "metadata" -> {
                    inMetadata = false
                }

                "trk" -> {
                    inTrk = false
                    segment = null
                    looseSegment = null
                }

                "trkseg" -> {
                    segment = null
                }

                "trkpt" -> {
                    if (inPoint) {
                        inPoint = false
                        addPoint()
                    }
                }

                "time", "name" -> {
                    endText()
                }
            }
            depth--
        }

        override fun characters(
            ch: CharArray,
            start: Int,
            length: Int,
        ) {
            val sb = text ?: return
            val n = minOf(length, MAX_TEXT_CHARS - sb.length)
            if (n > 0) sb.appendRange(ch, start, start + n)
        }

        private fun startText(target: Target) {
            textTarget = target
            text = StringBuilder()
        }

        private fun endText() {
            val value = text?.toString()?.trim() ?: return
            when (textTarget) {
                Target.Time -> pointTime = parseTime(value)
                Target.TrackName -> trackName = value.ifEmpty { null }
                Target.MetadataName -> metadataName = value.ifEmpty { null }
                Target.None -> Unit
            }
            text = null
            textTarget = Target.None
        }

        private fun addPoint() {
            val lat = pointLat
            val lon = pointLon
            if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return
            val target =
                segment ?: looseSegment ?: ArrayList<RawPoint>().also {
                    looseSegment = it
                    segments += it
                }
            target += RawPoint(lat, lon, pointTime)
        }

        fun result(): GpxTrack {
            val raw = segments.filter { it.isNotEmpty() }
            val all = raw.flatten()
            if (all.isEmpty()) throw GpxException(GpxException.Reason.NoTrack)
            val timed = all.count { it.tMs != null }
            if (timed < 2) throw GpxException(GpxException.Reason.NoTimes)
            val times = interpolate(all)
            var index = 0
            val out =
                raw.map { seg ->
                    seg.map { p -> TrackPoint(p.lat, p.lon, times[index++]) }
                }
            return GpxTrack(trackName ?: metadataName, out, all.size - timed)
        }
    }

    private class RawPoint(
        val lat: Double,
        val lon: Double,
        val tMs: Long?,
    )

    /** Times of [points] with gaps filled by index between timed neighbours; the ends take the nearest time. */
    private fun interpolate(points: List<RawPoint>): LongArray {
        val out = LongArray(points.size)
        var previous = -1
        for (i in points.indices) {
            val t = points[i].tMs ?: continue
            out[i] = t
            if (previous == -1) {
                for (k in 0 until i) out[k] = t
            } else if (i - previous > 1) {
                val t0 = out[previous]
                val steps = i - previous
                // In doubles: t - t0 may not fit a Long for absurd times
                for (k in previous + 1 until i) {
                    out[k] = (t0.toDouble() + (t.toDouble() - t0.toDouble()) * (k - previous) / steps).toLong()
                }
            }
            previous = i
        }
        for (k in previous + 1 until points.size) out[k] = out[previous]
        return out
    }

    private fun nameOf(
        localName: String?,
        qName: String?,
    ): String = localName.orEmpty().ifEmpty { qName.orEmpty().substringAfter(':') }

    private fun attribute(
        attributes: Attributes,
        name: String,
    ): Double {
        for (i in 0 until attributes.length) {
            if (nameOf(attributes.getLocalName(i), attributes.getQName(i)) == name) {
                return attributes.getValue(i).trim().toDoubleOrNull() ?: Double.NaN
            }
        }
        return Double.NaN
    }

    /**
     * Epoch ms of an ISO time with zone or offset; without one it is read as UTC. Null when unreadable or outside
     * the epoch-millisecond range (years beyond about ±292 million overflow).
     */
    internal fun parseTime(text: String): Long? =
        timeOrNull { OffsetDateTime.parse(text).toInstant().toEpochMilli() }
            ?: timeOrNull { LocalDateTime.parse(text).toInstant(ZoneOffset.UTC).toEpochMilli() }

    private inline fun timeOrNull(parse: () -> Long): Long? =
        try {
            parse()
        } catch (_: DateTimeException) {
            null
        } catch (_: ArithmeticException) {
            null
        }
}
