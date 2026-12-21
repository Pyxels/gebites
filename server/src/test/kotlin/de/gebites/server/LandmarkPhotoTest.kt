package de.gebites.server

import de.gebites.core.GebitesJson
import de.gebites.core.api.HistoryFrameDto
import de.gebites.core.api.LandmarkDto
import de.gebites.core.api.LandmarkPhotoChange
import de.gebites.core.api.LandmarkPhotoLimits
import de.gebites.core.api.LandmarkProposal
import de.gebites.core.api.RegisterRequest
import de.gebites.core.geo.LocalProjection
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.UUID
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.metadata.IIOMetadataNode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Landmark photos (rules 38 to 41): who may set them, which one shows, and what the server keeps. */
class LandmarkPhotoTest {
    @get:Rule
    val tmp = TemporaryFolder()

    /** 2026-12-06 12:00 UTC */
    private var now = 1_796_558_400_000L
    private val open = ArrayList<GameService>()
    private var diverged: Throwable? = null
    private val proj = LocalProjection(52.5, 13.4)

    private fun service(): GameService =
        GameService(Store.open(tmp.root.resolve("g.db").path), "code", { now }, { diverged = it }).also { open += it }

    @After
    fun close() {
        open.forEach { it.close() }
        assertNull(diverged)
    }

    private fun GameService.player(
        name: String,
        color: Int,
    ): PlayerRow = assertNotNull(authenticate(register(RegisterRequest(name, color, "code")).token))

    private fun assertApi(
        status: Int,
        code: String,
        block: () -> Unit,
    ) {
        val e = assertFailsWith<ApiException> { block() }
        assertEquals(status to code, e.status to e.code)
    }

    /** A [w] by [h] JPEG, with an EXIF-like comment when [comment] is given. */
    private fun jpeg(
        w: Int = 40,
        h: Int = 30,
        comment: String? = null,
    ): ByteArray {
        val image = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val writer = ImageIO.getImageWritersByFormatName("jpeg").next()
        val out = ByteArrayOutputStream()
        ImageIO.createImageOutputStream(out).use { stream ->
            writer.output = stream
            val param = writer.defaultWriteParam
            val meta =
                writer.getDefaultImageMetadata(
                    javax.imageio.ImageTypeSpecifier.createFromRenderedImage(image),
                    param,
                )
            if (comment != null) {
                val root = meta.getAsTree("javax_imageio_jpeg_image_1.0") as IIOMetadataNode
                val seq = root.getElementsByTagName("markerSequence").item(0) as IIOMetadataNode
                seq.appendChild(IIOMetadataNode("com").apply { setAttribute("comment", comment) })
                meta.setFromTree("javax_imageio_jpeg_image_1.0", root)
            }
            writer.write(null, IIOImage(image, null, meta), param)
        }
        writer.dispose()
        return out.toByteArray()
    }

    private fun b64(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)

    private fun change(
        jpeg: ByteArray? = jpeg(),
        reuse: String? = null,
        id: String = UUID.randomUUID().toString(),
    ) = LandmarkPhotoChange(id, jpeg?.let(::b64), reuse)

    /** Ann holds an approved landmark in the middle of her 200 m square; Bob and Cat voted for it. */
    private class Fixture(
        val s: GameService,
        val ann: PlayerRow,
        val bob: PlayerRow,
        val cat: PlayerRow,
        val landmark: String,
        val run: String,
    )

    private fun world(): Fixture {
        val s = service()
        val ann = s.player("Ann", 0)
        val bob = s.player("Bob", 1)
        val cat = s.player("Cat", 2)
        val run = upload(square())
        s.upload(ann, run)
        val l =
            s.proposeLandmark(
                ann,
                LandmarkProposal(UUID.randomUUID().toString(), "Mill", "windmill", proj.lon(100.0), proj.lat(100.0)),
            )
        now += 1_000
        s.voteLandmark(bob, l.id, true)
        s.voteLandmark(cat, l.id, true)
        now += 1_000
        return Fixture(s, ann, bob, cat, l.id, run.id)
    }

