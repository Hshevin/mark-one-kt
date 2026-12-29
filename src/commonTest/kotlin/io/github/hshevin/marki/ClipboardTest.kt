package io.github.hshevin.marki

import io.github.hshevin.marki.ClipboardResult.Failure
import io.github.hshevin.marki.ClipboardResult.Success
import kotlin.test.*

internal fun <T> ClipboardResult<T>.success(): T = when (this) {
    is Success -> value
    is Failure -> fail("Clipboard returned $this")
}

internal fun clipboardPixels() = RasterImage.fromRgba(3, 2, byteArrayOf(
    -1, 0, 0, -1, 0, -1, 0, -128, 0, 0, -1, 0,
    65, 82, 93, -1, 0, 0, -1, -1, -1, -1, -1, -1,
))

/** Caller supplies a private board. No implicit use of the current desktop's clipboard. */
internal fun exerciseClipboard(files: List<String>, create: (ClipboardLimits) -> Clipboard) {
    val board = create(ClipboardLimits())
    val text = "mark • 山川\nДані 雲 🟩"
    val html = """<em title="œ">苹果🍎</em><img src="https://example.invalid/never">"""
    val content = clipboardPixels().use { image ->
        val data = ClipboardContent(text, html, files, image)
        board.write(data).success()
        assertFalse(image.isClosed)
        data
    }
    assertTrue(content.image!!.isClosed)
    assertEquals(ClipboardFormat.entries.toSet(), board.formats().success())
    assertEquals(text, board.readText().success())
    assertEquals(html, board.readHtml().success())
    assertEquals(files, board.readFiles().success())
    assertEquals(Failure.CHANGED, board.readImage { false })
    val image = board.readImage().success()
    image.use {
        assertEquals(3, it.width)
        assertEquals(2, it.height)
        assertEquals(Rgba(255, 0, 0), it.pixel(0, 0))
        assertEquals(Rgba(0, 255, 0, 128), it.pixel(1, 0))
        assertEquals(Rgba(0, 0, 0, 0), it.pixel(2, 0))
        assertEquals(Rgba(65, 82, 93), it.pixel(0, 1))
        assertEquals(Rgba(255, 255, 255), it.pixel(2, 1))
        board.readImage().success().use { other ->
            assertNotSame(it, other)
            assertContentEquals(it.copyRgba(), other.copyRgba())
        }
        assertEquals(Failure.TOO_LARGE, create(ClipboardLimits(maxPixels = 5)).readImage())
        assertEquals(Failure.TOO_LARGE, create(ClipboardLimits(maxSide = 2)).readImage())
        assertEquals(Failure.TOO_LARGE, create(ClipboardLimits(maxEncodedBytes = 8)).readImage())
        assertEquals(Failure.TOO_LARGE, create(ClipboardLimits(maxTextBytes = 5)).readText())
        assertEquals(Failure.TOO_LARGE, create(ClipboardLimits(maxTextBytes = 8)).readHtml())
        assertEquals(Failure.TOO_LARGE, create(ClipboardLimits(maxFiles = 1)).readFiles())
        assertEquals(Failure.FAILED, board.write(content))
        assertEquals(Failure.EMPTY, board.write(ClipboardContent()))
        assertEquals(Failure.FAILED, board.write(ClipboardContent(text = "part\u0000two")))
        assertEquals(Failure.FAILED, board.write(ClipboardContent(files = listOf("https://host/file"))))
        assertEquals(Failure.TOO_LARGE, create(ClipboardLimits(maxPixels = 3)).write(ClipboardContent(image = it)))
        assertEquals(Failure.TOO_LARGE, create(ClipboardLimits(maxEncodedBytes = 8)).write(ClipboardContent(image = it)))
        assertEquals(text, board.readText().success())
        assertEquals(files, board.readFiles().success())
        val explicit = create(ClipboardLimits(maxPixels = RasterImage.LARGE_IMAGE_PIXELS))
        explicit.readImage().success().use { other -> assertContentEquals(it.copyRgba(), other.copyRgba()) }
        board.write(ClipboardContent(text = "changed")).success()
        assertEquals("changed", board.readText().success())
        assertEquals(Failure.EMPTY, board.readImage())
        assertEquals(Failure.EMPTY, board.readHtml())
        assertEquals(Failure.EMPTY, board.readFiles())
        assertEquals(Rgba(0, 0, 255), it.pixel(1, 1))
    }
    board.write(ClipboardContent(text = "")).success()
    assertEquals("", board.readText().success())
}

