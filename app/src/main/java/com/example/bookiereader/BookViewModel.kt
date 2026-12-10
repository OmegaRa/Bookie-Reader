package com.example.bookiereader

import android.app.Application
import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.core.content.edit
import com.example.bookiereader.audio.AudioPlaybackCallbacks
import com.example.bookiereader.audio.AudioPlaybackController
import com.example.bookiereader.audio.AudioPlaybackState
import com.example.bookiereader.data.Book
import com.example.bookiereader.data.LoginRequest
import com.example.bookiereader.data.local.AppDatabase
import com.example.bookiereader.data.local.LocalBookEntity
import com.example.bookiereader.network.ApiService
import com.example.bookiereader.network.GithubService
import com.example.bookiereader.network.SessionCookieJar
import com.example.bookiereader.security.SecureStorage
import com.example.bookiereader.security.SecurityUtils
import com.google.gson.GsonBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.siegmann.epublib.epub.EpubReader
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Manifest
import org.readium.r2.shared.publication.Publication
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.epub.EpubParser
import org.readium.r2.streamer.parser.pdf.PdfParser
import org.readium.r2.shared.util.asset.Asset
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.navigator.epub.EpubNavigatorFactory
import org.readium.r2.navigator.VisualNavigator
import org.readium.r2.navigator.pdf.PdfNavigatorFactory
import org.readium.adapter.pdfium.navigator.PdfiumEngineProvider
import org.readium.adapter.pdfium.document.PdfiumDocumentFactory
import org.readium.r2.shared.util.Try
import org.readium.r2.shared.util.Try.Success
import org.readium.r2.shared.util.Try.Failure
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.services.isRestricted
import org.readium.r2.shared.publication.services.locate
import org.readium.r2.shared.publication.services.locateProgression
import org.readium.r2.shared.publication.services.positionsByReadingOrder
import org.readium.r2.shared.publication.services.protectionName
import com.github.barteksc.pdfviewer.PDFView
import com.google.gson.reflect.TypeToken
import org.json.JSONObject
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

data class ReaderPage(val content: String, val basePath: String?)

data class TocItem(
    val title: String,
    val href: String,
    val level: Int = 0,
    val pageIndex: Int = -1,
    val locatorJson: String? = null,
)

data class AudioChapter(
    val title: String,
    val start: Double, // in seconds
    val end: Double? = null // in seconds
)

enum class ReadingStatus { UNREAD, IN_PROGRESS, COMPLETED }

data class SeriesGroup(
    val name: String,
    val books: List<Book>
)

data class ChapterMarker(
    val title: String,
    val progression: Double,
    val href: String
)