    private fun Fixture.holder() =
        s
            .mapView(ann)
            .second!!
            .holders
            .single { it.landmarkId == landmark }

    @Test
    fun aRunsDetailListsTheLandmarksItsLandHolds() {
        val w = world()
        assertEquals(
            listOf(w.landmark),
            w.s
                .runView(w.ann, w.run)
                .body!!
                .landmarks,
        )
        // Anyone sees them; a run of Ann's elsewhere holds none
        assertEquals(
            listOf(w.landmark),
            w.s
                .runView(w.bob, w.run)
                .body!!
                .landmarks,
        )
        now += 60 * 60_000
        val away = upload(square(dx = 1_000.0).map { it.copy(tMs = it.tMs + 60 * 60_000) })
        w.s.upload(w.ann, away)
        assertEquals(
            emptyList(),
            w.s
                .runView(w.ann, away.id)
                .body!!
                .landmarks,
        )
    }

    @Test
    fun onlyTheHolderSetsAPhotoAndItShows() {
        val w = world()
        assertApi(403, "not_holder") { w.s.setLandmarkPhoto(w.bob, w.landmark, change()) }
        assertApi(404, "no_landmark") { w.s.setLandmarkPhoto(w.ann, "nope", change()) }
        assertApi(400, "bad_json") { w.s.setLandmarkPhoto(w.ann, w.landmark, change(id = "x")) }
        val c = change()
        val l = w.s.setLandmarkPhoto(w.ann, w.landmark, c)
        assertEquals(listOf(c.id), l.photos.map { it.pictureId })
        assertEquals(c.id to w.ann.id, w.holder().photo to w.holder().photoBy)
        // A retry returns the landmark as it is; the id is taken for anyone else
        assertEquals(l, w.s.setLandmarkPhoto(w.ann, w.landmark, c))
        assertApi(409, "photo_conflict") { w.s.setLandmarkPhoto(w.bob, w.landmark, c) }
        // The picture comes back as a JPEG
        val bytes = w.s.landmarkPicture(c.id)
        assertNotNull(ImageIO.read(bytes.inputStream()))
        assertApi(404, "no_photo") { w.s.landmarkPicture("nope") }
    }

    @Test
    fun badPicturesAreRefused() {
        val w = world()
        assertApi(400, "bad_photo") {
            w.s.setLandmarkPhoto(w.ann, w.landmark, LandmarkPhotoChange(UUID.randomUUID().toString(), "%%%"))
        }
        assertApi(400, "bad_photo") { w.s.setLandmarkPhoto(w.ann, w.landmark, change(jpeg = byteArrayOf(1, 2, 3))) }
        assertApi(400, "bad_photo") {
            w.s.setLandmarkPhoto(
                w.ann,
                w.landmark,
                change(jpeg = jpeg(w = LandmarkPhotoLimits.MAX_SIDE_PX + 1, h = 10)),
            )
        }
        assertApi(400, "bad_photo") {
            w.s.setLandmarkPhoto(w.ann, w.landmark, change(jpeg = ByteArray(LandmarkPhotoLimits.MAX_BYTES + 1) { -1 }))
        }
        assertTrue(
            w.s
                .landmarks()
                .single()
                .photos
                .isEmpty(),
        )
    }

    @Test
    fun theServerStripsMetadata() {
        val w = world()
        val sent = jpeg(comment = "lat=52.5 lon=13.4")
        assertTrue("lat=52.5" in String(sent, Charsets.ISO_8859_1))
        val c = change(jpeg = sent)
        w.s.setLandmarkPhoto(w.ann, w.landmark, c)
        assertFalse("lat=52.5" in String(w.s.landmarkPicture(c.id), Charsets.ISO_8859_1))
    }

