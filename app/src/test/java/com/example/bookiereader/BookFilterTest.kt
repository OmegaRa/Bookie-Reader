package com.example.bookiereader

import com.example.bookiereader.data.Book
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BookFilterTest {

    private fun sampleBook(
        id: Int = 1,
        title: String = "Sample Book",
        author: String? = "Jane Doe",
        format: String = "epub",
        isAudiobook: Boolean = false,
        audioFormat: String? = null,
        series: String? = null,
        seriesOrder: Double? = null,
        tags: List<String>? = null
    ) = Book(
        id = id,
        title = title,
        author = author,
        format = format,
        downloadUrl = "sample",
        series = series,
        seriesOrder = seriesOrder,
        tags = tags,
        isAudiobook = isAudiobook,
        audioFormat = audioFormat
    )

    @Test
    fun normalizedFileType_normalizesEbookFormats() {
        assertEquals("PDF", BookViewModel.normalizedFileType(sampleBook(format = "pdf")))
        assertEquals("EPUB", BookViewModel.normalizedFileType(sampleBook(format = " .epub ")))
        assertEquals("MOBI", BookViewModel.normalizedFileType(sampleBook(format = "MOBI")))
    }

    @Test
    fun normalizedFileType_prefersAudioFormatForAudiobooksWithFallback() {
        val m4bBook = sampleBook(format = "mp3", isAudiobook = true, audioFormat = "m4b")
        assertEquals("M4B", BookViewModel.normalizedFileType(m4bBook))

        val fallbackAudio = sampleBook(format = "mp3", isAudiobook = true, audioFormat = "  ")
        assertEquals("MP3", BookViewModel.normalizedFileType(fallbackAudio))

        val nullAudioFormat = sampleBook(format = "m4a", isAudiobook = true, audioFormat = null)
        assertEquals("M4A", BookViewModel.normalizedFileType(nullAudioFormat))
    }

    @Test
    fun matchesSearchQuery_matchesFileTypesAndKinds() {
        val pdfBook = sampleBook(title = "Network Guide", format = "pdf")
        val epubBook = sampleBook(title = "Dune", format = "epub")
        val audioBook = sampleBook(title = "Project Hail Mary", format = "mp3", isAudiobook = true, audioFormat = "m4b")

        assertTrue(BookViewModel.matchesSearchQuery(pdfBook, "pdf"))
        assertTrue(BookViewModel.matchesSearchQuery(pdfBook, "PDF"))
        assertFalse(BookViewModel.matchesSearchQuery(epubBook, "pdf"))

        assertTrue(BookViewModel.matchesSearchQuery(epubBook, "epub"))
        assertTrue(BookViewModel.matchesSearchQuery(audioBook, "m4b"))
        assertTrue(BookViewModel.matchesSearchQuery(audioBook, "audiobook"))
        assertTrue(BookViewModel.matchesSearchQuery(pdfBook, "ebook"))
        assertFalse(BookViewModel.matchesSearchQuery(audioBook, "ebook"))
    }

    @Test
    fun matchesSearchQuery_doesNotMatchSingleLetterAgainstFormat() {
        val book = sampleBook(
            title = "Cosmos",
            author = "Carl Sagan",
            format = "epub",
            isAudiobook = false,
            series = null,
            tags = listOf("Science")
        )
        assertFalse(BookViewModel.matchesSearchQuery(book, "p"))
        assertFalse(BookViewModel.matchesSearchQuery(book, "u"))
    }

    @Test
    fun readingStatusOf_categorizesProgressBoundaries() {
        assertEquals(ReadingStatus.UNREAD, BookViewModel.readingStatusOf(sampleBook().copy(progress = null)))
        assertEquals(ReadingStatus.UNREAD, BookViewModel.readingStatusOf(sampleBook().copy(progress = 0f)))
        assertEquals(ReadingStatus.IN_PROGRESS, BookViewModel.readingStatusOf(sampleBook().copy(progress = 0.01f)))
        assertEquals(ReadingStatus.IN_PROGRESS, BookViewModel.readingStatusOf(sampleBook().copy(progress = 0.5f)))
        assertEquals(ReadingStatus.IN_PROGRESS, BookViewModel.readingStatusOf(sampleBook().copy(progress = 0.989f)))
        assertEquals(ReadingStatus.COMPLETED, BookViewModel.readingStatusOf(sampleBook().copy(progress = 0.99f)))
        assertEquals(ReadingStatus.COMPLETED, BookViewModel.readingStatusOf(sampleBook().copy(progress = 1.0f)))
    }

    @Test
    fun formatSleepTimer_formatsCountdownAndChapterMode() {
        assertEquals("", BookViewModel.formatSleepTimer(0, endOfChapter = false))
        assertEquals("01:05", BookViewModel.formatSleepTimer(65, endOfChapter = false))
        assertEquals("1:01:01", BookViewModel.formatSleepTimer(3661, endOfChapter = false))
        assertEquals("Chapter", BookViewModel.formatSleepTimer(0, endOfChapter = true))
    }

    @Test
    fun findNonLinearCoverHref_findsNonLinearCoverAndRespectsExistingLinearCover() {
        val coverHref = BookViewModel.findNonLinearCoverHref(
            readingOrderHrefs = listOf("OEBPS/hp07_title_en-us.html", "OEBPS/hp07_ch001_en-us.html"),
            htmlResourceHrefs = listOf("OEBPS/cover.html"),
            landmarkCoverHrefs = emptySet()
        )
        assertEquals("OEBPS/cover.html", coverHref)

        // Idempotency: once promoted to front and removed from non-linear htmlResources, second call is a no-op
        val secondCallAfterPromotion = BookViewModel.findNonLinearCoverHref(
            readingOrderHrefs = listOf("OEBPS/cover.html", "OEBPS/hp07_title_en-us.html", "OEBPS/hp07_ch001_en-us.html"),
            htmlResourceHrefs = emptyList(),
            landmarkCoverHrefs = emptySet()
        )
        assertNull(secondCallAfterPromotion)

        val landmarkHref = BookViewModel.findNonLinearCoverHref(
            readingOrderHrefs = listOf("OEBPS/title.xhtml", "OEBPS/ch01.xhtml"),
            htmlResourceHrefs = listOf("OEBPS/frontpiece.xhtml"),
            landmarkCoverHrefs = setOf("OEBPS/frontpiece.xhtml#img")
        )
        assertEquals("OEBPS/frontpiece.xhtml", landmarkHref)

        val skippedWhenFirstMatchesLandmarkCover = BookViewModel.findNonLinearCoverHref(
            readingOrderHrefs = listOf("OEBPS/cvi_r1.htm", "OEBPS/ch01.htm"),
            htmlResourceHrefs = listOf("OEBPS/titlepage.xhtml"),
            landmarkCoverHrefs = setOf("OEBPS/cvi_r1.htm")
        )
        assertNull(skippedWhenFirstMatchesLandmarkCover)

        val skippedWhenLinearCoverExists = BookViewModel.findNonLinearCoverHref(
            readingOrderHrefs = listOf("OEBPS/cover.html", "OEBPS/ch01.html"),
            htmlResourceHrefs = listOf("OEBPS/alt_cover.html"),
            landmarkCoverHrefs = emptySet()
        )
        assertNull(skippedWhenLinearCoverExists)
    }

    @Test
    fun isStartOfBookLocator_detectsStaleStartOnly() {
        assertTrue(BookViewModel.isStartOfBookLocator(totalProgression = 0.0, progression = 0.0, position = 1))
        assertTrue(BookViewModel.isStartOfBookLocator(totalProgression = 0.0, progression = 0.0, position = null))
        assertFalse(BookViewModel.isStartOfBookLocator(totalProgression = 0.002, progression = 0.0, position = 2))
        assertFalse(BookViewModel.isStartOfBookLocator(totalProgression = 0.36, progression = 0.0, position = 150))
        assertFalse(BookViewModel.isStartOfBookLocator(totalProgression = 0.0, progression = 0.5, position = 1))
        assertFalse(BookViewModel.isStartOfBookLocator(totalProgression = null, progression = null, position = null))
    }

    @Test
    fun normalizeColumnCountMode_handlesValidAndInvalidInputs() {
        assertEquals("Single", BookViewModel.normalizeColumnCountMode("Single"))
        assertEquals("Single", BookViewModel.normalizeColumnCountMode("one"))
        assertEquals("Single", BookViewModel.normalizeColumnCountMode("1"))
        assertEquals("Two", BookViewModel.normalizeColumnCountMode("Two"))
        assertEquals("Two", BookViewModel.normalizeColumnCountMode("two-page"))
        assertEquals("Two", BookViewModel.normalizeColumnCountMode("2"))
        assertEquals("Auto", BookViewModel.normalizeColumnCountMode("auto"))
        assertEquals("Auto", BookViewModel.normalizeColumnCountMode(null))
        assertEquals("Auto", BookViewModel.normalizeColumnCountMode("invalid"))
    }

    @Test
    fun normalizeReaderBrightness_clampsAndPreservesSystemDefault() {
        assertEquals(-1f, BookViewModel.normalizeReaderBrightness(-1f), 0.0001f)
        assertEquals(-1f, BookViewModel.normalizeReaderBrightness(-0.5f), 0.0001f)
        assertEquals(0.05f, BookViewModel.normalizeReaderBrightness(0f), 0.0001f)
        assertEquals(0.05f, BookViewModel.normalizeReaderBrightness(0.05f), 0.0001f)
        assertEquals(0.7f, BookViewModel.normalizeReaderBrightness(0.7f), 0.0001f)
        assertEquals(1.0f, BookViewModel.normalizeReaderBrightness(2.0f), 0.0001f)
    }

    @Test
    fun groupBooksBySeries_groupsCaseInsensitivelyAndOrdersNumerically() {
        val books = listOf(
            sampleBook(id = 1, title = "Book Ten", series = "Harry Potter", seriesOrder = 10.0),
            sampleBook(id = 2, title = "Standalone Novel", series = null, seriesOrder = null),
            sampleBook(id = 3, title = "Book Two", series = "harry potter", seriesOrder = 2.0),
            sampleBook(id = 4, title = "Book One", series = "Harry Potter", seriesOrder = 1.0),
            sampleBook(id = 5, title = "Foundation", series = "Foundation Series", seriesOrder = 1.0),
            sampleBook(id = 6, title = "Blank Series", series = "   ", seriesOrder = null)
        )

        val (groups, standalone) = BookViewModel.groupBooksBySeries(books)

        assertEquals(listOf("Foundation Series", "Harry Potter"), groups.map { it.name })
        assertEquals(listOf("Book One", "Book Two", "Book Ten"), groups[1].books.map { it.title })
        assertEquals(listOf("Standalone Novel", "Blank Series"), standalone.map { it.title })
    }

    @Test
    fun findChapterForProgression_returnsMatchingChapterAcrossBoundaries() {
        assertNull(BookViewModel.findChapterForProgression(emptyList(), 0.5))

        val markers = listOf(
            ChapterMarker("Cover", 0.0, "OEBPS/cover.html"),
            ChapterMarker("Chapter 1", 0.10, "OEBPS/ch01.html"),
            ChapterMarker("Chapter 2", 0.45, "OEBPS/ch02.html"),
            ChapterMarker("Epilogue", 0.90, "OEBPS/epilogue.html")
        )

        assertEquals("Cover", BookViewModel.findChapterForProgression(markers, 0.0))
        assertEquals("Cover", BookViewModel.findChapterForProgression(markers, 0.05))
        assertEquals("Chapter 1", BookViewModel.findChapterForProgression(markers, 0.10))
        assertEquals("Chapter 2", BookViewModel.findChapterForProgression(markers, 0.55))
        assertEquals("Epilogue", BookViewModel.findChapterForProgression(markers, 1.0))
    }
}