@OptIn(ExperimentalReadiumApi::class)
class BookViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val prefs = application.getSharedPreferences("bookie_prefs", Context.MODE_PRIVATE)
    private val secureStorage = SecureStorage(application)
    private val db = AppDatabase.getDatabase(application)
    private val localBookDao = db.localBookDao()

    companion object {
        fun normalizedFileType(book: Book): String {
            val raw = if (book.isAudiobook) {
                book.audioFormat?.takeIf { it.isNotBlank() } ?: book.format
            } else {
                book.format
            }
            return raw.trim().trimStart('.').uppercase()
        }

        fun matchesSearchQuery(book: Book, query: String): Boolean {
            val trimmed = query.trim()
            if (trimmed.isEmpty()) return true
            val normalizedFormat = normalizedFileType(book)
            val matchesFormat = normalizedFormat.equals(trimmed, ignoreCase = true) ||
                (trimmed.length >= 2 && normalizedFormat.contains(trimmed, ignoreCase = true)) ||
                book.format.equals(trimmed, ignoreCase = true) ||
                (trimmed.length >= 2 && book.format.contains(trimmed, ignoreCase = true)) ||
                (book.audioFormat?.let { af ->
                    af.equals(trimmed, ignoreCase = true) ||
                        (trimmed.length >= 2 && af.contains(trimmed, ignoreCase = true))
                } ?: false)
            val matchesKind = (book.isAudiobook && trimmed.length >= 4 && "audiobook".startsWith(trimmed, ignoreCase = true)) ||
                (!book.isAudiobook && trimmed.length >= 4 && "ebook".startsWith(trimmed, ignoreCase = true))
            return book.title.contains(trimmed, ignoreCase = true) ||
                (book.author?.contains(trimmed, ignoreCase = true) ?: false) ||
                (book.series?.contains(trimmed, ignoreCase = true) ?: false) ||
                (book.tags?.any { it.contains(trimmed, ignoreCase = true) } ?: false) ||
                matchesFormat ||
                matchesKind
        }

        fun readingStatusOf(book: Book): ReadingStatus {
            val p = book.progress ?: 0f
            return when {
                p >= 0.99f -> ReadingStatus.COMPLETED
                p > 0f -> ReadingStatus.IN_PROGRESS
                else -> ReadingStatus.UNREAD
            }
        }

        fun formatSleepTimer(remainingSeconds: Int, endOfChapter: Boolean): String {
            if (endOfChapter) return "Chapter"
            if (remainingSeconds <= 0) return ""
            val hours = remainingSeconds / 3600
            val minutes = (remainingSeconds % 3600) / 60
            val seconds = remainingSeconds % 60
            return if (hours > 0) {
                String.format("%d:%02d:%02d", hours, minutes, seconds)
            } else {
                String.format("%02d:%02d", minutes, seconds)
            }
        }

        fun findNonLinearCoverHref(
            readingOrderHrefs: List<String>,
            htmlResourceHrefs: List<String>,
            landmarkCoverHrefs: Set<String>
        ): String? {
            val readingSet = readingOrderHrefs.map { it.removePrefix("/") }.toSet()
            val candidates = htmlResourceHrefs.filter { it.removePrefix("/") !in readingSet }
            if (candidates.isEmpty()) return null

            val normalizedLandmarks = landmarkCoverHrefs
                .map { it.substringBefore('#').removePrefix("/") }
                .toSet()

            val firstHref = readingOrderHrefs.firstOrNull()
                ?.substringBefore('#')?.removePrefix("/") ?: ""
            val firstFileName = firstHref.substringAfterLast('/').lowercase()
            if (firstHref in normalizedLandmarks ||
                "cover" in firstFileName ||
                firstFileName.startsWith("titlepage")
            ) {
                return null
            }

            return candidates.firstOrNull { href ->
                href.substringBefore('#').removePrefix("/") in normalizedLandmarks
            } ?: candidates.firstOrNull { href ->
                val name = href.substringAfterLast('/').lowercase()
                "cover" in name || name.startsWith("titlepage")
            }
        }

        fun prependNonLinearCover(manifest: Manifest): Manifest {
            val readingOrderHrefs = manifest.readingOrder.map { it.href.toString() }
            val readingOrderSet = readingOrderHrefs.map { it.removePrefix("/") }.toSet()
            val htmlResources = manifest.resources.filter {
                it.mediaType?.isHtml == true &&
                    it.href.toString().removePrefix("/") !in readingOrderSet
            }
            if (htmlResources.isEmpty()) return manifest

            val landmarkCoverHrefs = manifest.subcollections["landmarks"]
                .orEmpty()
                .flatMap { it.links }
                .filter { link ->
                    link.rels.any { it.contains("cover", ignoreCase = true) } ||
                        (link.title?.contains("cover", ignoreCase = true) == true)
                }
                .map { it.href.toString() }
                .toSet()

            val targetHref = findNonLinearCoverHref(
                readingOrderHrefs = readingOrderHrefs,
                htmlResourceHrefs = htmlResources.map { it.href.toString() },
                landmarkCoverHrefs = landmarkCoverHrefs
            ) ?: return manifest

            val coverLink = htmlResources.firstOrNull { it.href.toString() == targetHref }
                ?: return manifest

            Log.d(
                "BookViewModel",
                "Promoted non-linear cover '${coverLink.href}' to front of readingOrder (size=${manifest.readingOrder.size + 1})"
            )

            return manifest.copy(
                readingOrder = listOf(coverLink) + manifest.readingOrder,
                resources = manifest.resources.filterNot { it.href == coverLink.href }
            )
        }

        fun isStartOfBookLocator(
            totalProgression: Double?,
            progression: Double?,
            position: Int?
        ): Boolean {
            val hasStartSignal = (totalProgression != null && totalProgression <= 0.0) ||
                (position != null && position <= 1)
            if (!hasStartSignal) return false
            val atStartTotal = totalProgression == null || totalProgression <= 0.0
            val atStartResource = progression == null || progression <= 0.0
            val atFirstPosition = position == null || position <= 1
            return atStartTotal && atStartResource && atFirstPosition
        }

        fun normalizeColumnCountMode(mode: String?): String = when (mode?.trim()?.lowercase()) {
            "single", "one", "1" -> "Single"
            "two", "two-page", "2" -> "Two"
            else -> "Auto"
        }

        fun normalizeReaderBrightness(value: Float): Float =
            if (value < 0f) -1f else value.coerceIn(0.05f, 1.0f)

        fun groupBooksBySeries(books: List<Book>): Pair<List<SeriesGroup>, List<Book>> {
            val seriesMap = linkedMapOf<String, Pair<String, MutableList<Book>>>()
            val standalone = mutableListOf<Book>()
            for (book in books) {
                val rawSeries = book.series?.trim()
                if (rawSeries.isNullOrBlank()) {
                    standalone.add(book)
                } else {
                    val key = rawSeries.lowercase()
                    val entry = seriesMap[key]
                    if (entry == null) {
                        seriesMap[key] = rawSeries to mutableListOf(book)
                    } else {
                        entry.second.add(book)
                    }
                }
            }
            val orderComparator = compareBy<Book> { it.seriesOrder ?: Double.MAX_VALUE }
                .thenBy { it.title.lowercase() }
            val groups = seriesMap.values
                .map { (displayName, list) ->
                    SeriesGroup(name = displayName, books = list.sortedWith(orderComparator))
                }
                .sortedBy { it.name.lowercase() }
            return groups to standalone
        }

        fun findChapterForProgression(
            markers: List<ChapterMarker>,
            progression: Double
        ): String? {
            if (markers.isEmpty()) return null
            val clamped = progression.coerceIn(0.0, 1.0)
            var matched: ChapterMarker? = null
            for (marker in markers) {
                if (marker.progression <= clamped + 0.0005) {
                    matched = marker
                } else {
                    break
                }
            }
            return matched?.title ?: markers.first().title
        }
    }

    // Audiobook playback states
    var currentPlayingAudiobook by mutableStateOf<Book?>(null)
        private set
    var isAudioPlaying by mutableStateOf(value = false)
        private set
    var isAudioLoading by mutableStateOf(value = false)
        private set
    var audioDuration by mutableIntStateOf(0)
        private set
    var audioPosition by mutableIntStateOf(0)
        private set
    var audioPlaybackSpeed by mutableFloatStateOf(1.0f)
        private set
    var audioChapters by mutableStateOf<List<AudioChapter>>(emptyList())
        private set
    var currentAudioChapterIndex by mutableIntStateOf(-1)
        private set
    var sleepTimerRemainingSeconds by mutableIntStateOf(0)
        private set
    var sleepTimerEndOfChapter by mutableStateOf(false)
        private set
    val isSleepTimerActive: Boolean
        get() = sleepTimerRemainingSeconds > 0 || sleepTimerEndOfChapter

    private var mediaPlayer: android.media.MediaPlayer? = null
    private var progressTrackerJob: Job? = null
    private var audioDownloadJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var sleepTimerTargetChapterIndex: Int = -1
    private var currentAudioArtwork: android.graphics.Bitmap? = null
    private var audioFocusRequest: android.media.AudioFocusRequest? = null
    private val audioManager = application.getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager

    private val audioFocusChangeListener = android.media.AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            android.media.AudioManager.AUDIOFOCUS_LOSS,
            android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> pauseAudiobook()
            android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                try { mediaPlayer?.setVolume(0.25f, 0.25f) } catch (_: Exception) {}
            }
            android.media.AudioManager.AUDIOFOCUS_GAIN -> {
                try { mediaPlayer?.setVolume(1.0f, 1.0f) } catch (_: Exception) {}
            }
        }
    }

    private fun requestAudioFocus(): Boolean {
        val result = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            val attrs = android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            val req = android.media.AudioFocusRequest.Builder(android.media.AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(attrs)
                .setOnAudioFocusChangeListener(audioFocusChangeListener)
                .build()
            audioFocusRequest = req
            audioManager.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                audioFocusChangeListener,
                android.media.AudioManager.STREAM_MUSIC,
                android.media.AudioManager.AUDIOFOCUS_GAIN
            )
        }
        return result == android.media.AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonAudioFocus() {
        try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                audioManager.abandonAudioFocus(audioFocusChangeListener)
            }
        } catch (_: Exception) {}
    }

    private fun syncMediaSessionNotification() {
        val book = currentPlayingAudiobook ?: return
        val subtitle = audioChapters.getOrNull(currentAudioChapterIndex)?.title
            ?: book.author
            ?: app.getString(R.string.unknown_author)
        val album = book.series ?: book.author ?: app.getString(R.string.app_name)
        AudioPlaybackController.startOrUpdate(
            app,
            AudioPlaybackState(
                title = book.title,
                subtitle = subtitle,
                album = album,
                isPlaying = isAudioPlaying,
                isLoading = isAudioLoading,
                positionMs = audioPosition.toLong(),
                durationMs = audioDuration.toLong(),
                playbackSpeed = audioPlaybackSpeed,
                artwork = currentAudioArtwork
            )
        )
    }

    private fun loadArtworkForNotification(book: Book) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val imageLoader = (app as? BookieReaderApplication)?.imageLoader ?: return@launch
                val localCover = if (isBookDownloaded(book.id)) getLocalBookCover(book.id) else null
                val coverModel: Any = localCover ?: (baseUrl + "books/" + book.id + "/cover" +
                    if (sessionCacheBuster.isNotEmpty()) "?v=$sessionCacheBuster" else "")
                val req = coil.request.ImageRequest.Builder(app)
                    .data(coverModel)
                    .allowHardware(false)
                    .size(512)
                    .build()
                val res = imageLoader.execute(req)
                val bmp = (res.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                if (bmp != null) {
                    withContext(Dispatchers.Main) {
                        if (currentPlayingAudiobook?.id == book.id) {
                            currentAudioArtwork = bmp
                            syncMediaSessionNotification()
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w("BookViewModel", "Failed to load cover artwork for notification", e)
            }
        }
    }

    fun setSleepTimerMinutes(minutes: Int) {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        if (minutes <= 0) {
            cancelSleepTimer()
            return
        }
        sleepTimerEndOfChapter = false
        sleepTimerTargetChapterIndex = -1
        sleepTimerRemainingSeconds = minutes * 60
        sleepTimerJob = viewModelScope.launch(Dispatchers.Main) {
            while (sleepTimerRemainingSeconds > 0) {
                delay(1000.milliseconds)
                sleepTimerRemainingSeconds = (sleepTimerRemainingSeconds - 1).coerceAtLeast(0)
            }
            pauseAudiobook()
            cancelSleepTimer()
        }
    }

    fun setSleepTimerEndOfChapter() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        sleepTimerRemainingSeconds = 0
        sleepTimerEndOfChapter = true
        sleepTimerTargetChapterIndex = currentAudioChapterIndex
    }

    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        sleepTimerJob = null
        sleepTimerRemainingSeconds = 0
        sleepTimerEndOfChapter = false
        sleepTimerTargetChapterIndex = -1
    }

    fun parseChapters(jsonStr: String?): List<AudioChapter> {
        if (jsonStr.isNullOrBlank()) return emptyList()
        return try {
            val list = mutableListOf<AudioChapter>()
            val array = org.json.JSONArray(jsonStr)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val title = obj.optString("title", "Chapter ${i + 1}")
                val start = obj.optDouble("start", obj.optDouble("start_time", 0.0))
                val end = if (obj.has("end")) obj.optDouble("end") else if (obj.has("end_time")) obj.optDouble("end_time") else null
                list.add(AudioChapter(title, start, end))
            }
            list
        } catch (e: Exception) {
            Log.e("BookViewModel", "Failed to parse chapters JSON", e)
            emptyList()
        }
    }

    private fun startMediaPlayerWithFile(context: Context, audioFile: File, book: Book) {
        val mp = android.media.MediaPlayer()
        mediaPlayer = mp
        try {
            mp.setAudioAttributes(
                android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            mp.setDataSource(context, Uri.fromFile(audioFile))
            mp.setOnPreparedListener { preparedMp ->
                isAudioLoading = false
                audioDuration = preparedMp.duration
                try {
                    preparedMp.playbackParams = preparedMp.playbackParams.setSpeed(audioPlaybackSpeed)
                } catch (e: Exception) {
                    Log.w("BookViewModel", "Failed to apply playback speed on prepare", e)
                }

                val savedProgressLoc = book.progressLocation
                val savedPositionSeconds = parseProgressLocationToSeconds(savedProgressLoc)
                if (savedPositionSeconds > 0) {
                    preparedMp.seekTo((savedPositionSeconds * 1000).toInt())
                } else if ((book.progress != null) && book.progress > 0f) {
                    val seekPos = (book.progress * preparedMp.duration).toInt()
                    preparedMp.seekTo(seekPos)
                }

                requestAudioFocus()
                preparedMp.start()
                isAudioPlaying = true
                audioPosition = preparedMp.currentPosition
                startProgressTracker()
                syncMediaSessionNotification()
            }

            mp.setOnCompletionListener {
                isAudioPlaying = false
                stopProgressTracker()
                cancelSleepTimer()
                abandonAudioFocus()
                saveAudiobookProgress(1.0f, audioDuration.toFloat() / 1000f, "completed")
                syncMediaSessionNotification()
            }

            mp.setOnErrorListener { _, what, extra ->
                Log.e("BookViewModel", "MediaPlayer error: what=$what extra=$extra")
                errorMessage = "Failed to play audio"
                isAudioPlaying = false
                isAudioLoading = false
                stopProgressTracker()
                abandonAudioFocus()
                syncMediaSessionNotification()
                false
            }

            mp.prepareAsync()
        } catch (e: Exception) {
            Log.e("BookViewModel", "Error setting data source for media player", e)
            try {
                mp.release()
            } catch (_: Exception) {}
            if (mediaPlayer === mp) {
                mediaPlayer = null
            }
            errorMessage = "Failed to start audiobook"
            isAudioLoading = false
        }
    }

    private fun cleanOldAudioCache(keepBookId: Int = -1) {
        try {
            app.cacheDir.listFiles()?.forEach { file ->
                if (file.name.endsWith(".tmp") || (file.name.startsWith("audio_cache_") && !file.name.contains("_$keepBookId."))) {
                    file.delete()
                }
            }
        } catch (e: Exception) {
            Log.e("BookViewModel", "Error cleaning audio cache", e)
        }
    }

    fun playAudiobook(context: Context, book: Book) {
        stopAudiobookPlayback()

        currentPlayingAudiobook = book
        audioChapters = parseChapters(book.chapters)
        currentAudioChapterIndex = -1
        currentAudioArtwork = null
        loadArtworkForNotification(book)
        syncMediaSessionNotification()

        val localEntity = downloadedBookIds.contains(book.id)
        val localFile = if (book.id < 0) {
            File(book.downloadUrl)
        } else if (localEntity) {
            val entity = localBooks.find { it.id == book.id }
            if (entity != null) File(entity.downloadUrl) else null
        } else null

        val cachedFile = File(app.cacheDir, "audio_cache_${book.id}.audio")

        if (localFile != null && localFile.exists()) {
            startMediaPlayerWithFile(context, localFile, book)
        } else if (cachedFile.exists() && cachedFile.length() > 0) {
            startMediaPlayerWithFile(context, cachedFile, book)
        } else {
            if (book.id < 0) {
                errorMessage = app.getString(R.string.error_file_not_found)
                return
            }
            val client = okHttpClient
            if (client == null) {
                errorMessage = app.getString(R.string.book_not_downloaded_offline)
                return
            }
            val downloadUrl = "${baseUrl}books/${book.id}/download"
            val request = Request.Builder().url(downloadUrl).build()

            isAudioLoading = true
            audioDownloadJob = viewModelScope.launch(Dispatchers.IO) {
                try {
                    cleanOldAudioCache(book.id)
                    client.newCall(request).execute().use { response ->
                        if (response.isSuccessful) {
                            val body = response.body
                            val tempFile = File(app.cacheDir, "audio_cache_${book.id}.tmp")
                            FileOutputStream(tempFile).use { output ->
                                body.byteStream().use { input ->
                                    val buffer = ByteArray(64 * 1024)
                                    var bytesRead: Int
                                    while (input.read(buffer).also { bytesRead = it } != -1) {
                                        output.write(buffer, 0, bytesRead)
                                    }
                                }
                            }
                            if (tempFile.exists() && tempFile.length() > 0) {
                                if (cachedFile.exists()) {
                                    cachedFile.delete()
                                }
                                if (!tempFile.renameTo(cachedFile)) {
                                    tempFile.copyTo(cachedFile, overwrite = true)
                                    tempFile.delete()
                                }
                                withContext(Dispatchers.Main) {
                                    startMediaPlayerWithFile(context, cachedFile, book)
                                }
                            } else {
                                withContext(Dispatchers.Main) {
                                    isAudioLoading = false
                                    errorMessage = "Failed to load audio"
                                }
                            }
                        } else {
                            withContext(Dispatchers.Main) {
                                isAudioLoading = false
                                errorMessage = "Failed to load audio (${response.code})"
                            }
                        }
                    }
                } catch (e: Exception) {
                    if (e !is CancellationException) {
                        Log.e("BookViewModel", "Error downloading audiobook stream", e)
                        withContext(Dispatchers.Main) {
                            isAudioLoading = false
                            errorMessage = "Failed to load audio"
                        }
                    }
                }
            }
        }
    }

    fun pauseAudiobook() {
        mediaPlayer?.let {
            if (it.isPlaying) {
                it.pause()
                isAudioPlaying = false
                val currentSec = it.currentPosition.toFloat() / 1000f
                val totalSec = it.duration.toFloat() / 1000f
                val progress = if (totalSec > 0) currentSec / totalSec else 0f
                saveAudiobookProgress(progress, currentSec)
            }
        }
        abandonAudioFocus()
        syncMediaSessionNotification()
    }

    fun resumeAudiobook() {
        mediaPlayer?.let {
            if (!it.isPlaying) {
                requestAudioFocus()
                try {
                    it.playbackParams = it.playbackParams.setSpeed(audioPlaybackSpeed)
                } catch (e: Exception) {
                    Log.w("BookViewModel", "Failed to apply playback speed on resume", e)
                }
                it.start()
                isAudioPlaying = true
                startProgressTracker()
                syncMediaSessionNotification()
            }
        }
    }

    fun toggleAudiobookPlayback(context: Context, book: Book) {
        if (isAudioLoading) return
        if (isAudioPlaying) {
            pauseAudiobook()
        } else if (mediaPlayer != null && currentPlayingAudiobook?.id == book.id) {
            resumeAudiobook()
        } else {
            playAudiobook(context, book)
        }
    }

    fun seekAudiobookTo(positionMs: Int) {
        mediaPlayer?.let {
            it.seekTo(positionMs)
            audioPosition = positionMs
            val currentSec = positionMs.toFloat() / 1000f
            val totalSec = it.duration.toFloat() / 1000f
            val progress = if (totalSec > 0) currentSec / totalSec else 0f
            saveAudiobookProgress(progress, currentSec)
            syncMediaSessionNotification()
        }
    }

    fun setAudiobookPlaybackSpeed(speed: Float) {
        audioPlaybackSpeed = speed
        mediaPlayer?.let {
            if (it.isPlaying) {
                try {
                    it.playbackParams = it.playbackParams.setSpeed(speed)
                } catch (e: Exception) {
                    Log.e("BookViewModel", "Failed to set playback params", e)
                }
            }
        }
        syncMediaSessionNotification()
    }

    fun skipAudiobookForward(seconds: Int = 15) {
        mediaPlayer?.let {
            val newPos = (it.currentPosition + seconds * 1000).coerceAtMost(it.duration)
            seekAudiobookTo(newPos)
        }
    }

    fun skipAudiobookBackward(seconds: Int = 15) {
        mediaPlayer?.let {
            val newPos = (it.currentPosition - seconds * 1000).coerceAtLeast(0)
            seekAudiobookTo(newPos)
        }
    }

    fun stopAudiobookPlayback() {
        audioDownloadJob?.cancel()
        audioDownloadJob = null
        isAudioLoading = false
        stopProgressTracker()
        cancelSleepTimer()
        abandonAudioFocus()
        mediaPlayer?.let { mp ->
            try {
                if (mp.duration > 0) {
                    val currentSec = mp.currentPosition.toFloat() / 1000f
                    val totalSec = mp.duration.toFloat() / 1000f
                    val progress = (currentSec / totalSec).coerceIn(0f, 1f)
                    saveAudiobookProgress(progress, currentSec)
                }
                if (mp.isPlaying) {
                    mp.stop()
                }
            } catch (_: Exception) {}
            mp.release()
        }
        mediaPlayer = null
        isAudioPlaying = false
        audioPosition = 0
        audioDuration = 0
        currentPlayingAudiobook = null
        audioChapters = emptyList()
        currentAudioChapterIndex = -1
        currentAudioArtwork = null
        AudioPlaybackController.stop(app)
    }

    private fun startProgressTracker() {
        progressTrackerJob?.cancel()
        progressTrackerJob = viewModelScope.launch(Dispatchers.Main) {
            var secondsSinceLastSync = 0
            while (isAudioPlaying) {
                mediaPlayer?.let { mp ->
                    val pos = try { mp.currentPosition } catch (_: Exception) { audioPosition }
                    audioPosition = pos
                    val currentSec = pos.toDouble() / 1000.0
                    
                    var activeIndex = -1
                    for (i in audioChapters.indices) {
                        val ch = audioChapters[i]
                        val start = ch.start
                        val end = ch.end ?: Double.MAX_VALUE
                        if (currentSec in start..<end) {
                            activeIndex = i
                            break
                        }
                    }
                    val chapterChanged = currentAudioChapterIndex != activeIndex
                    currentAudioChapterIndex = activeIndex

                    if (sleepTimerEndOfChapter) {
                        if (sleepTimerTargetChapterIndex == -1 && activeIndex >= 0) {
                            sleepTimerTargetChapterIndex = activeIndex
                        } else if (sleepTimerTargetChapterIndex >= 0 && activeIndex > sleepTimerTargetChapterIndex) {
                            cancelSleepTimer()
                            pauseAudiobook()
                        }
                    }

                    if (chapterChanged) {
                        syncMediaSessionNotification()
                    }

                    secondsSinceLastSync++
                    if (secondsSinceLastSync >= 15 && currentPlayingAudiobook != null) {
                        secondsSinceLastSync = 0
                        val totalSec = try { mp.duration.toFloat() / 1000f } catch (_: Exception) { 0f }
                        val progress = if (totalSec > 0f) (pos.toFloat() / 1000f) / totalSec else 0f
                        saveAudiobookProgress(progress, pos.toFloat() / 1000f)
                    }
                }
                delay(1000.milliseconds)
            }
        }
    }

    private fun stopProgressTracker() {
        progressTrackerJob?.cancel()
        progressTrackerJob = null
    }

    fun parseProgressLocationToSeconds(loc: String?): Double {
        if (loc.isNullOrBlank()) return 0.0
        return try {
            loc.toDoubleOrNull() ?: 0.0
        } catch (_: Exception) {
            0.0
        }
    }

    fun saveAudiobookProgress(progress: Float, seconds: Float, status: String = "reading") {
        val book = currentPlayingAudiobook ?: return
        val bookId = book.id
        
        viewModelScope.launch(Dispatchers.IO) {
            localBookDao.updateAudioProgress(bookId, progress, seconds.toString())
            prefs.edit {
                putFloat("book_progress_$bookId", progress)
            }
            withContext(Dispatchers.Main) {
                localBooks = localBooks.map { 
                    if (it.id == bookId) it.copy(progress = progress, progressLocation = seconds.toString()) else it 
                }
                books = books.map { 
                    if (it.id == bookId) it.copy(progress = progress, progressLocation = seconds.toString()) else it 
                }
                if (currentPlayingAudiobook?.id == bookId) {
                    currentPlayingAudiobook = currentPlayingAudiobook?.copy(progress = progress, progressLocation = seconds.toString())
                }
            }
            
            if (bookId > 0) {
                try {
                    apiService?.saveProgress(
                        id = bookId,
                        request = com.example.bookiereader.data.ProgressRequest(
                            progress = progress,
                            progressLocation = seconds.toString(),
                            readStatus = status
                        )
                    )
                } catch (e: Exception) {
                    Log.e("BookViewModel", "Failed to sync progress to server", e)
                }
            }
        }
    }

    fun saveCredentials(baseUrl: String, cookie: String) {
        secureStorage.saveSession(baseUrl, cookie)
    }

    fun getSavedBaseUrl(): String? = secureStorage.getBaseUrl()
    fun getSavedSessionCookie(): String? = secureStorage.getSessionCookie()
    fun getLastServerUrl(): String = secureStorage.getLastServerUrl() ?: ""

    fun clearError() {
        errorMessage = null
    }

    var isLoggedIn by mutableStateOf(secureStorage.hasActiveSession())
        private set

    var books by mutableStateOf<List<Book>>(emptyList())
        private set

    var localBooks by mutableStateOf<List<Book>>(emptyList())
        private set

    val downloadedBookIds: Set<Int>
        get() = localBooks.map { it.id }.toSet()

    var filterDownloadedOnly by mutableStateOf(false)

    val downloadingBookIds = mutableStateMapOf<Int, Boolean>()

    var isLoading by mutableStateOf(false)
        private set

    var errorMessage by mutableStateOf<String?>(null)
        private set

    var baseUrl by mutableStateOf(getSavedBaseUrl() ?: "")
        private set

    var okHttpClient: OkHttpClient? by mutableStateOf(null)
        private set

    var apiService: ApiService? by mutableStateOf(null)
        private set

    var sessionCacheBuster by mutableStateOf("")
        private set

    var currentBookFile by mutableStateOf<File?>(null)
    var currentBook by mutableStateOf<Book?>(null)
    
    var readerPages by mutableStateOf<List<ReaderPage>>(emptyList())
    var readerToc by mutableStateOf<List<TocItem>>(emptyList())
    var readerChapterMarkers by mutableStateOf<List<ChapterMarker>>(emptyList())
    var readerTotalPositions by mutableIntStateOf(0)
    var isReaderLoading by mutableStateOf(false)
    var readerError by mutableStateOf<String?>(null)
    var currentPageIndex by mutableIntStateOf(0)
    var currentProgression by mutableStateOf<Double?>(null)

    // New state for dynamic pagination - Use SnapshotStateMap for more granular updates
    val chapterPageCounts = mutableStateMapOf<Int, Int>()

    // Cache for total pages to avoid frequent recalculation
    private var _cachedTotalPages = derivedStateOf {
        if (readerPages.isEmpty()) 0
        else {
            var total = 0
            for (i in readerPages.indices) {
                total += chapterPageCounts[i] ?: 1
            }
            maxOf(1, total)
        }
    }

    val totalPagesCount: Int get() = _cachedTotalPages.value

    fun getChapterAndPage(globalIndex: Int): Pair<Int, Int> {
        if (readerPages.isEmpty()) {
            return 0 to 0
        }
        
        // Optimize: If we have many chapters, this linear search could be slow.
        // But for most books it's acceptable. We use the map directly.
        var count = 0
        for (i in readerPages.indices) {
            val pagesInChapter = chapterPageCounts[i] ?: 1
            if (globalIndex < count + pagesInChapter) {
                return i to (globalIndex - count)
            }
            count += pagesInChapter
        }
        return (readerPages.size - 1).coerceAtLeast(0) to 0
    }

    fun getGlobalIndex(chapterIndex: Int, pageInChapter: Int): Int {
        if (readerPages.isEmpty()) return 0
        val safeChapter = chapterIndex.coerceIn(0, readerPages.size - 1)
        var count = 0
        for (i in 0 until safeChapter) {
            count += chapterPageCounts[i] ?: 1
        }
        val pagesInTarget = chapterPageCounts[safeChapter] ?: 1
        return count + pageInChapter.coerceIn(0, pagesInTarget - 1)
    }

    fun updateChapterPageCount(chapterIndex: Int, count: Int) {
        if (chapterPageCounts[chapterIndex] != count) {
            chapterPageCounts[chapterIndex] = count
        }
    }
    
    // Settings state
    var readerFontSize by mutableFloatStateOf(prefs.getFloat("reader_font_size", 18f))
    var themeMode by mutableStateOf(prefs.getString("theme_mode", "System") ?: "System")
    var readerTheme by mutableStateOf(prefs.getString("reader_theme", "System") ?: "System")
    var readerScrollMode by mutableStateOf(prefs.getString("reader_scroll_mode", "Horizontal") ?: "Horizontal")
    var readerColumnCount by mutableStateOf(normalizeColumnCountMode(prefs.getString("reader_column_count", "Auto")))
    var readerKeepScreenOn by mutableStateOf(prefs.getBoolean("reader_keep_screen_on", false))
    var readerBrightness by mutableFloatStateOf(normalizeReaderBrightness(prefs.getFloat("reader_brightness", -1f)))
    var sortBy by mutableStateOf(prefs.getString("sort_by", "Author") ?: "Author")
    var isTypeAscending by mutableStateOf(prefs.getBoolean("is_type_ascending", true))
        private set
    var searchQuery by mutableStateOf("")
    var selectedTag by mutableStateOf<String?>(null)
    var selectedFileType by mutableStateOf<String?>(null)
    var selectedReadingStatus by mutableStateOf<ReadingStatus?>(null)
    var groupBySeries by mutableStateOf(prefs.getBoolean("group_by_series", false))
    var selectedSeries by mutableStateOf<String?>(null)

    val allFileTypes: List<String>
        get() = (books + localBooks)
            .map { normalizedFileType(it) }
            .filter { it.isNotBlank() }
            .distinct()
            .sorted()

    // Update state
    var isUpdateAvailable by mutableStateOf(false)
        private set
    var updateUrl by mutableStateOf<String?>(null)
        private set

    val allTags: List<String>
        get() = (books + localBooks).flatMap { it.tags ?: emptyList() }.distinct().sorted()

    fun deleteSelectedBooks(bookIds: Set<Int>) {
        viewModelScope.launch(Dispatchers.IO) {
            bookIds.forEach { id ->
                val book = (books + localBooks).find { it.id == id }
                if (book != null) {
                    deleteBook(book)
                }
            }
        }
    }

    fun updateThemeMode(mode: String) {
        if (mode.isBlank()) return
        themeMode = mode
        prefs.edit { putString("theme_mode", mode) }
    }

    var currentEpubBook: nl.siegmann.epublib.domain.Book? = null
        private set
    var currentPublication: Publication? by mutableStateOf(null)
        private set
    var epubNavigatorFactory: EpubNavigatorFactory? by mutableStateOf(null)
        private set
    var pdfNavigatorFactory: Any? by mutableStateOf(null)
        private set

    fun resetPdfNavigatorFactory() {
        pdfNavigatorFactory = null
    }

    var pdfNavigator: VisualNavigator? by mutableStateOf(null)
        private set

    private fun flattenToc(publication: Publication, links: List<Link>, level: Int = 0): List<TocItem> {
        val result = mutableListOf<TocItem>()
        for (link in links) {
            val locator = publication.locatorFromLink(link)
            result.add(TocItem(
                title = link.title ?: "Untitled",
                href = link.href.toString(),
                level = level,
                locatorJson = locator?.toJSON()?.toString()
            ))
            if (link.children.isNotEmpty()) {
                result.addAll(flattenToc(publication, link.children, level + 1))
            }
        }
        return result
    }

    private fun loadChapterMarkersAsync(publication: Publication, tocItems: List<TocItem>) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val positionsByOrder = try {
                    publication.positionsByReadingOrder()
                } catch (_: Exception) {
                    emptyList()
                }
                val totalPositions = positionsByOrder.sumOf { it.size }
                    .let { if (it > 0) it else publication.readingOrder.size }

                val readingOrder = publication.readingOrder
                val hrefToProg = linkedMapOf<String, Double>()
                readingOrder.forEachIndexed { index, link ->
                    val normalized = link.href.toString().substringBefore('#').removePrefix("/")
                    val prog = positionsByOrder.getOrNull(index)
                        ?.firstOrNull()
                        ?.locations
                        ?.totalProgression
                        ?: if (readingOrder.size > 1) {
                            index.toDouble() / readingOrder.size.toDouble()
                        } else {
                            0.0
                        }
                    hrefToProg.putIfAbsent(normalized, prog.coerceIn(0.0, 1.0))
                }

                val markers = mutableListOf<ChapterMarker>()
                for (item in tocItems) {
                    val title = item.title.trim()
                    if (title.isBlank()) continue
                    val normalizedHref = item.href.substringBefore('#').removePrefix("/")
                    val directProg = hrefToProg[normalizedHref]
                        ?: hrefToProg.entries.firstOrNull { (k, _) ->
                            k.endsWith("/$normalizedHref") || normalizedHref.endsWith("/$k")
                        }?.value
                    val prog = directProg
                        ?: item.locatorJson?.let {
                            try {
                                Locator.fromJSON(JSONObject(it))?.locations?.totalProgression
                            } catch (_: Exception) {
                                null
                            }
                        }
                    if (prog != null) {
                        markers.add(
                            ChapterMarker(
                                title = title,
                                progression = prog.coerceIn(0.0, 1.0),
                                href = normalizedHref
                            )
                        )
                    }
                }

                if (markers.isEmpty()) {
                    readingOrder.forEachIndexed { idx, link ->
                        val normalized = link.href.toString().substringBefore('#').removePrefix("/")
                        val title = link.title?.trim()?.takeIf { it.isNotBlank() } ?: "Section ${idx + 1}"
                        val prog = hrefToProg[normalized] ?: 0.0
                        markers.add(ChapterMarker(title = title, progression = prog, href = normalized))
                    }
                }

                val sortedMarkers = markers.sortedBy { it.progression }.toMutableList()
                val firstLinkHref = readingOrder.firstOrNull()?.href?.toString()
                    ?.substringBefore('#')?.removePrefix("/")
                val firstFileName = firstLinkHref?.substringAfterLast('/')?.lowercase() ?: ""
                if (firstLinkHref != null &&
                    (sortedMarkers.isEmpty() || sortedMarkers.first().progression > 0.001) &&
                    ("cover" in firstFileName || firstFileName.startsWith("titlepage"))
                ) {
                    sortedMarkers.add(0, ChapterMarker(title = "Cover", progression = 0.0, href = firstLinkHref))
                }

                withContext(Dispatchers.Main) {
                    if (currentPublication === publication) {
                        readerChapterMarkers = sortedMarkers
                        readerTotalPositions = totalPositions
                    }
                }
            } catch (e: Exception) {
                if (e !is CancellationException) {
                    Log.w("BookViewModel", "Failed to build chapter markers", e)
                }
            }
        }
    }

    // Bookmarks state
    var bookmarks by mutableStateOf<List<Locator>>(emptyList())
        private set

    fun addBookmark(locator: Locator) {
        if (!bookmarks.contains(locator)) {
            bookmarks += locator
            saveBookmarks()
        }
    }

    fun removeBookmark(locator: Locator) {
        bookmarks = bookmarks.filter { it != locator }
        saveBookmarks()
    }

    private fun saveProgressInternal(bookId: Int, progress: Float, locator: Locator?) {
        viewModelScope.launch(Dispatchers.IO) {
            localBookDao.updateProgress(bookId, progress)
            // Also update the in-memory list so the UI refreshes immediately
            val locatorJson = locator?.toJSON()?.toString()
            withContext(Dispatchers.Main) {
                localBooks = localBooks.map {
                    if (it.id == bookId) it.copy(progress = progress, progressLocation = locatorJson ?: it.progressLocation) else it
                }
                books = books.map {
                    if (it.id == bookId) it.copy(progress = progress, progressLocation = locatorJson ?: it.progressLocation) else it
                }
                if (currentBook?.id == bookId) {
                    currentBook = currentBook?.copy(progress = progress, progressLocation = locatorJson ?: currentBook?.progressLocation)
                }
            }
            
            // For remote books, we'd eventually want to sync this to the server
            // For now, we'll store it in preferences as well
            prefs.edit { 
                putFloat("book_progress_$bookId", progress)
                locator?.let {
                    putString("last_locator_$bookId", it.toJSON().toString())
                }
            }

            if (bookId > 0) {
                try {
                    val locatorJson = locator?.toJSON()?.toString()
                    apiService?.saveProgress(
                        id = bookId,
                        request = com.example.bookiereader.data.ProgressRequest(
                            progress = progress,
                            progressLocation = locatorJson,
                            readStatus = if (progress >= 0.99f) "completed" else "reading"
                        )
                    )
                } catch (e: Exception) {
                    Log.e("BookViewModel", "Failed to sync progress to server", e)
                }
            }
        }
    }

    fun saveReadingProgress(locator: Locator, fallbackProgress: Double? = null) {
        val bookId = currentBook?.id ?: return
        val progress = locator.locations.totalProgression ?: fallbackProgress ?: 0.0
        currentProgression = progress
        saveProgressInternal(bookId, progress.toFloat(), locator)
    }

    fun calculateFallbackProgress(publication: Publication?, locator: Locator): Double {
        if (publication == null) return 0.0
        val readingOrder = publication.readingOrder
        if (readingOrder.isEmpty()) return 0.0
        val currentHref = locator.href.toString().removePrefix("/")
        val currentIndex = readingOrder.indexOfFirst { 
            val linkHref = it.href.toString().removePrefix("/")
            linkHref == currentHref || linkHref.endsWith("/$currentHref") || currentHref.endsWith("/$linkHref")
        }.coerceAtLeast(0)
        val chapterProgress = locator.locations.progression ?: 0.0
        return (currentIndex + chapterProgress) / readingOrder.size.toDouble()
    }

    fun saveLegacyProgress(bookId: Int, progress: Double) {
        currentProgression = progress
        saveProgressInternal(bookId, progress.toFloat(), null)
    }

    fun getLegacyProgress(bookId: Int): Double {
        val local = prefs.getFloat("book_progress_$bookId", 0f).toDouble()
        if (local > 0.0) return local
        val bookProgress = (books + localBooks).find { it.id == bookId }?.progress?.toDouble()
            ?: currentBook?.takeIf { it.id == bookId }?.progress?.toDouble()
        return bookProgress ?: 0.0
    }

    fun getLastLocator(bookId: Int, serverLocation: String? = null): Locator? {
        val localJson = prefs.getString("last_locator_$bookId", null)
        if (!localJson.isNullOrBlank()) {
            try {
                Locator.fromJSON(JSONObject(localJson))?.let { return it }
            } catch (_: Exception) {}
        }
        val remoteJson = serverLocation?.trim()?.takeIf { it.startsWith("{") }
        if (remoteJson != null) {
            try {
                Locator.fromJSON(JSONObject(remoteJson))?.let { return it }
            } catch (_: Exception) {}
        }
        return null
    }

    suspend fun resolveInitialLocator(pub: Publication, book: Book?): Locator? {
        val bookId = book?.id ?: -1
        val savedLocator = getLastLocator(bookId, book?.progressLocation)
        if (savedLocator != null &&
            !isStartOfBookLocator(
                savedLocator.locations.totalProgression,
                savedLocator.locations.progression,
                savedLocator.locations.position
            )
        ) {
            val located = withContext(Dispatchers.IO) {
                try {
                    pub.locate(savedLocator) ?: savedLocator.takeIf { pub.get(it.href) != null }
                } catch (_: Exception) {
                    null
                }
            }
            if (located != null) {
                Log.d("BookViewModel", "Resolved initial locator from savedLocator for book $bookId: ${located.href}")
                return located
            }
        }

        val savedProgress = book?.progress?.toDouble()?.takeIf { it > 0.0 }
            ?: getLegacyProgress(bookId).takeIf { it > 0.0 }
        if (savedProgress != null && savedProgress > 0.0) {
            val clamped = savedProgress.coerceIn(0.0, 0.999)
            val byProgression = withContext(Dispatchers.IO) {
                try {
                    pub.locateProgression(clamped)
                } catch (_: Exception) {
                    null
                }
            }
            if (byProgression != null) {
                Log.d("BookViewModel", "Resolved initial locator from savedProgress ($clamped) for book $bookId: ${byProgression.href}")
                return byProgression
            }

            if (pub.readingOrder.isNotEmpty()) {
                val approxIndex = (clamped * pub.readingOrder.size).toInt()
                    .coerceIn(0, pub.readingOrder.lastIndex)
                val fallbackLink = pub.readingOrder[approxIndex]
                pub.locatorFromLink(fallbackLink)?.let {
                    Log.d("BookViewModel", "Resolved initial locator from approx readingOrder[$approxIndex] for book $bookId: ${it.href}")
                    return it
                }
            }
        }

        return pub.readingOrder.firstOrNull()?.let { pub.locatorFromLink(it) }?.also {
            Log.d("BookViewModel", "Resolved initial locator to readingOrder[0] for book $bookId: ${it.href}")
        }
    }

    suspend fun locateForScrub(pub: Publication, targetProgression: Double): Locator? {
        val clamped = targetProgression.coerceIn(0.0, 1.0)
        if (clamped <= 0.001) {
            return pub.readingOrder.firstOrNull()?.let { pub.locatorFromLink(it) }
        }
        val byProgression = withContext(Dispatchers.IO) {
            try {
                pub.locateProgression(clamped.coerceAtMost(0.9999))
            } catch (_: Exception) {
                null
            }
        }
        if (byProgression != null) return byProgression

        if (pub.readingOrder.isNotEmpty()) {
            val approxIndex = (clamped * pub.readingOrder.size).toInt()
                .coerceIn(0, pub.readingOrder.lastIndex)
            return pub.locatorFromLink(pub.readingOrder[approxIndex])
        }
        return null
    }

    fun resetBookProgress(book: Book) {
        val bookId = book.id
        if (currentPlayingAudiobook?.id == bookId) {
            stopAudiobookPlayback()
        }
        if (currentBook?.id == bookId) {
            currentProgression = 0.0
            currentPageIndex = 0
        }
        viewModelScope.launch(Dispatchers.IO) {
            prefs.edit {
                remove("book_progress_$bookId")
                remove("last_locator_$bookId")
            }
            try {
                localBookDao.updateAudioProgress(bookId, 0f, "")
            } catch (e: Exception) {
                Log.e("BookViewModel", "Failed to reset local DB progress", e)
            }
            withContext(Dispatchers.Main) {
                localBooks = localBooks.map {
                    if (it.id == bookId) it.copy(progress = 0f, progressLocation = null) else it
                }
                books = books.map {
                    if (it.id == bookId) it.copy(progress = 0f, progressLocation = null) else it
                }
                if (currentBook?.id == bookId) {
                    currentBook = currentBook?.copy(progress = 0f, progressLocation = null)
                }
            }
            if (bookId > 0) {
                try {
                    apiService?.saveProgress(
                        id = bookId,
                        request = com.example.bookiereader.data.ProgressRequest(
                            progress = 0f,
                            progressLocation = null,
                            readStatus = "unread"
                        )
                    )
                } catch (e: Exception) {
                    Log.e("BookViewModel", "Failed to sync reset progress to server", e)
                }
            }
        }
    }

    private fun saveBookmarks() {
        val bookId = currentBook?.id ?: return
        val json = GsonBuilder().create().toJson(bookmarks.map { it.toJSON().toString() })
        prefs.edit {
            putString("bookmarks_$bookId", json)
        }
    }

    private fun loadBookmarks(bookId: Int) {
        val json = prefs.getString("bookmarks_$bookId", null)
        if (json != null) {
            try {
                val listType = object : TypeToken<List<String>>() {}.type
                val stringList: List<String> = GsonBuilder().create().fromJson(json, listType)
                bookmarks = stringList.mapNotNull { Locator.fromJSON(JSONObject(it)) }
            } catch (_: Exception) {
                Log.e("BookViewModel", "Error loading bookmarks")
                bookmarks = emptyList()
            }
        } else {
            bookmarks = emptyList()
        }
    }

    var currentMobiData: MobiData? = null
        private set
    private var preparationJob: Job? = null
    private var lastPreparedParams: Any? = null
    private var hrefToPageMap = mapOf<String, Int>()

    private fun allDeduplicatedBooks(): List<Book> {
        // If remote books were fetched, server books and local books could both have books with id > 0
        // De-duplicate by ID, prioritizing localBooks (which have local filePath and local metadata)
        val allMap = LinkedHashMap<Int, Book>()
        for (b in books) {
            allMap[b.id] = b
        }
        for (b in localBooks) {
            allMap[b.id] = b
        }
        return allMap.values.toList()
    }

    val continueReadingBooks: List<Book>
        get() = allDeduplicatedBooks()
            .filter { readingStatusOf(it) == ReadingStatus.IN_PROGRESS || currentPlayingAudiobook?.id == it.id }
            .sortedWith(
                compareByDescending<Book> { currentPlayingAudiobook?.id == it.id }
                    .thenByDescending { it.progress ?: 0f }
                    .thenBy { it.title.lowercase() }
            )
            .take(10)

    val allSeriesNames: List<String>
        get() = allDeduplicatedBooks()
            .mapNotNull { it.series?.trim()?.takeIf { s -> s.isNotBlank() } }
            .distinctBy { it.lowercase() }
            .sortedBy { it.lowercase() }

    val groupedFilteredBooks: Pair<List<SeriesGroup>, List<Book>>
        get() = groupBooksBySeries(filteredBooks)

    val filteredBooks: List<Book>
        get() {
            val all = allDeduplicatedBooks()

            val filtered = all.filter { book ->
                val matchesSearch = matchesSearchQuery(book, searchQuery)
                val matchesTag = selectedTag == null || (book.tags?.contains(selectedTag) ?: false)
                val matchesDownloaded = !filterDownloadedOnly || isBookDownloaded(book.id)
                val matchesFileType = selectedFileType == null ||
                    normalizedFileType(book).equals(selectedFileType, ignoreCase = true)
                val matchesStatus = selectedReadingStatus == null ||
                    readingStatusOf(book) == selectedReadingStatus
                val matchesSeries = selectedSeries == null ||
                    book.series?.trim().equals(selectedSeries, ignoreCase = true)

                matchesSearch && matchesTag && matchesDownloaded && matchesFileType && matchesStatus && matchesSeries
            }

            if (selectedSeries != null) {
                return filtered.sortedWith(
                    compareBy<Book> { it.seriesOrder ?: Double.MAX_VALUE }
                        .thenBy { it.title.lowercase() }
                )
            }

            return when (sortBy) {
                "Title" -> filtered.sortedBy { it.title.lowercase() }
                "Author" -> filtered.sortedBy { it.author?.lowercase() ?: "" }
                "Series" -> filtered.sortedWith(
                    compareBy<Book> { it.series?.trim()?.lowercase() ?: "\uFFFF" }
                        .thenBy { it.seriesOrder ?: Double.MAX_VALUE }
                        .thenBy { it.title.lowercase() }
                )
                "Tag" -> filtered.sortedWith(compareBy<Book> { it.tags?.firstOrNull()?.lowercase() ?: "zzz" }.thenBy { it.title.lowercase() })
                "Type" -> {
                    if (isTypeAscending) {
                        filtered.sortedWith(compareBy<Book> { it.isAudiobook }.thenBy { it.title.lowercase() })
                    } else {
                        filtered.sortedWith(compareByDescending<Book> { it.isAudiobook }.thenBy { it.title.lowercase() })
                    }
                }
                else -> filtered.sortedBy { it.author?.lowercase() ?: "" }
            }
        }

    init {
        AudioPlaybackController.callbacks = object : AudioPlaybackCallbacks {
            override fun onPlay() = resumeAudiobook()
            override fun onPause() = pauseAudiobook()
            override fun onTogglePlayPause() {
                currentPlayingAudiobook?.let { toggleAudiobookPlayback(app, it) }
            }
            override fun onStop() = stopAudiobookPlayback()
            override fun onRewind() = skipAudiobookBackward()
            override fun onFastForward() = skipAudiobookForward()
            override fun onSeekTo(positionMs: Int) = seekAudiobookTo(positionMs)
        }
        loadLocalBooks()
        checkForUpdates()
        val savedUrl = getSavedBaseUrl()
        val savedSession = getSavedSessionCookie()
        if (!savedUrl.isNullOrBlank() && !savedSession.isNullOrBlank()) {
            try {
                setupClientAndFetch(savedUrl, savedSession)
            } catch (_: Exception) {
                Log.e("BookViewModel", "Failed to auto-connect")
                errorMessage = "Failed to reconnect"
            }
        }
    }

    private fun checkForUpdates() {
        viewModelScope.launch {
            try {
                val retrofit = Retrofit.Builder()
                    .baseUrl("https://api.github.com/")
                    .addConverterFactory(GsonConverterFactory.create())
                    .build()
                val service = retrofit.create(GithubService::class.java)
                val latestRelease = service.getLatestRelease()
                
                // GitHub "latest" releases can use tag_name or name for the version string
                // Depending on how the release was created. Some use "latest" as tag and "v1.1.4" as name.
                val rawVersion = latestRelease.name ?: latestRelease.tag_name
                val latestVersion = if (rawVersion.startsWith("v", ignoreCase = true)) {
                    rawVersion.substring(1)
                } else {
                    rawVersion
                }
                
                if (isNewerVersion(BuildConfig.VERSION_NAME, latestVersion) &&
                    SecurityUtils.isTrustedUpdateUrl(latestRelease.html_url)
                ) {
                    isUpdateAvailable = true
                    updateUrl = latestRelease.html_url
                }
            } catch (e: Exception) {
                Log.e("BookViewModel", "Failed to check for updates", e)
            }
        }
    }

    @Suppress("SameParameterValue")
    private fun isNewerVersion(current: String, latest: String): Boolean {
        val currentParts = current.split(".").mapNotNull { it.toIntOrNull() }
        val latestParts = latest.split(".").mapNotNull { it.toIntOrNull() }
        
        for (i in 0 until maxOf(currentParts.size, latestParts.size)) {
            val c = currentParts.getOrElse(i) { 0 }
            val l = latestParts.getOrElse(i) { 0 }
            if (l > c) return true
            if (c > l) return false
        }
        return false
    }

    fun isBookDownloaded(bookId: Int): Boolean {
        if (bookId < 0) return true
        val localBook = localBooks.find { it.id == bookId } ?: return false
        val file = File(localBook.downloadUrl)
        return file.exists()
    }

    fun getLocalBookCover(bookId: Int): File? {
        val coversDir = File(app.filesDir, "covers")
        val coverFile = File(coversDir, "cover_$bookId.jpg")
        return if (coverFile.exists()) coverFile else null
    }

    private fun loadLocalBooks() {
        viewModelScope.launch {
            val entities = localBookDao.getAllBooks()
            localBooks = entities.map { entity ->
                val savedProgress = prefs.getFloat("book_progress_${entity.id}", -1f)
                val localCover = getLocalBookCover(entity.id)
                Book(
                    id = entity.id,
                    title = entity.title,
                    author = entity.author,
                    format = entity.format,
                    downloadUrl = entity.filePath,
                    coverUrl = localCover?.absolutePath,
                    series = entity.series,
                    seriesOrder = entity.seriesOrder,
                    tags = entity.tags?.split(",")?.filter { it.isNotBlank() },
                    progress = if (savedProgress >= 0f) savedProgress else entity.progress,
                    isAudiobook = entity.isAudiobook,
                    duration = entity.duration,
                    narrator = entity.narrator,
                    audioFormat = entity.audioFormat,
                    chapters = entity.chapters,
                    progressLocation = entity.progressLocation
                )
            }
        }
    }

    fun refreshBooks() {
        val savedUrl = getSavedBaseUrl()
        val savedSession = getSavedSessionCookie()
        if (savedUrl != null && savedSession != null) {
            setupClientAndFetch(savedUrl, savedSession)
        }
    }

    private fun formatBaseUrl(url: String): String = SecurityUtils.formatServerBaseUrl(url)

    private fun createHttpClient(cookieJar: CookieJar): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .cookieJar(cookieJar)
            .addInterceptor { chain ->
                val request = chain.request()
                val newRequestBuilder = request.newBuilder()
                
                // Only add application/json if we're not requesting an image
                val path = request.url.encodedPath
                if (path.startsWith("/api/") && !path.contains("/cover") && !path.contains("/image")) {
                    newRequestBuilder.header("Accept", "application/json")
                } else if (path.contains("/cover") || path.contains("/image")) {
                    newRequestBuilder.header("Accept", "image/*")
                }
                
                chain.proceed(newRequestBuilder.build())
            }

        // Only enable sanitized header logging in debug builds; never log bodies (passwords / large files)
        if (BuildConfig.DEBUG) {
            val logging = HttpLoggingInterceptor().apply {
                level = HttpLoggingInterceptor.Level.HEADERS
                redactHeader("Cookie")
                redactHeader("Set-Cookie")
                redactHeader("Authorization")
            }
            builder.addInterceptor(logging)
        }

        return builder.build()
    }

    private fun handleSessionExpired() {
        stopAudiobookPlayback()
        secureStorage.clearSession()
        isLoggedIn = false
        baseUrl = ""
        books = emptyList()
        apiService = null
        okHttpClient = null
        (app as? BookieReaderApplication)?.resetToUnauthenticatedClient()
        errorMessage = app.getString(R.string.session_expired)
    }

    private fun parseServerErrorMessage(errorBody: String?): String? {
        if (errorBody.isNullOrBlank()) return null
        return try {
            JSONObject(errorBody).optString("error").takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    private fun setupClientAndFetch(url: String, sessionCookie: String?) {
        val formattedUrl = formatBaseUrl(url)
        val httpUrl = formattedUrl.toHttpUrlOrNull()
        if (httpUrl == null) {
            Log.e("BookViewModel", "Invalid URL: $formattedUrl")
            handleSessionExpired()
            return
        }
        baseUrl = formattedUrl
        isLoggedIn = true

        val cookieJar = SessionCookieJar(
            initialUrl = httpUrl,
            initialSessionCookie = sessionCookie,
            onSessionCookieUpdated = { updatedCookie ->
                secureStorage.saveSession(formattedUrl, updatedCookie)
            }
        )

        val client = createHttpClient(cookieJar)
        
        okHttpClient = client
        sessionCacheBuster = System.currentTimeMillis().toString()
        (app as? BookieReaderApplication)?.updateAuthenticatedClient(client)

        val gson = GsonBuilder().create()
        val retrofit = Retrofit.Builder()
            .baseUrl(formattedUrl)
            .addConverterFactory(GsonConverterFactory.create(gson))
            .client(client)
            .build()

        val service = retrofit.create(ApiService::class.java)
        apiService = service

        viewModelScope.launch {
            isLoading = true
            try {
                var currentPage = 1
                val allFetchedBooks = mutableListOf<Book>()
                var totalBooks: Int
                
                do {
                    val response = service.getBooks(page = currentPage, perPage = 100)
                    val booksWithProgress = response.books.map { book ->
                        val savedProgress = prefs.getFloat("book_progress_${book.id}", -1f)
                        if (savedProgress >= 0f) {
                            book.copy(progress = savedProgress)
                        } else {
                            book
                        }
                    }
                    allFetchedBooks.addAll(booksWithProgress)
                    totalBooks = response.total
                    currentPage++
                } while (allFetchedBooks.size < totalBooks && response.books.isNotEmpty())
                
                books = allFetchedBooks
            } catch (e: Exception) {
                if (e is retrofit2.HttpException && e.code() == 401) {
                    handleSessionExpired()
                } else if (e is java.io.IOException) {
                    errorMessage = app.getString(R.string.failed_to_connect, e.localizedMessage ?: "Network error")
                } else {
                    errorMessage = e.localizedMessage ?: app.getString(R.string.unknown_error)
                }
            } finally {
                isLoading = false
            }
        }
    }

    fun connect(url: String, username: String, password: String, onSuccess: () -> Unit) {
        val formattedUrl = formatBaseUrl(url)
        val httpUrl = formattedUrl.toHttpUrlOrNull()
        if (httpUrl == null) {
            errorMessage = app.getString(R.string.error_invalid_url)
            return
        }
        val trimmedUser = username.trim()
        if (trimmedUser.isEmpty() || password.isEmpty()) {
            errorMessage = app.getString(R.string.error_empty_credentials)
            return
        }
        
        viewModelScope.launch {
            isLoading = true
            errorMessage = null
            try {
                val cookieJar = SessionCookieJar(
                    onSessionCookieUpdated = { updatedCookie ->
                        secureStorage.saveSession(formattedUrl, updatedCookie)
                    }
                )

                val client = createHttpClient(cookieJar)
                val retrofit = Retrofit.Builder()
                    .baseUrl(formattedUrl)
                    .addConverterFactory(GsonConverterFactory.create(GsonBuilder().create()))
                    .client(client)
                    .build()

                val service = retrofit.create(ApiService::class.java)
                val loginResponse = service.login(LoginRequest(trimmedUser, password))
                
                if (loginResponse.isSuccessful) {
                    val sessionCookie = cookieJar.getSessionCookieString()
                        ?: loginResponse.headers().values("Set-Cookie").firstOrNull { it.startsWith("session=") }
                    if (sessionCookie.isNullOrBlank()) {
                        errorMessage = app.getString(R.string.session_expired)
                        return@launch
                    }

                    secureStorage.saveSession(formattedUrl, sessionCookie)
                    baseUrl = formattedUrl
                    isLoggedIn = true
                    apiService = service
                    okHttpClient = client
                    sessionCacheBuster = System.currentTimeMillis().toString()
                    (app as? BookieReaderApplication)?.updateAuthenticatedClient(client)
                    
                    var currentPage = 1
                    val allFetchedBooks = mutableListOf<Book>()
                    var totalBooks: Int
                    
                    do {
                        val response = service.getBooks(page = currentPage, perPage = 100)
                        val booksWithProgress = response.books.map { book ->
                            val savedProgress = prefs.getFloat("book_progress_${book.id}", -1f)
                            if (savedProgress >= 0f) {
                                book.copy(progress = savedProgress)
                            } else {
                                book
                            }
                        }
                        allFetchedBooks.addAll(booksWithProgress)
                        totalBooks = response.total
                        currentPage++
                    } while (allFetchedBooks.size < totalBooks && response.books.isNotEmpty())
                    
                    books = allFetchedBooks
                    onSuccess()
                } else {
                    val serverError = parseServerErrorMessage(loginResponse.errorBody()?.string())
                    errorMessage = serverError ?: app.getString(R.string.login_failed, loginResponse.code())
                }
            } catch (e: Exception) {
                errorMessage = app.getString(R.string.failed_to_connect, e.localizedMessage ?: "Network error")
            } finally {
                isLoading = false
            }
        }
    }

    fun logout(onLoggedOut: () -> Unit) {
        val currentService = apiService
        stopAudiobookPlayback()

        // Best-effort server-side session invalidation
        if (currentService != null) {
            viewModelScope.launch(Dispatchers.IO) {
                try {
                    currentService.logout()
                } catch (e: Exception) {
                    Log.w("BookViewModel", "Server logout request failed", e)
                }
            }
        }

        stopAudiobookPlayback()
        secureStorage.clearSession()

        isLoggedIn = false
        books = emptyList()
        apiService = null
        okHttpClient = null
        baseUrl = ""
        errorMessage = null
        (app as? BookieReaderApplication)?.resetToUnauthenticatedClient()
        onLoggedOut()
    }

    fun setSortOrder(order: String) {
        if (order == "Type") {
            if (sortBy == "Type") {
                isTypeAscending = !isTypeAscending
                prefs.edit { putBoolean("is_type_ascending", isTypeAscending) }
            } else {
                isTypeAscending = true
                prefs.edit { putBoolean("is_type_ascending", true) }
            }
        }
        sortBy = order
        prefs.edit { putString("sort_by", order) }
    }

    fun updateSearchQuery(query: String) {
        searchQuery = query
    }

    fun updateSelectedTag(tag: String?) {
        selectedTag = if (tag == "All" || tag == "None") null else tag
    }

    fun updateSelectedFileType(fileType: String?) {
        selectedFileType = if (fileType.isNullOrBlank() || fileType == "All") null else fileType.trim().uppercase()
    }

    fun updateSelectedReadingStatus(status: ReadingStatus?) {
        selectedReadingStatus = status
    }

    fun updateGroupBySeries(enabled: Boolean) {
        groupBySeries = enabled
        prefs.edit { putBoolean("group_by_series", enabled) }
        if (!enabled) {
            selectedSeries = null
        }
    }

    fun updateSelectedSeries(series: String?) {
        selectedSeries = series?.trim()?.takeIf { it.isNotBlank() }
    }

    fun updateReaderTheme(theme: String) {
        if (theme.isBlank()) return
        readerTheme = theme
        prefs.edit { putString("reader_theme", theme) }
    }

    fun updateReaderFontSize(delta: Int) {
        readerFontSize = (readerFontSize + delta).coerceIn(12f, 40f)
        prefs.edit { putFloat("reader_font_size", readerFontSize) }
    }

    fun updateReaderScrollMode(mode: String) {
        readerScrollMode = mode
        prefs.edit { putString("reader_scroll_mode", mode) }
    }

    fun updateReaderColumnCount(mode: String) {
        val normalized = normalizeColumnCountMode(mode)
        readerColumnCount = normalized
        prefs.edit { putString("reader_column_count", normalized) }
    }

    fun updateReaderKeepScreenOn(enabled: Boolean) {
        readerKeepScreenOn = enabled
        prefs.edit { putBoolean("reader_keep_screen_on", enabled) }
    }

    fun updateReaderBrightness(value: Float) {
        val normalized = normalizeReaderBrightness(value)
        readerBrightness = normalized
        prefs.edit { putFloat("reader_brightness", normalized) }
    }

    private fun colorToHex(color: Int): String {
        return String.format("#%06X", 0xFFFFFF and color)
    }

    private suspend fun loadLegacyEpub(
        file: File,
        bgHex: String,
        textHex: String,
        fallbackErrorMessage: String
    ): Pair<Any, List<ReaderPage>> {
        return try {
            val reader = EpubReader()
            val loadedEpub = file.inputStream().use { reader.readEpub(it) }
            val toc = mutableListOf<TocItem>()
            val allPages = mutableListOf<ReaderPage>()
            val tempHrefToPageMap = mutableMapOf<String, Int>()

            val tocResourceHrefs = loadedEpub.tableOfContents.tocReferences.map { it.resource.href }
            loadedEpub.tableOfContents.tocReferences.forEach { item ->
                toc.add(TocItem(item.title, item.resource.href, 0))
            }

            // One "Page" per Spine Item (Chapter)
            loadedEpub.spine.spineReferences.forEachIndexed { spineIndex, ref ->
                try {
                    val href = ref.resource.href
                    tempHrefToPageMap[href] = spineIndex

                    val content = ref.resource.reader.readText()
                    val basePath = ref.resource.href.substringBeforeLast("/", "")
                    val bodyRegex = Regex(
                        "<body[^>]*>(.*?)</body>",
                        setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
                    )
                    val match = bodyRegex.find(content)
                    val body = match?.groupValues?.get(1) ?: content

                    allPages.add(ReaderPage(wrapInTemplate(body, bgHex, textHex), basePath))
                } catch (_: Exception) {
                    Log.e("BookViewModel", "Error loading chapter $spineIndex")
                }
            }

            val finalToc = toc.mapIndexed { index, item ->
                val resHref = tocResourceHrefs[index].trimStart('/')
                val spineIdx = loadedEpub.spine.spineReferences.indexOfFirst {
                    val sHref = it.resource.href.trimStart('/')
                    sHref == resHref || sHref == Uri.decode(resHref)
                }
                item.copy(pageIndex = spineIdx)
            }

            withContext(Dispatchers.Main) {
                readerToc = finalToc
                hrefToPageMap = tempHrefToPageMap
                readerError = if (allPages.isEmpty()) fallbackErrorMessage else null
            }
            Pair(loadedEpub as Any, allPages)
        } catch (e: Exception) {
            Log.e("BookViewModel", "Legacy EPUB fallback failed", e)
            withContext(Dispatchers.Main) {
                readerError = fallbackErrorMessage
            }
            Pair(Unit, emptyList())
        }
    }

    private suspend fun loadLegacyPdf(file: File): Pair<Any, List<ReaderPage>> {
        return try {
            val pageCount = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer -> renderer.pageCount }
            }

            val dummyPages = List(pageCount) { ReaderPage("", null) }
            withContext(Dispatchers.Main) {
                readerError = null
            }
            Pair(pageCount as Any, dummyPages)
        } catch (e: Exception) {
            Log.e("BookViewModel", "Legacy PDF fallback failed: $e")
            withContext(Dispatchers.Main) {
                readerError = "Failed to open PDF file"
            }
            Pair(0 as Any, emptyList())
        }
    }

    fun prepareReader(file: File, bgColor: Int? = null, textColor: Int? = null) {
        val currentParams = listOf(file.absolutePath, readerFontSize, readerTheme, readerScrollMode, bgColor, textColor)
        
        val oldParams = lastPreparedParams as? List<*>
        val fileChanged = oldParams == null || oldParams[0] != file.absolutePath
        
        // If nothing changed, return
        if (!fileChanged && lastPreparedParams == currentParams && (readerPages.isNotEmpty() || currentPublication != null)) return
        
        val isReadiumFormat = file.extension.lowercase() in listOf("epub", "pdf")
        
        // If it's Readium and only preferences/colors changed, we don't need to reload the publication
        if (!fileChanged && isReadiumFormat && currentPublication != null) {
            lastPreparedParams = currentParams
            return
        }

        preparationJob?.cancel()
        
        // Only reset publication-related state if file changed
        if (fileChanged) {
            isReaderLoading = true
            readerError = null
            currentPublication = null
            epubNavigatorFactory = null
            pdfNavigatorFactory = null
            pdfNavigator = null
            currentEpubBook = null
            currentMobiData = null
            readerPages = emptyList()
            readerToc = emptyList()
            readerChapterMarkers = emptyList()
            readerTotalPositions = 0
            chapterPageCounts.clear()
        }

        preparationJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                val format = file.extension.lowercase()
                val isDark = when (readerTheme) {
                    "Dark" -> true
                    "Light" -> false
                    "System" -> (app.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) == android.content.res.Configuration.UI_MODE_NIGHT_YES
                    else -> false
                }
                val bgHex = if (bgColor != null) colorToHex(bgColor) else if (isDark) "#121212" else "#FFFFFF"
                val textHex = if (textColor != null) colorToHex(textColor) else if (isDark) "#E0E0E0" else "#1A1A1A"
                
                val result: Pair<Any, List<ReaderPage>> = withContext(Dispatchers.IO) {
                    when (format) {
                        "epub" -> {
                            val assetRetriever = AssetRetriever(app.contentResolver, DefaultHttpClient())
                            val publicationOpener = PublicationOpener(
                                publicationParser = EpubParser()
                            )
                            val publicationResult = withContext(Dispatchers.IO) {
                                currentPublication?.close()
                                val asset: Asset? = assetRetriever.retrieve(file).getOrNull()
                                if (asset != null) {
                                    // Readium 3.1.2's PublicationOpener.open shadows the constructor
                                    // callback and invokes open()'s onCreatePublication twice, so
                                    // prependNonLinearCover must stay idempotent here.
                                    publicationOpener.open(
                                        asset = asset,
                                        allowUserInteraction = false,
                                        onCreatePublication = {
                                            manifest = prependNonLinearCover(manifest)
                                        }
                                    )
                                } else {
                                    Try.failure(Exception("Asset could not be retrieved."))
                                }
                            }

                            when (publicationResult) {
                                is Success -> {
                                    val publication = publicationResult.value
                                    if (publication.isRestricted) {
                                        val protectionLabel = publication.protectionName ?: "DRM"
                                        Log.w("BookViewModel", "Readium EPUB is restricted ($protectionLabel), falling back to legacy EPUB reader")
                                        publication.close()
                                        withContext(Dispatchers.Main) {
                                            readerError = null
                                            currentPublication = null
                                            epubNavigatorFactory = null
                                            pdfNavigatorFactory = null
                                        }
                                        loadLegacyEpub(
                                            file,
                                            bgHex,
                                            textHex,
                                            "This book is DRM-protected ($protectionLabel) and cannot be opened."
                                        )
                                    } else {
                                        withContext(Dispatchers.Main) {
                                            currentPublication = publication
                                            epubNavigatorFactory = EpubNavigatorFactory(publication)
                                            val flattened = flattenToc(publication, publication.tableOfContents)
                                            readerToc = flattened
                                            loadChapterMarkersAsync(publication, flattened)
                                            loadBookmarks(currentBook?.id ?: -1)
                                        }
                                        Pair(publication as Any, emptyList())
                                    }
                                }

                                is Failure -> {
                                    val error = publicationResult.value
                                    Log.e("BookViewModel", "Readium EPUB opening failed: $error")
                                    withContext(Dispatchers.Main) {
                                        readerError = null
                                        currentPublication = null
                                        epubNavigatorFactory = null
                                        pdfNavigatorFactory = null
                                    }
                                    loadLegacyEpub(file, bgHex, textHex, "Failed to open EPUB file")
                                }
                            }
                        }
                        "mobi", "azw3" -> {
                            val mobiData = MobiExtractor.extractText(app, file)
                            val bodyRegex = Regex("<body[^>]*>(.*?)</body>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                            val match = bodyRegex.find(mobiData.text)
                            val innerBody = match?.groupValues?.get(1) ?: mobiData.text

                            val chapters = innerBody.split(Regex("(?i)<h[1-2][^>]*>"))
                            val generatedPages = mutableListOf<ReaderPage>()

                            if (chapters.size > 1) {
                                chapters.forEachIndexed { index, content ->
                                    if (content.isNotBlank()) {
                                        val prefix = if (index > 0) "<h2>" else ""
                                        generatedPages.add(ReaderPage(wrapInTemplate(prefix + content, bgHex, textHex), ""))
                                    }
                                }
                            } else {
                                generatedPages.add(ReaderPage(wrapInTemplate(innerBody, bgHex, textHex), ""))
                            }

                            Pair(mobiData, generatedPages)
                        }
                        "pdf" -> {
                            currentPublication = null
                            pdfNavigatorFactory = null

                            val assetRetriever = AssetRetriever(app.contentResolver, DefaultHttpClient())
                            val publicationOpener = PublicationOpener(
                                publicationParser = PdfParser(app, pdfFactory = PdfiumDocumentFactory(app)),
                            )
                            val publicationResult = withContext(Dispatchers.IO) {
                                try {
                                    val asset: Asset? = assetRetriever.retrieve(file).getOrNull()
                                    if (asset != null) {
                                        publicationOpener.open(asset, allowUserInteraction = false)
                                    } else {
                                        Try.failure(Exception("Asset could not be retrieved."))
                                    }
                                } catch (e: Exception) {
                                    Try.failure(e)
                                }
                            }

                            when (publicationResult) {
                                is Success -> {
                                    val publication = publicationResult.value
                                    if (publication.isRestricted) {
                                        Log.w("BookViewModel", "Readium PDF is restricted (${publication.protectionName ?: "DRM"}), falling back to legacy PDF renderer")
                                        publication.close()
                                        withContext(Dispatchers.Main) {
                                            readerError = null
                                            currentPublication = null
                                            epubNavigatorFactory = null
                                            pdfNavigatorFactory = null
                                        }
                                        loadLegacyPdf(file)
                                    } else {
                                        val pdfPages = try {
                                            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                                                PdfRenderer(pfd).use { renderer ->
                                                    List(renderer.pageCount) { ReaderPage("", null) }
                                                }
                                            }
                                        } catch (_: Exception) {
                                            emptyList()
                                        }
                                        withContext(Dispatchers.Main) {
                                            currentPublication = publication
                                            val engineProvider = PdfiumEngineProvider(
                                                listener = object : PdfiumEngineProvider.Listener {
                                                    override fun onConfigurePdfView(configurator: PDFView.Configurator) {
                                                        val isHorizontal = readerScrollMode == "Horizontal"
                                                        configurator
                                                            .pageSnap(isHorizontal)
                                                            .pageFling(isHorizontal)
                                                            .autoSpacing(isHorizontal)
                                                    }
                                                }
                                            )
                                            pdfNavigatorFactory = PdfNavigatorFactory(publication, engineProvider)
                                            val flattened = flattenToc(publication, publication.tableOfContents)
                                            readerToc = flattened
                                            loadChapterMarkersAsync(publication, flattened)
                                            loadBookmarks(currentBook?.id ?: -1)
                                        }
                                        Pair(publication as Any, pdfPages)
                                    }
                                }

                                is Failure -> {
                                    val error = publicationResult.value
                                    Log.e("BookViewModel", "Readium PDF opening failed: $error")
                                    withContext(Dispatchers.Main) {
                                        readerError = null
                                        currentPublication = null
                                        epubNavigatorFactory = null
                                        pdfNavigatorFactory = null
                                    }
                                    loadLegacyPdf(file)
                                }
                            }
                        }
                        else -> throw Exception("Unsupported format")
                    }
                }
                
                withContext(Dispatchers.Main) {
                    val finalPages = result.second
                    if (format == "epub" || format == "pdf") {
                        if (result.first is Publication) {
                            currentPublication = result.first as Publication
                            currentEpubBook = null
                        } else {
                            currentEpubBook = result.first as? nl.siegmann.epublib.domain.Book
                            currentPublication = null
                        }
                        currentMobiData = null
                    } else {
                        currentMobiData = result.first as? MobiData
                        currentEpubBook = null
                        readerToc = emptyList()
                    }
                    chapterPageCounts.clear() // Reset pagination info
                    readerPages = finalPages
                    lastPreparedParams = currentParams
                }
            } catch (e: Exception) {
                if (e !is CancellationException) {
                    readerError = "Failed to load book"
                }
            } finally {
                isReaderLoading = false
            }
        }
    }

    private fun wrapInTemplate(content: String, bgHex: String, textHex: String): String {
        val isVertical = readerScrollMode == "Vertical"
        val safeContent = SecurityUtils.sanitizeHtmlForReader(content)
        return """
            <!DOCTYPE html>
            <html>
            <head>
            <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
            <style>
                * {
                    box-sizing: border-box;
                    -webkit-tap-highlight-color: transparent;
                }
                html, body {
                    margin: 0;
                    padding: 0;
                    background-color: $bgHex;
                    color: $textHex;
                    width: 100vw;
                    ${if (isVertical) "" else "height: 100vh; overflow: hidden;"}
                    font-family: "Georgia", serif;
                }
                body {
                    font-size: ${readerFontSize}px;
                    line-height: 1.6;
                    -webkit-text-size-adjust: none;
                }
                #content-container {
                    ${if (isVertical) "" else "height: 100vh;"}
                    width: 100vw;
                    ${if (isVertical) "" else """
                    /* Using column-width slightly less than 100vw to ensure single column per view */
                    column-width: 100vw;
                    column-gap: 0;
                    column-fill: auto;
                    """}
                    padding: 40px 24px 60px 24px;
                }
                /* Desktop/Tablet wide support: two columns per screen */
                @media (min-width: 1000px) {
                    #content-container {
                        ${if (isVertical) "" else "column-width: 45vw; column-gap: 5vw;"}
                        padding: 60px 5vw;
                    }
                }
                img, svg {
                    max-width: 100% !important;
                    ${if (isVertical) "" else "max-height: calc(100vh - 120px) !important;"}
                    display: block;
                    margin: 10px auto;
                    object-fit: contain;
                    ${if (isVertical) "" else "break-inside: avoid;"}
                }
                p, h1, h2, h3, h4, h5, h6, li, blockquote {
                    ${if (isVertical) "" else "break-inside: avoid-column;"}
                    orphans: 2;
                    widows: 2;
                }
                p {
                    margin: 0 0 1em 0;
                    text-align: justify;
                    overflow-wrap: break-word;
                    word-wrap: break-word;
                }
                h1, h2, h3, h4, h5, h6 {
                    text-align: center;
                    line-height: 1.3;
                    margin: 1.2em 0 0.8em 0;
                    break-after: avoid;
                }
                /* Hide scrollbars */
                ::-webkit-scrollbar {
                    display: none;
                }
            </style>
            </head>
            <body>
                <div id="content-container">
                    $safeContent
                </div>
                <script>
                    function getPageCount() {
                        var container = document.getElementById('content-container');
                        if (!container) return 1;
                        if ($isVertical) {
                            return Math.max(1, Math.ceil(container.scrollHeight / window.innerHeight));
                        }
                        // Use scrollWidth to determine how many 'pages' (viewports) we have
                        return Math.max(1, Math.ceil(container.scrollWidth / window.innerWidth));
                    }
                    
                    function scrollToPage(index) {
                        if ($isVertical) {
                            window.scrollTo({
                                left: 0,
                                top: index * window.innerHeight,
                                behavior: 'instant'
                            });
                            return;
                        }
                        var x = index * window.innerWidth;
                        window.scrollTo({
                            left: x,
                            top: 0,
                            behavior: 'instant'
                        });
                    }

                    function reportPageCount() {
                        if (window.Android && window.Android.onPageCountReady) {
                            window.Android.onPageCountReady(getPageCount());
                        }
                    }

                    // Multi-pass reporting to handle late-loading assets
                    if (document.readyState === 'complete') {
                        reportPageCount();
                    }
                    
                    window.onload = function() {
                        reportPageCount();
                        setTimeout(reportPageCount, 500);
                        setTimeout(reportPageCount, 2000);
                    };
                    
                    window.addEventListener('resize', reportPageCount);
                    // Add observer to catch layout shifts after fonts/images load
                    const resizeObserver = new ResizeObserver(() => reportPageCount());
                    resizeObserver.observe(document.body);
                </script>
            </body>
            </html>
        """.trimIndent()
    }

    fun findPageIndexForHref(href: String): Int {
        return hrefToPageMap[href] ?: -1
    }

    fun downloadAndOpenBook(context: Context, book: Book, onReady: () -> Unit) {
        preparationJob?.cancel()
        val previousPublication = currentPublication
        currentPublication = null
        epubNavigatorFactory = null
        pdfNavigatorFactory = null
        pdfNavigator = null
        readerError = null
        isReaderLoading = true
        if (previousPublication != null) {
            viewModelScope.launch(Dispatchers.IO) {
                try { previousPublication.close() } catch (_: Exception) {}
            }
        }
        readerPages = emptyList()
        readerToc = emptyList()
        readerChapterMarkers = emptyList()
        readerTotalPositions = 0
        currentEpubBook = null
        currentMobiData = null
        lastPreparedParams = null
        currentPageIndex = 0
        currentBook = null
        currentBookFile = null

        // Check if book is local (negative ID) or downloaded server book
        if (book.id < 0) {
            val file = File(book.downloadUrl)
            if (file.exists()) {
                currentBook = book
                currentBookFile = file
                onReady()
                return
            } else {
                errorMessage = app.getString(R.string.error_file_not_found)
                return
            }
        }

        val downloadedLocal = localBooks.find { it.id == book.id }
        if (downloadedLocal != null) {
            val localFile = File(downloadedLocal.downloadUrl)
            if (localFile.exists()) {
                currentBook = book
                currentBookFile = localFile
                onReady()
                return
            }
        }

        val client = okHttpClient
        if (client == null) {
            errorMessage = app.getString(R.string.book_not_downloaded_offline)
            return
        }
        val downloadUrl = "${baseUrl}books/${book.id}/download"
        
        viewModelScope.launch {
            isLoading = true
            try {
                val request = Request.Builder().url(downloadUrl).build()
                withContext(Dispatchers.IO) {
                    client.newCall(request).execute().use { response ->
                        if (!response.isSuccessful) throw Exception(app.getString(R.string.download_failed))
                        val body = response.body
                        
                        val safeExt = SecurityUtils.sanitizeFileExtension(book.format, "epub")
                        val file = File(context.cacheDir, "book_${book.id}.$safeExt")
                        body.byteStream().use { input ->
                            FileOutputStream(file).use { output -> input.copyTo(output) }
                        }
                        
                        withContext(Dispatchers.Main) {
                            currentBookFile = file
                            currentBook = book
                            onReady()
                        }
                    }
                }
            } catch (e: Exception) {
                errorMessage = app.getString(R.string.download_error, e.localizedMessage ?: "Unknown error")
            } finally {
                isLoading = false
            }
        }
    }

    fun downloadBookForOffline(book: Book) {
        val client = okHttpClient ?: return
        if (book.id < 0 || isBookDownloaded(book.id)) return

        downloadingBookIds[book.id] = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val downloadsDir = File(app.filesDir, "downloads").apply { if (!exists()) mkdirs() }
                val coversDir = File(app.filesDir, "covers").apply { if (!exists()) mkdirs() }

                val rawExtension = if (book.isAudiobook) {
                    book.audioFormat ?: book.format.ifEmpty { "mp3" }
                } else {
                    book.format.ifEmpty { "epub" }
                }
                val extension = SecurityUtils.sanitizeFileExtension(
                    rawExtension,
                    if (book.isAudiobook) "mp3" else "epub"
                )
                val destFile = File(downloadsDir, "book_${book.id}.$extension")

                // Download book file
                val downloadUrl = "${baseUrl}books/${book.id}/download"
                val request = Request.Builder().url(downloadUrl).build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) throw Exception("Failed to download book: ${response.code}")
                    val body = response.body
                    body.byteStream().use { input ->
                        FileOutputStream(destFile).use { output -> input.copyTo(output) }
                    }
                }

                // Download cover if present
                var coverPath: String? = null
                val coverUrl = "${baseUrl}books/${book.id}/cover"
                try {
                    val coverReq = Request.Builder().url(coverUrl).build()
                    client.newCall(coverReq).execute().use { response ->
                        if (response.isSuccessful) {
                            val body = response.body
                            val coverDest = File(coversDir, "cover_${book.id}.jpg")
                            body.byteStream().use { input ->
                                FileOutputStream(coverDest).use { output -> input.copyTo(output) }
                            }
                            coverPath = coverDest.absolutePath
                        }
                    }
                } catch (e: Exception) {
                    Log.w("BookViewModel", "Failed to cache cover for book ${book.id}", e)
                }

                val entity = LocalBookEntity(
                    id = book.id,
                    title = book.title,
                    author = book.author,
                    format = book.format,
                    filePath = destFile.absolutePath,
                    series = book.series,
                    seriesOrder = book.seriesOrder,
                    tags = book.tags?.joinToString(","),
                    progress = book.progress,
                    isAudiobook = book.isAudiobook,
                    duration = book.duration,
                    narrator = book.narrator,
                    audioFormat = book.audioFormat,
                    chapters = book.chapters,
                    progressLocation = book.progressLocation,
                    coverPath = coverPath
                )

                localBookDao.insertBook(entity)

                val localBook = book.copy(
                    downloadUrl = destFile.absolutePath,
                    coverUrl = coverPath
                )

                withContext(Dispatchers.Main) {
                    localBooks = localBooks.filter { it.id != book.id } + localBook
                }
            } catch (e: Exception) {
                Log.e("BookViewModel", "Error downloading book ${book.id}", e)
                withContext(Dispatchers.Main) {
                    errorMessage = app.getString(R.string.download_error, e.localizedMessage ?: "")
                }
            } finally {
                withContext(Dispatchers.Main) {
                    downloadingBookIds.remove(book.id)
                }
            }
        }
    }

    fun removeBookDownload(book: Book) {
        viewModelScope.launch(Dispatchers.IO) {
            val localBook = localBooks.find { it.id == book.id }
            if (localBook != null) {
                localBookDao.deleteBookById(book.id)
                val bookFile = File(localBook.downloadUrl)
                if (bookFile.exists()) {
                    bookFile.delete()
                }
                val coverFile = File(app.filesDir, "covers/cover_${book.id}.jpg")
                if (coverFile.exists()) {
                    coverFile.delete()
                }
                withContext(Dispatchers.Main) {
                    localBooks = localBooks.filter { it.id != book.id }
                }
            }
        }
    }

    fun importLocalBook(context: Context, uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val rawFileName = getFileName(context, uri)
                val fileName = SecurityUtils.sanitizeFileName(
                    rawFileName,
                    "imported_book_${System.currentTimeMillis()}.epub"
                )
                val extension = SecurityUtils.sanitizeFileExtension(
                    fileName.substringAfterLast(".", ""),
                    "epub"
                )
                
                val localDir = File(context.filesDir, "local_books")
                if (!localDir.exists()) localDir.mkdirs()
                
                val destFile = File(localDir, fileName)
                if (!SecurityUtils.isFileInsideDirectory(localDir, destFile)) {
                    throw SecurityException("Invalid file path")
                }
                context.contentResolver.openInputStream(uri)?.use { inputStream ->
                    destFile.outputStream().use { output ->
                        inputStream.copyTo(output)
                    }
                } ?: return@launch
                
                val bookId = -(System.currentTimeMillis() % Int.MAX_VALUE).toInt()
                val title = fileName.substringBeforeLast(".")
                var author = context.getString(R.string.local_book)
                var series: String? = null
                var seriesIndex: Float? = null

                when (extension) {
                    "mobi", "azw3" -> {
                        try {
                            val mobiData = MobiExtractor.extractText(context, destFile)
                            series = mobiData.series
                            seriesIndex = mobiData.seriesIndex
                        } catch (_: Exception) {
                            Log.e("BookViewModel", "Error extracting MOBI metadata")
                        }
                    }
                    "epub" -> {
                        try {
                            val reader = EpubReader()
                            val epubBook = destFile.inputStream().use { reader.readEpub(it) }
                            author = epubBook.metadata.authors.firstOrNull()?.let { "${it.firstname} ${it.lastname}".trim() } ?: context.getString(R.string.unknown_author)
                        } catch (_: Exception) {
                            Log.e("BookViewModel", "Error extracting EPUB metadata")
                        }
                    }
                    "pdf" -> {
                        try {
                            val assetRetriever = AssetRetriever(app.contentResolver, DefaultHttpClient())
                            val publicationOpener = PublicationOpener(
                                publicationParser = PdfParser(app, pdfFactory = PdfiumDocumentFactory(app)),
                            )
                            val asset: Asset? = assetRetriever.retrieve(destFile).getOrNull()
                            if (asset != null) {
                                val result = publicationOpener.open(asset, allowUserInteraction = false)
                                if (result is Success) {
                                    val publication = result.value
                                    author = publication.metadata.authors.firstOrNull()?.name ?: app.getString(R.string.unknown_author)
                                    publication.close()
                                }
                            }
                        } catch (e: Exception) {
                            Log.e("BookViewModel", "Error extracting PDF metadata via Readium", e)
                        }
                    }
                }
                
                val entity = LocalBookEntity(
                    id = bookId,
                    title = title,
                    author = author,
                    format = extension,
                    filePath = destFile.absolutePath,
                    series = series,
                    seriesOrder = seriesIndex?.toDouble()
                )
                
                localBookDao.insertBook(entity)
                
                val newBook = Book(
                    id = bookId,
                    title = title,
                    author = author,
                    format = extension,
                    downloadUrl = destFile.absolutePath,
                    coverUrl = null,
                    series = series,
                    seriesOrder = seriesIndex?.toDouble(),
                    tags = null
                )
                
                withContext(Dispatchers.Main) {
                    localBooks = localBooks + newBook
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    errorMessage = app.getString(R.string.error_failed_to_import, e.localizedMessage ?: "Unknown error")
                }
            }
        }
    }

    fun deleteBook(book: Book) {
        viewModelScope.launch(Dispatchers.IO) {
            if (book.id < 0) {
                localBookDao.deleteBook(LocalBookEntity(
                    id = book.id,
                    title = book.title,
                    author = book.author,
                    format = book.format,
                    filePath = book.downloadUrl,
                    series = book.series,
                    seriesOrder = book.seriesOrder
                ))
                
                val file = File(book.downloadUrl)
                if (file.exists()) {
                    file.delete()
                }
                withContext(Dispatchers.Main) {
                    localBooks = localBooks.filter { it.id != book.id }
                }
            } else {
                // Remove local download if any exists
                removeBookDownload(book)
                withContext(Dispatchers.Main) {
                    books = books.filter { it.id != book.id }
                }
            }
        }
    }

    private fun getFileName(context: Context, uri: Uri): String? {
        var result: String? = null
        if (uri.scheme == "content") {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index != -1) result = cursor.getString(index)
                }
            }
        }
        if (result == null) {
            result = uri.path
            val cut = result?.lastIndexOf('/') ?: -1
            if (cut != -1) result = result?.substring(cut + 1)
        }
        return result
    }

    override fun onCleared() {
        super.onCleared()
        stopAudiobookPlayback()
        currentPublication?.close()
    }
}