    @Test
    fun anEndedHoldingShowsNoPhotoAndTheNextStartsEmpty() {
        val w = world()
        val first = change()
        w.s.setLandmarkPhoto(w.ann, w.landmark, first)
        // Bob runs a square around it later (not with Ann) and takes the land with the landmark
        now += 60 * 60_000
        w.s.upload(w.bob, upload(square(dx = 50.0)))
        assertEquals(listOf(w.bob.id), w.holder().owners)
        assertNull(w.holder().photo)
        assertApi(403, "not_holder") { w.s.setLandmarkPhoto(w.ann, w.landmark, change()) }
        // Ann takes it back: a new holding, offered her last photo again
        now += 60 * 60_000
        w.s.upload(w.ann, upload(square()))
        assertNull(w.holder().photo)
        assertApi(404, "no_photo") { w.s.setLandmarkPhoto(w.ann, w.landmark, change(jpeg = null, reuse = "nope")) }
        assertApi(403, "not_holder") {
            w.s.setLandmarkPhoto(w.bob, w.landmark, change(jpeg = null, reuse = first.id))
        }
        w.s.setLandmarkPhoto(w.ann, w.landmark, change(jpeg = null, reuse = first.id))
        assertEquals(first.id, w.holder().photo)
    }

    @Test
    fun removingDeletesThePictureEverywhere() {
        val w = world()
        val first = change()
        w.s.setLandmarkPhoto(w.ann, w.landmark, first)
        now += 1_000
        val l = w.s.setLandmarkPhoto(w.ann, w.landmark, change(jpeg = null))
        assertNull(w.holder().photo)
        // The change that showed it is a removal now: its id stays taken
        assertEquals(listOf(null, null), l.photos.map { it.pictureId })
        assertApi(404, "no_photo") { w.s.landmarkPicture(first.id) }
        // A retry of the deleted picture's change (its answer lost) does not bring it back
        w.s.setLandmarkPhoto(w.ann, w.landmark, first)
        assertNull(w.holder().photo)
        // The database agrees after a restart
        w.s.close()
        val again = service()
        assertEquals(
            listOf(null, null),
            again
                .landmarks()
                .single()
                .photos
                .map { it.pictureId },
        )
    }

    @Test
    fun removingAPictureUsedAgainKeepsItsOldHoldingWithoutIt() {
        val w = world()
        val p1 = change()
        w.s.setLandmarkPhoto(w.ann, w.landmark, p1)
        now += 60_000
        val p2 = change()
        w.s.setLandmarkPhoto(w.ann, w.landmark, p2)
        val p2At = now
        // Bob takes the landmark, Ann takes it back and uses P2 again, then removes it
        now += 60 * 60_000
        w.s.upload(w.bob, upload(square(dx = 50.0).map { it.copy(tMs = it.tMs + 60 * 60_000) }))
        now += 60 * 60_000
        w.s.upload(w.ann, upload(square().map { it.copy(tMs = it.tMs + 2 * 60 * 60_000) }))
        assertEquals(listOf(w.ann.id), w.holder().owners)
        w.s.setLandmarkPhoto(w.ann, w.landmark, change(jpeg = null, reuse = p2.id))
        assertEquals(p2.id, w.holder().photo)
        now += 1_000
        w.s.setLandmarkPhoto(w.ann, w.landmark, change(jpeg = null))
        // History in the first holding after P2 replaced P1: no photo, never P1 again
        val frame =
            GebitesJson.decodeFromString(
                HistoryFrameDto.serializer(),
                assertNotNull(w.s.historyFrame(w.ann, 1, p2At + 30_000).body),
            )
        assertNull(frame.holders.single().photo)
    }