class ClipboardTest {
    @Test fun localPathsAreDecodedOnceAndNeverResolved() {
        for (path in listOf("/", "/tmp/字 #1/↗ 🕊️.jpg", "/tmp/literal%20&?\n", "/tmp/+.png"))
            assertEquals(path, localFile(assertNotNull(fileUri(path))))
        assertEquals("/path%", localFile("FILE://LOCALHOST/path%25"))
        assertEquals("/tmp/a", localFile("file:/tmp/a"))
        for (url in listOf("http://site", "file://server/document", "file:////server/share",
            "file:/%2fhost", "file:///x%00", "file:relative", "file:///100%", "file:///a%xx", "file:///x%ff",
            "file:///x?token", "file:///x#hash", "file://localhost.evil/a", "data:image/svg+xml"))
            assertNull(localFile(url), url)
        assertEquals(listOf("/x#1"), clipboardFiles(sequenceOf("#note", "", "file://remote/x", "https://host",
            "file:///x%231"), ClipboardLimits()).success().files)
        assertFalse("\\\\server\\share".isLocalPath(windows = true))
        assertFalse("x:relative".isLocalPath(windows = true))
        assertTrue("D:\\dir\\name".isLocalPath(windows = true))
    }

    @Test fun independentLimitsUseTheExistingRasterBudget() {
        val defaults = ClipboardLimits()
        assertEquals(32_000_000, defaults.maxPixels)
        assertEquals(32_767, defaults.maxSide)
        assertEquals(128 * 1024 * 1024, defaults.maxEncodedBytes)
        assertFalse(defaults.fits(16384, 8192))
        val large = defaults.copy(maxPixels = RasterImage.LARGE_IMAGE_PIXELS)
        assertTrue(large.fits(16384, 8192))
        assertFalse(large.fits(16384, 8193))
        assertFalse(large.fits(32768, 1))
        assertFailsWith<IllegalArgumentException> { defaults.copy(maxPixels = RasterImage.LARGE_IMAGE_PIXELS + 1) }
        assertFailsWith<IllegalArgumentException> { defaults.copy(maxSide = 32768) }
        assertFailsWith<IllegalArgumentException> { defaults.copy(maxEncodedBytes = 0) }
        assertFailsWith<IllegalArgumentException> { defaults.copy(maxFiles = 0) }
        assertFailsWith<IllegalArgumentException> { defaults.copy(maxTextBytes = -1) }
        assertEquals(Failure.FAILED, decodeClipboardImage("<svg/>".encodeToByteArray(), large))
        assertEquals(Failure.FAILED, decodeClipboardImage(byteArrayOf(-1, -40, -1), large))
    }

    @Test fun staleOrReentrantReadsCannotDeliverOrLeakImages() {
        var requests = 0
        var live = true
        lateinit var session: Clipboard
        lateinit var image: RasterImage
        val backend = object : ClipboardBackend {
            override fun formats() = Success(setOf(ClipboardFormat.IMAGE))
            override fun read(format: ClipboardFormat, limits: ClipboardLimits, active: () -> Boolean): ClipboardResult<ClipboardContent> {
                requests++
                assertEquals(ClipboardFormat.IMAGE, format)
                assertEquals(Failure.UNAVAILABLE, session.readImage())
                live = false
                image = clipboardPixels()
                return Success(ClipboardContent(image = image))
            }
            override fun write(content: ClipboardContent, limits: ClipboardLimits) = fail("unexpected write")
        }
        session = Clipboard(backend, ClipboardLimits())
        assertEquals(0, requests)
        assertEquals(setOf(ClipboardFormat.IMAGE), session.formats().success())
        assertEquals(Failure.CHANGED, session.readImage { false })
        assertEquals(0, requests)
        assertEquals(Failure.CHANGED, session.readImage { live })
        assertEquals(1, requests)
        assertTrue(image.isClosed)
        assertFailsWith<IllegalStateException> { session.readImage { if (requests > 1) error("withdrawn") else true } }
        assertTrue(image.isClosed)
        assertEquals(2, requests)
        assertTrue(session.formats() is Success)
    }
}