    @Test
    fun aRemovalThatWaitedKeepsAPhotoAddedMeanwhile() {
        val w = world()
        // Ann and Bob hold it together; Ann's P1 shows when she taps Remove on a phone offline
        w.s.upload(w.bob, upload(square()))
        val p1 = change()
        w.s.setLandmarkPhoto(w.ann, w.landmark, p1)
        now += 1_000
        val p2 = change()
        w.s.setLandmarkPhoto(w.bob, w.landmark, p2)
        now += 1_000
        val stale = LandmarkPhotoChange(UUID.randomUUID().toString(), removes = p1.id)
        w.s.setLandmarkPhoto(w.ann, w.landmark, stale)
        assertEquals(p2.id, w.holder().photo)
        assertNotNull(w.s.landmarkPicture(p2.id))
        // Naming the picture shown, it goes
        w.s.setLandmarkPhoto(w.ann, w.landmark, LandmarkPhotoChange(UUID.randomUUID().toString(), removes = p2.id))
        assertNull(w.holder().photo)
        assertApi(404, "no_photo") { w.s.landmarkPicture(p2.id) }
        assertApi(400, "bad_json") {
            w.s.setLandmarkPhoto(w.ann, w.landmark, change().copy(removes = p1.id))
        }
    }

    @Test
    fun replacingKeepsTheOldPhotoForHistory() {
        val w = world()
        val first = change()
        w.s.setLandmarkPhoto(w.ann, w.landmark, first)
        val firstAt = now
        now += 60_000
        val second = change()
        w.s.setLandmarkPhoto(w.ann, w.landmark, second)
        assertEquals(second.id, w.holder().photo)
        val frame = { at: Long ->
            GebitesJson.decodeFromString(
                HistoryFrameDto.serializer(),
                assertNotNull(w.s.historyFrame(w.ann, 1, at).body),
            )
        }
        assertEquals(first.id, frame(firstAt + 30_000).holders.single().photo)
        assertEquals(second.id, frame(now).holders.single().photo)
        assertNotNull(w.s.landmarkPicture(first.id))
    }

    @Test
    fun atMostTwentyNewPicturesADay() {
        val w = world()
        repeat(
            LandmarkPhotoLimits.PER_DAY,
        ) { w.s.setLandmarkPhoto(w.ann, w.landmark, change(jpeg = jpeg(w = 8, h = 8))) }
        assertApi(429, "too_many_photos") { w.s.setLandmarkPhoto(w.ann, w.landmark, change()) }
        // Removing always works, but the removed picture still counts
        w.s.setLandmarkPhoto(w.ann, w.landmark, change(jpeg = null))
        assertApi(429, "too_many_photos") { w.s.setLandmarkPhoto(w.ann, w.landmark, change()) }
        now += 24 * 60 * 60 * 1000L + 1
        w.s.setLandmarkPhoto(w.ann, w.landmark, change())
    }

    @Test
    fun aBurstOfUploadsStaysWithinTheLimit() {
        val w = world()
        repeat(
            LandmarkPhotoLimits.PER_DAY - 1,
        ) { w.s.setLandmarkPhoto(w.ann, w.landmark, change(jpeg = jpeg(w = 8, h = 8))) }
        val big = jpeg(w = 1600, h = 1200)
        val codes = java.util.Collections.synchronizedList(ArrayList<String>())
        val threads =
            List(8) {
                Thread {
                    try {
                        w.s.setLandmarkPhoto(w.ann, w.landmark, change(jpeg = big))
                        codes += "ok"
                    } catch (e: ApiException) {
                        codes += e.code
                    }
                }.apply { start() }
            }
        threads.forEach { it.join() }
        // One upload was left: never more stored, whichever came first
        assertEquals(1, codes.count { it == "ok" }, codes.toString())
        assertTrue(codes.all { it in setOf("ok", "too_many_photos", "busy") }, codes.toString())
        assertApi(429, "too_many_photos") { w.s.setLandmarkPhoto(w.ann, w.landmark, change()) }
    }

    @Test
    fun addingAndRemovingAgainStaysWithinTheLimit() {
        val w = world()
        // Each cycle counts once: still twenty new pictures a day
        repeat(LandmarkPhotoLimits.PER_DAY) {
            w.s.setLandmarkPhoto(w.ann, w.landmark, change())
            w.s.setLandmarkPhoto(w.ann, w.landmark, change(jpeg = null))
        }
        assertApi(429, "too_many_photos") { w.s.setLandmarkPhoto(w.ann, w.landmark, change()) }
    }

    @Test
    fun aCoOwnersRemovalsGiveNoUploadsBack() {
        val w = world()
        // Bob ran the square with Ann, at the same time: they hold the landmark together
        w.s.upload(w.bob, upload(square()))
        assertEquals(setOf(w.ann.id, w.bob.id), w.holder().owners.toSet())
        repeat(LandmarkPhotoLimits.PER_DAY) {
            w.s.setLandmarkPhoto(w.ann, w.landmark, change())
            w.s.setLandmarkPhoto(w.bob, w.landmark, change(jpeg = null))
        }
        assertApi(429, "too_many_photos") { w.s.setLandmarkPhoto(w.ann, w.landmark, change()) }
    }

    @Test
    fun aRemovedPlayerLosesTheirPhotos() {
        val w = world()
        val c = change()
        w.s.setLandmarkPhoto(w.ann, w.landmark, c)
        w.s.close()
        val store = Store.open(tmp.root.resolve("g.db").path)
        val out = ByteArrayOutputStream()
        store.use { Admin(it, java.io.PrintStream(out), { now }).run(listOf("remove", "Ann")) }
        assertTrue("1 landmark photos deleted" in out.toString(), out.toString())
        val again = service()
        val l: LandmarkDto = again.landmarks().single()
        assertEquals(listOf(null), l.photos.map { it.pictureId })
        assertApi(404, "no_photo") { again.landmarkPicture(c.id) }
    }

    @Test
    fun aRemovedPlayersChangesNoLongerCount() {
        val w = world()
        // Bob ran the square with Ann: they hold the landmark together. Bob adds P1 and P2, Ann removes P2 and
        // replaces the photo with P3
        w.s.upload(w.bob, upload(square()))
        val p1 = change()
        w.s.setLandmarkPhoto(w.bob, w.landmark, p1)
        now += 1_000
        w.s.setLandmarkPhoto(w.bob, w.landmark, change())
        now += 1_000
        w.s.setLandmarkPhoto(w.ann, w.landmark, change(jpeg = null))
        now += 1_000
        w.s.setLandmarkPhoto(w.ann, w.landmark, change())
        w.s.close()
        Store.open(tmp.root.resolve("g.db").path).use {
            Admin(it, java.io.PrintStream(ByteArrayOutputStream()), { now }).run(listOf("remove", "Ann"))
        }
        // Bob holds it alone, as replayed: Ann's P3 no longer counts, and P2's change, removed by Ann, stays a
        // removal, so neither P2 nor the P1 it replaced shows
        val again = service()
        val holder =
            again
                .mapView(w.bob)
                .second!!
                .holders
                .single()
        assertEquals(listOf(w.bob.id), holder.owners)
        assertNull(holder.photo)
        assertNotNull(again.landmarkPicture(p1.id))
    }

    @Test
    fun theAdminDeletesAPhoto() {
        val w = world()
        val x = change()
        w.s.setLandmarkPhoto(w.ann, w.landmark, x)
        now += 1_000
        val c = change()
        w.s.setLandmarkPhoto(w.ann, w.landmark, c)
        w.s.close()
        val out = ByteArrayOutputStream()
        Store.open(tmp.root.resolve("g.db").path).use { store ->
            val admin = Admin(store, java.io.PrintStream(out), { now })
            assertEquals(0, admin.run(listOf("landmark-photos")))
            assertTrue(c.id in out.toString() && "Mill" in out.toString(), out.toString())
            assertEquals(0, admin.run(listOf("delete-landmark-photo", c.id)))
            assertEquals(1, admin.run(listOf("delete-landmark-photo", c.id)))
        }
        // As after the holder's Remove: no photo shows, not the one it replaced; that one stays for History
        val again = service()
        assertNull(
            again
                .mapView(w.ann)
                .second!!
                .holders
                .single()
                .photo,
        )
        assertEquals(
            listOf(x.id, null),
            again
                .landmarks()
                .single()
                .photos
                .map { it.pictureId },
        )
    }
}
