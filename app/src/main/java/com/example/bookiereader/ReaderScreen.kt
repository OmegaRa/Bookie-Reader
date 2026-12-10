package com.example.bookiereader

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.graphics.createBitmap
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentContainerView
import androidx.fragment.app.FragmentManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import org.readium.r2.navigator.Decoration
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.navigator.epub.EpubPreferences
import org.readium.r2.navigator.html.HtmlDecorationTemplate
import org.readium.r2.navigator.html.HtmlDecorationTemplates
import org.readium.r2.navigator.input.InputListener
import org.readium.r2.navigator.input.TapEvent
import org.readium.r2.navigator.preferences.ColumnCount
import org.readium.r2.navigator.preferences.Theme
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.services.isRestricted
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.navigator.preferences.Axis
import org.readium.r2.navigator.preferences.Fit
import org.readium.r2.navigator.preferences.ReadingProgression
import org.readium.r2.navigator.pdf.PdfNavigatorFragment
import org.readium.r2.navigator.pdf.PdfNavigatorFactory
import org.readium.r2.navigator.VisualNavigator
import org.readium.adapter.pdfium.navigator.PdfiumPreferences
import java.io.ByteArrayInputStream
import kotlin.time.Duration.Companion.milliseconds

private fun epubFontScale(fontSizePx: Float): Double = (fontSizePx / 18.0).coerceIn(0.5, 3.0)

private object BookieColumnCssStyle : Decoration.Style {
    override fun describeContents(): Int = 0
    override fun writeToParcel(dest: Parcel, flags: Int) {}

    @JvmField
    val CREATOR: Parcelable.Creator<BookieColumnCssStyle> =
        object : Parcelable.Creator<BookieColumnCssStyle> {
            override fun createFromParcel(source: Parcel): BookieColumnCssStyle = BookieColumnCssStyle
            override fun newArray(size: Int): Array<BookieColumnCssStyle?> = arrayOfNulls(size)
        }
}

private const val COLUMN_OVERRIDE_CSS = """
:root:not([style*="readium-scroll-on"])[style*="--USER__colCount: 2"],
:root:not([style*="readium-scroll-on"])[style*="--USER__colCount:2"] {
  --RS__colWidth: auto !important;
  --RS__colCount: 2 !important;
  -webkit-column-width: auto !important;
  column-width: auto !important;
  -webkit-column-count: 2 !important;
  column-count: 2 !important;
}
:root:not([style*="readium-scroll-on"])[style*="--USER__colCount: 1"],
:root:not([style*="readium-scroll-on"])[style*="--USER__colCount:1"] {
  --RS__colWidth: 100vw !important;
  --RS__colCount: 1 !important;
  -webkit-column-width: 100vw !important;
  column-width: 100vw !important;
  -webkit-column-count: 1 !important;
  column-count: 1 !important;
}
@media screen and (min-width: 48em) {
  :root:not([style*="readium-scroll-on"]):not([style*="--USER__colCount: 1"]):not([style*="--USER__colCount:1"]) {
    --RS__colWidth: auto !important;
    --RS__colCount: 2 !important;
    -webkit-column-width: auto !important;
    column-width: auto !important;
    -webkit-column-count: 2 !important;
    column-count: 2 !important;
  }
}
"""

@OptIn(ExperimentalReadiumApi::class)
private fun buildEpubNavigatorConfiguration(): EpubNavigatorFragment.Configuration {
    val templates = HtmlDecorationTemplates.defaultTemplates().apply {
        set(
            BookieColumnCssStyle::class,
            HtmlDecorationTemplate(
                layout = HtmlDecorationTemplate.Layout.BOUNDS,
                stylesheet = COLUMN_OVERRIDE_CSS
            )
        )
    }
    return EpubNavigatorFragment.Configuration(decorationTemplates = templates)
}

private fun applyWindowBrightness(window: Window?, brightness: Float) {
    val w = window ?: return
    val target = if (brightness < 0f) {
        WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
    } else {
        brightness.coerceIn(0.05f, 1.0f)
    }
    val updated = WindowManager.LayoutParams().apply {
        copyFrom(w.attributes)
        screenBrightness = target
    }
    w.attributes = updated
}

@OptIn(ExperimentalReadiumApi::class)
private fun buildEpubPreferences(
    fontSizePx: Float,
    readerTheme: String,
    isSystemDark: Boolean,
    columnCountMode: String = "Auto"
): EpubPreferences = EpubPreferences(
    scroll = false,
    columnCount = when (columnCountMode) {
        "Single" -> ColumnCount.ONE
        "Two" -> ColumnCount.TWO
        else -> ColumnCount.AUTO
    },
    fontSize = epubFontScale(fontSizePx),
    theme = when (readerTheme) {
        "Sepia" -> Theme.SEPIA
        "Dark" -> Theme.DARK
        "Light" -> Theme.LIGHT
        "System" -> if (isSystemDark) Theme.DARK else Theme.LIGHT
        else -> Theme.LIGHT
    },
    readingProgression = ReadingProgression.LTR
)

private fun VisualNavigator?.isReady(): Boolean {
    val nav = this ?: return false
    val frag = nav as? Fragment ?: return true
    return frag.isAdded && !frag.isDetached && !frag.isRemoving && frag.view != null
}

private fun safeGo(navigator: VisualNavigator?, locator: Locator, animated: Boolean = true) {
    if (!navigator.isReady()) {
        Log.w("ReaderScreen", "Ignoring go() because navigator view is not ready")
        return
    }
    try {
        navigator?.go(locator, animated = animated)
    } catch (e: Exception) {
        Log.e("ReaderScreen", "Error navigating to locator", e)
    }
}

private suspend fun awaitContainerReady(container: View) {
    if (!container.isAttachedToWindow) {
        suspendCancellableCoroutine { cont ->
            val listener = object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    v.removeOnAttachStateChangeListener(this)
                    if (cont.isActive) cont.resume(Unit)
                }

                override fun onViewDetachedFromWindow(v: View) {}
            }
            container.addOnAttachStateChangeListener(listener)
            cont.invokeOnCancellation {
                container.removeOnAttachStateChangeListener(listener)
            }
        }
    }
    suspendCancellableCoroutine { cont ->
        val runnable = Runnable {
            if (cont.isActive) cont.resume(Unit)
        }
        if (!container.post(runnable)) {
            if (cont.isActive) cont.resume(Unit)
        }
        cont.invokeOnCancellation {
            container.removeCallbacks(runnable)
        }
    }
}

private fun removeReadiumFragment(activity: FragmentActivity, containerId: Int, fragmentTag: String) {
    if (activity.isFinishing || activity.isDestroyed) return
    try {
        val fm = activity.supportFragmentManager
        if (fm.isDestroyed) return
        val frag = fm.findFragmentByTag(fragmentTag) ?: fm.findFragmentById(containerId)
        if (frag != null && frag.isAdded) {
            fm.beginTransaction()
                .setReorderingAllowed(true)
                .remove(frag)
                .commitAllowingStateLoss()
        }
    } catch (e: Exception) {
        Log.e("ReaderScreen", "Error removing Readium fragment", e)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalReadiumApi::class)
@Composable
fun ReaderScreen(viewModel: BookViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val hostView = LocalView.current
    val file = viewModel.currentBookFile

    DisposableEffect(hostView, viewModel.readerKeepScreenOn) {
        val previous = hostView.keepScreenOn
        hostView.keepScreenOn = viewModel.readerKeepScreenOn
        onDispose {
            hostView.keepScreenOn = previous
        }
    }

    DisposableEffect(context, viewModel.readerBrightness) {
        val window = (context as? Activity)?.window
        applyWindowBrightness(window, viewModel.readerBrightness)
        onDispose {}
    }

    DisposableEffect(context) {
        onDispose {
            val window = (context as? Activity)?.window
            applyWindowBrightness(window, -1f)
        }
    }
    val book = viewModel.currentBook
    val readerTheme = viewModel.readerTheme
    val systemColorScheme = MaterialTheme.colorScheme

    // UI Colors - These follow the theme and system settings
    val (uiBg, uiText) = remember(readerTheme, systemColorScheme) {
        when (readerTheme) {
            "Light" -> Pair(Color.White.toArgb(), Color.Black.toArgb())
            "Sepia" -> Pair(Color(0xFFF4ECD8).toArgb(), Color(0xFF5B4636).toArgb())
            "Dark" -> Pair(Color(0xFF121212).toArgb(), Color.White.toArgb())
            "System" -> Pair(systemColorScheme.surface.toArgb(), systemColorScheme.onSurface.toArgb())
            else -> Pair(systemColorScheme.surface.toArgb(), systemColorScheme.onSurface.toArgb())
        }
    }

    // Book Colors
    val isSystemDark = isSystemInDarkTheme()
    val (bookBg, bookText) = remember(readerTheme, isSystemDark, systemColorScheme) {
        when (readerTheme) {
            "Sepia" -> Pair(Color(0xFFF4ECD8).toArgb(), Color(0xFF5B4636).toArgb())
            "Dark" -> Pair(Color(0xFF121212).toArgb(), Color.White.toArgb())
            "Light" -> Pair(Color.White.toArgb(), Color.Black.toArgb())
            "System" -> if (isSystemDark) {
                Pair(Color(0xFF121212).toArgb(), Color.White.toArgb())
            } else {
                Pair(Color.White.toArgb(), Color.Black.toArgb())
            }
            else -> Pair(systemColorScheme.surface.toArgb(), systemColorScheme.onSurface.toArgb())
        }
    }

    val pages = viewModel.readerPages
    val error = viewModel.readerError
    val isReaderLoading = viewModel.isReaderLoading
    val toc = viewModel.readerToc
    val bookmarks = viewModel.bookmarks
    var currentNavigator by remember(book?.id) { mutableStateOf<VisualNavigator?>(null) }
    var activeLocator by remember(book?.id) { mutableStateOf<Locator?>(null) }
    var isRestoring by remember(book?.id) { mutableStateOf(true) }

    LaunchedEffect(currentNavigator) {
        val nav = currentNavigator
        if (nav != null && nav.isReady()) {
            try {
                nav.currentLocator.collect { locator ->
                    activeLocator = locator
                    if (isRestoring) return@collect

                    val totalProgression = locator.locations.totalProgression
                    if (totalProgression != null) {
                        viewModel.currentProgression = totalProgression
                        viewModel.saveReadingProgress(locator)
                    } else {
                        val fallback = viewModel.calculateFallbackProgress(viewModel.currentPublication, locator)
                        viewModel.currentProgression = fallback
                        viewModel.saveReadingProgress(locator, fallback)
                    }
                    // For PDF, position is usually the 1-indexed page number
                    locator.locations.position?.let { viewModel.currentPageIndex = it - 1 }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.e("ReaderScreen", "Error collecting currentLocator", e)
            }
        }
    }

    val format = book?.format?.lowercase() ?: ""

    // Use key(book?.id) to force reset pagerState when book changes.
    val pagerState = key(book?.id) {
        rememberPagerState(pageCount = { viewModel.totalPagesCount })
    }

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var showControls by rememberSaveable { mutableStateOf(true) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var isScrubbing by remember(book?.id) { mutableStateOf(false) }
    var scrubValue by remember(book?.id) { mutableFloatStateOf(0f) }
    val bookmarkToDeleteState = remember { mutableStateOf<Locator?>(null) }
    val bookmarkToDelete = bookmarkToDeleteState.value

    // Track the last stable position to maintain it during pagination updates
    var lastStableChapter by remember(book?.id) { mutableIntStateOf(0) }
    var lastStablePageInChapter by remember(book?.id) { mutableIntStateOf(0) }

    // Track if we have already restored the position for the current book
    var hasRestoredInitialPosition by remember(book?.id) { mutableStateOf(false) }

    // Update stable position when user finishes scrolling
    LaunchedEffect(pagerState.currentPage, pagerState.isScrollInProgress) {
        if (!pagerState.isScrollInProgress && hasRestoredInitialPosition) {
            val (c, p) = viewModel.getChapterAndPage(pagerState.currentPage)
            lastStableChapter = c
            lastStablePageInChapter = p
            
            // Save progress for legacy formats
            if (!isRestoring && currentNavigator == null && viewModel.totalPagesCount > 1) {
                val progress = pagerState.currentPage.toDouble() / (viewModel.totalPagesCount - 1).toDouble()
                book?.id?.let { viewModel.saveLegacyProgress(it, progress) }
            }
        }
    }

    // Initial position restoration logic
    LaunchedEffect(book?.id, currentNavigator) {
        if (currentNavigator == null) {
            // Legacy/Mobi path
            val progress = book?.id?.let { viewModel.getLegacyProgress(it) } ?: 0.0
            if (progress > 0.0) {
                // Wait for at least some pages to be loaded/calculated if possible
                var attempts = 0
                while (viewModel.totalPagesCount <= 1 && attempts < 10) {
                    delay(100.milliseconds)
                    attempts++
                }
                
                if (viewModel.totalPagesCount > 1) {
                    val targetPage = (progress * (viewModel.totalPagesCount - 1)).toInt().coerceIn(0, viewModel.totalPagesCount - 1)
                    pagerState.scrollToPage(targetPage)
                    val (c, p) = viewModel.getChapterAndPage(targetPage)
                    lastStableChapter = c
                    lastStablePageInChapter = p
                }
            }
            hasRestoredInitialPosition = true
            isRestoring = false
        } else {
            // Readium path - it handles its own restoration via initialLocator
            delay(1000.milliseconds) // Stability delay
            hasRestoredInitialPosition = true
            isRestoring = false
        }
    }

    // Adjust pager when page counts change to prevent jumping (Pagination Stability)
    LaunchedEffect(viewModel.chapterPageCounts) {
        if (hasRestoredInitialPosition && !isRestoring && currentNavigator == null && viewModel.readerPages.isNotEmpty()) {
            val newGlobalIndex = viewModel.getGlobalIndex(lastStableChapter, lastStablePageInChapter)
            if (newGlobalIndex != pagerState.currentPage && newGlobalIndex < viewModel.totalPagesCount) {
                pagerState.scrollToPage(newGlobalIndex)
            }
        }
    }

    // Auto-hide controls after 3 seconds, but only if settings are not shown or actively scrubbing
    LaunchedEffect(pagerState.currentPage, showControls, showSettings, isScrubbing) {
        if (showControls && !showSettings && !isScrubbing) {
            delay(3000.milliseconds)
            showControls = false
        }
    }

    LaunchedEffect(file?.absolutePath, bookBg, bookText, viewModel.readerFontSize, viewModel.readerScrollMode) {
        if (file != null && file.exists()) {
            val format = file.extension.lowercase()
            val isReadium = format == "epub" || format == "pdf"
            // Only reset navigator if it's a different book or a format that requires full reload (legacy)
            if (!isReadium || viewModel.currentBook?.id != book?.id) {
                currentNavigator = null
            }
            viewModel.prepareReader(file, bookBg, bookText)
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        gesturesEnabled = drawerState.isOpen,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = Color(uiBg),
                drawerContentColor = Color(uiText)
            ) {
                HorizontalDivider()
                if (bookmarks.isNotEmpty()) {
                    Text(
                        stringResource(R.string.bookmarks_header),
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.titleMedium
                    )
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 200.dp)) {
                        itemsIndexed(bookmarks) { _, locator ->
                            NavigationDrawerItem(
                                label = {
                                    Text(
                                        locator.title ?: "Page ${((locator.locations.totalProgression ?: 0.0) * 100).toInt()}%",
                                        maxLines = 1
                                    )
                                },
                                selected = false,
                                onClick = {},
                                modifier = Modifier.combinedClickable(
                                    onClick = {
                                        safeGo(currentNavigator, locator)
                                        scope.launch { drawerState.close() }
                                    },
                                    onLongClick = { bookmarkToDeleteState.value = locator }
                                ),
                                colors = NavigationDrawerItemDefaults.colors(
                                    unselectedTextColor = Color(uiText),
                                    unselectedContainerColor = Color.Transparent
                                )
                            )
                        }
                    }
                    HorizontalDivider()
                }

                Text(
                    stringResource(R.string.toc_header),
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.titleMedium
                )
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    itemsIndexed(toc) { _, item ->
                        NavigationDrawerItem(
                            label = {
                                Text(
                                    item.title,
                                    modifier = Modifier.padding(start = (item.level * 16).dp)
                                )
                            },
                            selected = false,
                            onClick = {
                                if ((format == "epub" || format == "pdf") && viewModel.currentPublication != null) {
                                    val itemLocator = item.locatorJson?.let { Locator.fromJSON(org.json.JSONObject(it)) }
                                    if (itemLocator != null) {
                                        safeGo(currentNavigator, itemLocator)
                                    } else {
                                        val url = org.readium.r2.shared.util.Url(item.href)
                                        val link = if (url != null) viewModel.currentPublication?.linkWithHref(url) else null
                                        if (link != null) {
                                            val locator = viewModel.currentPublication?.locatorFromLink(link)
                                            if (locator != null) {
                                                safeGo(currentNavigator, locator)
                                            }
                                        }
                                    }
                                } else {
                                    Log.d("ReaderScreen", "ToC Clicked: '${item.title}' -> target page: ${item.pageIndex}")
                                    if (item.pageIndex != -1) {
                                        scope.launch {
                                            val globalIndex = viewModel.getGlobalIndex(item.pageIndex, 0)
                                            if (globalIndex < pagerState.pageCount) {
                                                pagerState.scrollToPage(globalIndex)
                                            }
                                        }
                                    }
                                }
                                scope.launch { drawerState.close() }
                            },
                            colors = NavigationDrawerItemDefaults.colors(
                                unselectedTextColor = Color(uiText),
                                unselectedContainerColor = Color.Transparent
                            )
                        )
                    }
                }
            }
        }
    ) {
        Scaffold(
            containerColor = Color(bookBg)
        ) { padding ->
            Box(modifier = Modifier
                .fillMaxSize()
                .background(Color(bookBg))
            ) {
                if (file == null || !file.exists()) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(stringResource(R.string.error_file_not_found), color = Color(bookText))
                    }
                } else {
                    key(book?.id) {
                        when (format) {
                            "pdf" -> {
                                if (isReaderLoading) {
                                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator(color = Color(bookText))
                                    }
                                } else if (error != null) {
                                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Text(error, color = Color(bookText))
                                    }
                                } else if (viewModel.pdfNavigatorFactory != null && viewModel.currentPublication != null) {
                                    val pub = viewModel.currentPublication ?: return@Box
                                    val containerId = remember(book?.id, pub) { View.generateViewId() }
                                    val fragmentTag = remember(containerId) { "readium_pdf_$containerId" }
                                    var containerViewRef by remember(containerId) { mutableStateOf<FragmentContainerView?>(null) }

                                    DisposableEffect(containerId) {
                                        val activity = context as? FragmentActivity
                                        val fm = activity?.supportFragmentManager
                                        val callbacks = if (fm != null && !fm.isDestroyed) {
                                            object : FragmentManager.FragmentLifecycleCallbacks() {
                                                override fun onFragmentViewCreated(
                                                    fm: FragmentManager,
                                                    f: Fragment,
                                                    v: View,
                                                    savedInstanceState: Bundle?
                                                ) {
                                                    if (f.tag == fragmentTag && f is VisualNavigator) {
                                                        currentNavigator = f
                                                    }
                                                }

                                                override fun onFragmentViewDestroyed(fm: FragmentManager, f: Fragment) {
                                                    if (f.tag == fragmentTag && currentNavigator === f) {
                                                        currentNavigator = null
                                                    }
                                                }
                                            }.also { fm.registerFragmentLifecycleCallbacks(it, false) }
                                        } else null

                                        onDispose {
                                            if (callbacks != null && fm != null && !fm.isDestroyed) {
                                                fm.unregisterFragmentLifecycleCallbacks(callbacks)
                                            }
                                            if (activity != null) {
                                                removeReadiumFragment(activity, containerId, fragmentTag)
                                            }
                                            currentNavigator = null
                                        }
                                    }

                                    LaunchedEffect(containerViewRef, containerId) {
                                        val container = containerViewRef ?: return@LaunchedEffect
                                        awaitContainerReady(container)
                                        if (!container.isAttachedToWindow) return@LaunchedEffect
                                        val activity = context as? FragmentActivity ?: return@LaunchedEffect
                                        if (activity.isFinishing || activity.isDestroyed) return@LaunchedEffect
                                        val fm = activity.supportFragmentManager
                                        if (fm.isDestroyed) return@LaunchedEffect
                                        if (activity.findViewById<View>(containerId) !== container) return@LaunchedEffect

                                        if (pub.isRestricted) {
                                            Log.w("ReaderScreen", "PDF publication is restricted, falling back to legacy renderer")
                                            viewModel.resetPdfNavigatorFactory()
                                            return@LaunchedEffect
                                        }

                                        val existing = fm.findFragmentByTag(fragmentTag) as? VisualNavigator
                                        if (existing != null) {
                                            if (existing.isReady()) {
                                                currentNavigator = existing
                                            }
                                            return@LaunchedEffect
                                        }

                                        try {
                                            val initialLocator = viewModel.resolveInitialLocator(pub, book)

                                            if (initialLocator != null) {
                                                // Ensure isRestoring is true before setting up the navigator to prevent immediate saves
                                                isRestoring = true
                                                viewModel.currentProgression = initialLocator.locations.totalProgression

                                                val initialPreferences = PdfiumPreferences(
                                                    scrollAxis = if (viewModel.readerScrollMode == "Horizontal") Axis.HORIZONTAL else Axis.VERTICAL,
                                                    fit = Fit.CONTAIN,
                                                    readingProgression = ReadingProgression.LTR
                                                )

                                                @Suppress("UNCHECKED_CAST")
                                                val factory = viewModel.pdfNavigatorFactory as PdfNavigatorFactory<*, PdfiumPreferences, *>

                                                val navigatorFactory = factory.createFragmentFactory(
                                                    initialLocator = initialLocator,
                                                    initialPreferences = initialPreferences,
                                                    listener = object : PdfNavigatorFragment.Listener {}
                                                )
                                                fm.fragmentFactory = navigatorFactory
                                                val navigator = navigatorFactory.instantiate(activity.classLoader, PdfNavigatorFragment::class.java.name) as PdfNavigatorFragment<*, *>

                                                navigator.addInputListener(object : InputListener {
                                                    override fun onTap(event: TapEvent): Boolean {
                                                        showControls = !showControls
                                                        return true
                                                    }
                                                })

                                                fm.beginTransaction()
                                                    .setReorderingAllowed(true)
                                                    .replace(containerId, navigator, fragmentTag)
                                                    .commitAllowingStateLoss()
                                            }
                                        } catch (e: Exception) {
                                            Log.e("ReaderScreen", "Failed to setup PDF navigator fragment, falling back to legacy renderer", e)
                                            viewModel.resetPdfNavigatorFactory()
                                        }
                                    }

                                    LaunchedEffect(currentNavigator, viewModel.readerScrollMode) {
                                        @Suppress("UNCHECKED_CAST")
                                        val pdfNav = currentNavigator as? PdfNavigatorFragment<*, PdfiumPreferences>
                                        if (pdfNav != null && pdfNav.isReady()) {
                                            pdfNav.submitPreferences(
                                                PdfiumPreferences(
                                                    scrollAxis = if (viewModel.readerScrollMode == "Horizontal") Axis.HORIZONTAL else Axis.VERTICAL,
                                                    fit = Fit.CONTAIN,
                                                    readingProgression = ReadingProgression.LTR
                                                )
                                            )
                                        }
                                    }

                                    Box(modifier = Modifier.fillMaxSize()) {
                                        AndroidView(
                                            factory = { ctx ->
                                                FragmentContainerView(ctx).apply {
                                                    id = containerId
                                                    isSaveEnabled = false
                                                    layoutParams = ViewGroup.LayoutParams(
                                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                                        ViewGroup.LayoutParams.MATCH_PARENT
                                                    )
                                                }.also { containerViewRef = it }
                                            },
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                } else {
                                    // Fallback logic
                                    val pageScales = remember(book?.id) { mutableStateMapOf<Int, Float>() }
                                    val isCurrentPageZoomed = (pageScales[pagerState.currentPage] ?: 1f) > 1.05f

                                    LaunchedEffect(book?.id, pagerState.pageCount) {
                                        if (pagerState.pageCount > 0) {
                                            val savedLocator = viewModel.getLastLocator(book?.id ?: -1)
                                            val savedProgression = savedLocator?.locations?.totalProgression ?: book?.progress?.toDouble()
                                            if (savedProgression != null && savedProgression > 0.0) {
                                                val targetPage = (savedProgression * pagerState.pageCount).toInt().coerceIn(0, pagerState.pageCount - 1)
                                                if (targetPage > 0 && targetPage != pagerState.currentPage) {
                                                    pagerState.scrollToPage(targetPage)
                                                }
                                            }
                                        }
                                    }

                                    LaunchedEffect(pagerState.currentPage) {
                                        if (pagerState.pageCount > 0) {
                                            viewModel.currentPageIndex = pagerState.currentPage
                                            val progress = (pagerState.currentPage.toFloat() + 1f) / pagerState.pageCount.toFloat()
                                            viewModel.currentProgression = progress.toDouble()
                                        }
                                    }

                                    HorizontalPager(
                                        state = pagerState,
                                        modifier = Modifier.fillMaxSize().padding(padding),
                                        beyondViewportPageCount = 1,
                                        pageSpacing = 0.dp,
                                        userScrollEnabled = !isCurrentPageZoomed
                                    ) { pageIndex ->
                                        var scale by remember { mutableFloatStateOf(1f) }
                                        var offset by remember { mutableStateOf(Offset.Zero) }
                                        LaunchedEffect(scale) { pageScales[pageIndex] = scale }

                                        val state = rememberTransformableState { zoomChange, offsetChange, _ ->
                                            scale = (scale * zoomChange).coerceIn(1f, 5f)
                                            if (scale > 1.05f) {
                                                offset += offsetChange
                                            } else {
                                                offset = Offset.Zero
                                            }
                                        }

                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .combinedClickable(
                                                    interactionSource = remember { MutableInteractionSource() },
                                                    indication = null,
                                                    onClick = { showControls = !showControls },
                                                    onDoubleClick = {
                                                        if (scale > 1f) {
                                                            scale = 1f
                                                            offset = Offset.Zero
                                                        } else {
                                                            scale = 2.5f
                                                        }
                                                    }
                                                )
                                                .clip(RectangleShape)
                                                .transformable(state = state, enabled = scale > 1.05f)
                                                .graphicsLayer {
                                                    scaleX = scale
                                                    scaleY = scale
                                                    translationX = offset.x
                                                    translationY = offset.y
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            var renderedBitmap by remember(file.absolutePath, pageIndex) {
                                                mutableStateOf<android.graphics.Bitmap?>(null)
                                            }
                                            LaunchedEffect(file.absolutePath, pageIndex) {
                                                val bmp = withContext(Dispatchers.IO) {
                                                    try {
                                                        android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                                                            android.graphics.pdf.PdfRenderer(pfd).use { renderer ->
                                                                if (pageIndex < renderer.pageCount) {
                                                                    renderer.openPage(pageIndex).use { page ->
                                                                        val renderScale = 2.0f
                                                                        val width = (page.width * renderScale).toInt().coerceAtLeast(1)
                                                                        val height = (page.height * renderScale).toInt().coerceAtLeast(1)
                                                                        val bitmap = createBitmap(width, height, android.graphics.Bitmap.Config.ARGB_8888)
                                                                        val canvas = android.graphics.Canvas(bitmap)
                                                                        canvas.drawColor(android.graphics.Color.WHITE)
                                                                        page.render(bitmap, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                                                        bitmap
                                                                    }
                                                                } else null
                                                            }
                                                        }
                                                    } catch (e: Exception) {
                                                        Log.e("ReaderScreen", "Error rendering PDF page", e)
                                                        null
                                                    }
                                                }
                                                renderedBitmap = bmp
                                            }
                                            AndroidView(
                                                factory = { ctx ->
                                                    android.widget.ImageView(ctx).apply {
                                                        layoutParams = ViewGroup.LayoutParams(
                                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                                            ViewGroup.LayoutParams.MATCH_PARENT
                                                        )
                                                        scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                                                    }
                                                },
                                                update = { imageView ->
                                                    if (imageView.tag !== renderedBitmap) {
                                                        imageView.setImageBitmap(renderedBitmap)
                                                        imageView.tag = renderedBitmap
                                                    }
                                                },
                                                modifier = Modifier.fillMaxSize()
                                            )
                                        }
                                    }
                                }
                            }
                            "epub" -> {
                                if (isReaderLoading) {
                                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator(color = Color(bookText))
                                    }
                                } else if (error != null) {
                                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Text(error, color = Color(bookText))
                                    }
                                } else if (viewModel.currentPublication != null) {
                                    val pub = viewModel.currentPublication ?: return@Box
                                    val factory = viewModel.epubNavigatorFactory ?: return@Box
                                    val containerId = remember(book?.id, pub) { View.generateViewId() }
                                    val fragmentTag = remember(containerId) { "readium_epub_$containerId" }
                                    var containerViewRef by remember(containerId) { mutableStateOf<FragmentContainerView?>(null) }

                                    DisposableEffect(containerId) {
                                        val activity = context as? FragmentActivity
                                        val fm = activity?.supportFragmentManager
                                        val callbacks = if (fm != null && !fm.isDestroyed) {
                                            object : FragmentManager.FragmentLifecycleCallbacks() {
                                                override fun onFragmentViewCreated(
                                                    fm: FragmentManager,
                                                    f: Fragment,
                                                    v: View,
                                                    savedInstanceState: Bundle?
                                                ) {
                                                    if (f.tag == fragmentTag && f is VisualNavigator) {
                                                        currentNavigator = f
                                                    }
                                                }

                                                override fun onFragmentViewDestroyed(fm: FragmentManager, f: Fragment) {
                                                    if (f.tag == fragmentTag && currentNavigator === f) {
                                                        currentNavigator = null
                                                    }
                                                }
                                            }.also { fm.registerFragmentLifecycleCallbacks(it, false) }
                                        } else null

                                        onDispose {
                                            if (callbacks != null && fm != null && !fm.isDestroyed) {
                                                fm.unregisterFragmentLifecycleCallbacks(callbacks)
                                            }
                                            if (activity != null) {
                                                removeReadiumFragment(activity, containerId, fragmentTag)
                                            }
                                            currentNavigator = null
                                        }
                                    }

                                    LaunchedEffect(containerViewRef, containerId) {
                                        val container = containerViewRef ?: return@LaunchedEffect
                                        awaitContainerReady(container)
                                        if (!container.isAttachedToWindow) return@LaunchedEffect
                                        val activity = context as? FragmentActivity ?: return@LaunchedEffect
                                        if (activity.isFinishing || activity.isDestroyed) return@LaunchedEffect
                                        val fm = activity.supportFragmentManager
                                        if (fm.isDestroyed) return@LaunchedEffect
                                        if (activity.findViewById<View>(containerId) !== container) return@LaunchedEffect

                                        if (pub.isRestricted) {
                                            Log.w("ReaderScreen", "EPUB publication is restricted, skipping EpubNavigatorFragment")
                                            return@LaunchedEffect
                                        }

                                        val existing = fm.findFragmentByTag(fragmentTag) as? EpubNavigatorFragment
                                        if (existing != null) {
                                            if (existing.isReady()) {
                                                currentNavigator = existing
                                            }
                                            return@LaunchedEffect
                                        }

                                        try {
                                            val initialLocator = viewModel.resolveInitialLocator(pub, book)

                                            if (initialLocator != null) {
                                                // Ensure isRestoring is true before setting up the navigator to prevent immediate saves
                                                isRestoring = true

                                                val initialProgression = initialLocator.locations.totalProgression
                                                if (initialProgression != null) {
                                                    viewModel.currentProgression = initialProgression
                                                } else {
                                                    viewModel.currentProgression = viewModel.calculateFallbackProgress(pub, initialLocator)
                                                }

                                                val initialPreferences = buildEpubPreferences(
                                                    viewModel.readerFontSize,
                                                    readerTheme,
                                                    isSystemDark,
                                                    viewModel.readerColumnCount
                                                )

                                                val paginationListener = object : EpubNavigatorFragment.PaginationListener {
                                                    override fun onPageChanged(pageIndex: Int, totalPages: Int, locator: Locator) {
                                                        if (isRestoring) return

                                                        viewModel.currentPageIndex = pageIndex
                                                        val totalProgression = locator.locations.totalProgression
                                                        if (totalProgression != null) {
                                                            viewModel.currentProgression = totalProgression
                                                            viewModel.saveReadingProgress(locator)
                                                        } else {
                                                            val fallback = viewModel.calculateFallbackProgress(viewModel.currentPublication, locator)
                                                            viewModel.currentProgression = fallback
                                                            viewModel.saveReadingProgress(locator, fallback)
                                                        }
                                                    }
                                                }

                                                val listener = object : EpubNavigatorFragment.Listener {
                                                    override fun onExternalLinkActivated(url: AbsoluteUrl) {}
                                                }

                                                val navigatorFactory = factory.createFragmentFactory(
                                                    initialLocator = initialLocator,
                                                    initialPreferences = initialPreferences,
                                                    listener = listener,
                                                    paginationListener = paginationListener,
                                                    configuration = buildEpubNavigatorConfiguration()
                                                )
                                                fm.fragmentFactory = navigatorFactory
                                                val navigator = navigatorFactory.instantiate(activity.classLoader, EpubNavigatorFragment::class.java.name) as EpubNavigatorFragment
                                                navigator.addInputListener(object : InputListener {
                                                    override fun onTap(event: TapEvent): Boolean {
                                                        showControls = !showControls
                                                        return true
                                                    }
                                                })
                                                fm.beginTransaction()
                                                    .setReorderingAllowed(true)
                                                    .replace(containerId, navigator, fragmentTag)
                                                    .commitAllowingStateLoss()
                                            }
                                        } catch (e: Exception) {
                                            Log.e("ReaderScreen", "Failed to setup EPUB navigator fragment", e)
                                        }
                                    }

                                    LaunchedEffect(currentNavigator, viewModel.readerFontSize, readerTheme, isSystemDark, viewModel.readerColumnCount) {
                                        val epubNav = currentNavigator as? EpubNavigatorFragment
                                        if (epubNav != null && epubNav.isReady()) {
                                            epubNav.submitPreferences(
                                                buildEpubPreferences(
                                                    viewModel.readerFontSize,
                                                    readerTheme,
                                                    isSystemDark,
                                                    viewModel.readerColumnCount
                                                )
                                            )
                                        }
                                    }

                                    Box(modifier = Modifier.fillMaxSize()) {
                                        AndroidView(
                                            factory = { ctx ->
                                                FragmentContainerView(ctx).apply {
                                                    id = containerId
                                                    isSaveEnabled = false
                                                    layoutParams = ViewGroup.LayoutParams(
                                                        ViewGroup.LayoutParams.MATCH_PARENT,
                                                        ViewGroup.LayoutParams.MATCH_PARENT
                                                    )
                                                }.also { containerViewRef = it }
                                            },
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                } else if (viewModel.readerPages.isNotEmpty()) {
                                    Box(modifier = Modifier
                                        .fillMaxSize()
                                        .padding(padding)
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null
                                        ) { showControls = !showControls }
                                    ) {
                                        HorizontalPager(
                                            state = pagerState,
                                            modifier = Modifier.fillMaxSize(),
                                            beyondViewportPageCount = 1,
                                            pageSpacing = 0.dp,
                                            userScrollEnabled = true
                                        ) { globalIndex ->
                                            val (chapterIndex, pageInChapter) = viewModel.getChapterAndPage(globalIndex)
                                            val page = pages.getOrNull(chapterIndex)
                                            if (page != null) {
                                                Box(modifier = Modifier.fillMaxSize()) {
                                                    AndroidView(
                                                        factory = { ctx ->
                                                            WebView(ctx).apply {
                                                                layoutParams = ViewGroup.LayoutParams(
                                                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                                                    ViewGroup.LayoutParams.MATCH_PARENT
                                                                )
                                                                setBackgroundColor(bookBg)
                                                                isVerticalScrollBarEnabled = false
                                                                isHorizontalScrollBarEnabled = false
                                                                addJavascriptInterface(object {
                                                                    @Suppress("unused")
                                                                    @android.webkit.JavascriptInterface
                                                                    fun onPageCountReady(count: Int) {
                                                                        scope.launch(Dispatchers.Main) {
                                                                            val adjustedCount = maxOf(1, count)
                                                                            if (viewModel.chapterPageCounts[chapterIndex] != adjustedCount) {
                                                                                viewModel.updateChapterPageCount(chapterIndex, adjustedCount)
                                                                            }
                                                                        }
                                                                    }
                                                                }, "Android")

                                                                @SuppressLint("ClickableViewAccessibility")
                                                                setOnTouchListener { v, event ->
                                                                    if (event.action == android.view.MotionEvent.ACTION_UP) {
                                                                        val duration = event.eventTime - event.downTime
                                                                        if (duration < 200) {
                                                                            v.performClick()
                                                                            showControls = !showControls
                                                                        }
                                                                    }
                                                                    false
                                                                }

                                                                webViewClient = object : WebViewClient() {
                                                                    override fun onPageFinished(view: WebView?, url: String?) {
                                                                        super.onPageFinished(view, url)
                                                                        view?.evaluateJavascript("scrollToPage($pageInChapter)", null)
                                                                    }

                                                                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                                                        val url = request?.url?.toString() ?: return false
                                                                        val href = if (url.startsWith("file:///android_asset/")) {
                                                                            url.substringAfter("file:///android_asset/")
                                                                        } else if (url.startsWith("file://android_asset/")) {
                                                                            url.substringAfter("file://android_asset/")
                                                                        } else {
                                                                            null
                                                                        }
                                                                        if (href != null) {
                                                                            val decodedHref = android.net.Uri.decode(href)
                                                                            val cleanHref = decodedHref.substringBefore("#").trimStart('/')
                                                                            val targetChapter = viewModel.findPageIndexForHref(cleanHref)
                                                                            if (targetChapter != -1) {
                                                                                scope.launch {
                                                                                    val targetGlobal = viewModel.getGlobalIndex(targetChapter, 0)
                                                                                    pagerState.scrollToPage(targetGlobal)
                                                                                }
                                                                                return true
                                                                            }
                                                                        }
                                                                        return true
                                                                    }

                                                                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                                                                        val url = request?.url?.toString() ?: return null
                                                                        // Block external network requests from offline book HTML
                                                                        if (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)) {
                                                                            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                                                                        }
                                                                        val epub = viewModel.currentEpubBook
                                                                        val mobi = viewModel.currentMobiData
                                                                        var path = url.substringAfter("file://").trimStart('/')
                                                                        if (path.startsWith("android_asset/")) {
                                                                            path = path.substring("android_asset/".length)
                                                                        }
                                                                        path = android.net.Uri.decode(path).substringBefore("?").substringBefore("#")
                                                                        val fileName = path.substringAfterLast("/")

                                                                        if (path.contains("recindex=")) {
                                                                            val indexStr = path.substringAfter("recindex=").takeWhile { it.isDigit() }
                                                                            val index = indexStr.toIntOrNull()
                                                                            if (index != null && mobi != null) {
                                                                                val imgData = mobi.images[index]
                                                                                if (imgData != null) {
                                                                                    return WebResourceResponse("image/jpeg", null, ByteArrayInputStream(imgData))
                                                                                }
                                                                            }
                                                                        }

                                                                        if (epub != null) {
                                                                            var res = epub.resources?.getByHref(path)
                                                                            if (res == null && path.contains("/")) {
                                                                                res = epub.resources?.getByHref(path.substringAfter("/"))
                                                                            }
                                                                            if (res == null && fileName.isNotEmpty()) {
                                                                                res = epub.resources?.all?.find { 
                                                                                    val href = it.href.trimStart('/')
                                                                                    href == fileName || href.endsWith("/$fileName")
                                                                                }
                                                                            }
                                                                            if (res != null) {
                                                                                val mimeType = res.mediaType?.name ?: "image/jpeg"
                                                                                return WebResourceResponse(mimeType, null, ByteArrayInputStream(res.data))
                                                                            }
                                                                        }
                                                                        return super.shouldInterceptRequest(view, request)
                                                                    }
                                                                }

                                                                @SuppressLint("SetJavaScriptEnabled")
                                                                settings.apply {
                                                                    javaScriptEnabled = true
                                                                    domStorageEnabled = false
                                                                    defaultTextEncodingName = "utf-8"
                                                                    layoutAlgorithm = WebSettings.LayoutAlgorithm.NORMAL
                                                                    textZoom = 100
                                                                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                                                    allowFileAccess = false
                                                                    allowContentAccess = false
                                                                }
                                                            }
                                                        },
                                                        update = { view ->
                                                            val basePath = page.basePath ?: ""
                                                            val baseUrl = "file:///android_asset/${if (basePath.isEmpty()) "" else "$basePath/"}"
                                                            val currentTag = "${baseUrl}|${page.content.hashCode()}"
                                                            if (view.tag != currentTag) {
                                                                view.loadDataWithBaseURL(baseUrl, page.content, "text/html", "UTF-8", null)
                                                                view.tag = currentTag
                                                            } else {
                                                                view.evaluateJavascript("scrollToPage($pageInChapter)", null)
                                                            }
                                                        },
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                }
                                            }
                                        }
                                    }
                                } else {
                                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Text("Failed to load EPUB", color = Color(bookText))
                                    }
                                }
                            }
                            "azw3", "mobi" -> {
                                if (isReaderLoading) {
                                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        CircularProgressIndicator(color = Color(bookText))
                                    }
                                } else if (error != null) {
                                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                        Text(error, color = Color(bookText))
                                    }
                                } else {
                                    Box(modifier = Modifier
                                        .fillMaxSize()
                                        .padding(padding)
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null
                                        ) { showControls = !showControls }
                                    ) {
                                        HorizontalPager(
                                            state = pagerState,
                                            modifier = Modifier.fillMaxSize(),
                                            beyondViewportPageCount = 1,
                                            pageSpacing = 0.dp,
                                            userScrollEnabled = true
                                        ) { globalIndex ->
                                            val (chapterIndex, pageInChapter) = viewModel.getChapterAndPage(globalIndex)
                                            val page = pages.getOrNull(chapterIndex)
                                            if (page != null) {
                                                Box(modifier = Modifier.fillMaxSize()) {
                                                    AndroidView(
                                                        factory = { ctx ->
                                                            WebView(ctx).apply {
                                                                layoutParams = ViewGroup.LayoutParams(
                                                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                                                    ViewGroup.LayoutParams.MATCH_PARENT
                                                                )
                                                                setBackgroundColor(bookBg)
                                                                isVerticalScrollBarEnabled = false
                                                                isHorizontalScrollBarEnabled = false
                                                                addJavascriptInterface(object {
                                                                    @Suppress("unused")
                                                                    @android.webkit.JavascriptInterface
                                                                    fun onPageCountReady(count: Int) {
                                                                        scope.launch(Dispatchers.Main) {
                                                                            val adjustedCount = maxOf(1, count)
                                                                            if (viewModel.chapterPageCounts[chapterIndex] != adjustedCount) {
                                                                                viewModel.updateChapterPageCount(chapterIndex, adjustedCount)
                                                                            }
                                                                        }
                                                                    }
                                                                }, "Android")

                                                                @SuppressLint("ClickableViewAccessibility")
                                                                setOnTouchListener { v, event ->
                                                                    if (event.action == android.view.MotionEvent.ACTION_UP) {
                                                                        val duration = event.eventTime - event.downTime
                                                                        if (duration < 200) {
                                                                            v.performClick()
                                                                            showControls = !showControls
                                                                        }
                                                                    }
                                                                    false
                                                                }

                                                                webViewClient = object : WebViewClient() {
                                                                    override fun onPageFinished(view: WebView?, url: String?) {
                                                                        super.onPageFinished(view, url)
                                                                        view?.evaluateJavascript("scrollToPage($pageInChapter)", null)
                                                                    }

                                                                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                                                        val url = request?.url?.toString() ?: return false
                                                                        val href = if (url.startsWith("file:///android_asset/")) {
                                                                            url.substringAfter("file:///android_asset/")
                                                                        } else if (url.startsWith("file://android_asset/")) {
                                                                            url.substringAfter("file://android_asset/")
                                                                        } else {
                                                                            null
                                                                        }
                                                                        if (href != null) {
                                                                            val decodedHref = android.net.Uri.decode(href)
                                                                            val cleanHref = decodedHref.substringBefore("#").trimStart('/')
                                                                            val targetChapter = viewModel.findPageIndexForHref(cleanHref)
                                                                            if (targetChapter != -1) {
                                                                                scope.launch {
                                                                                    val targetGlobal = viewModel.getGlobalIndex(targetChapter, 0)
                                                                                    pagerState.scrollToPage(targetGlobal)
                                                                                }
                                                                                return true
                                                                            }
                                                                        }
                                                                        return true
                                                                    }

                                                                    override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
                                                                        val url = request?.url?.toString() ?: return null
                                                                        // Block external network requests from offline book HTML
                                                                        if (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)) {
                                                                            return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                                                                        }
                                                                        val epub = viewModel.currentEpubBook
                                                                        val mobi = viewModel.currentMobiData
                                                                        var path = url.substringAfter("file://").trimStart('/')
                                                                        if (path.startsWith("android_asset/")) {
                                                                            path = path.substring("android_asset/".length)
                                                                        }
                                                                        path = android.net.Uri.decode(path).substringBefore("?").substringBefore("#")
                                                                        val fileName = path.substringAfterLast("/")

                                                                        if (path.contains("recindex=")) {
                                                                            val indexStr = path.substringAfter("recindex=").takeWhile { it.isDigit() }
                                                                            val index = indexStr.toIntOrNull()
                                                                            if (index != null && mobi != null) {
                                                                                val imgData = mobi.images[index]
                                                                                if (imgData != null) {
                                                                                    return WebResourceResponse("image/jpeg", null, ByteArrayInputStream(imgData))
                                                                                }
                                                                            }
                                                                        }

                                                                        if (epub != null) {
                                                                            var res = epub.resources?.getByHref(path)
                                                                            if (res == null && path.contains("/")) {
                                                                                res = epub.resources?.getByHref(path.substringAfter("/"))
                                                                            }
                                                                            if (res == null && fileName.isNotEmpty()) {
                                                                                res = epub.resources?.all?.find { 
                                                                                    val href = it.href.trimStart('/')
                                                                                    href == fileName || href.endsWith("/$fileName")
                                                                                }
                                                                            }
                                                                            if (res != null) {
                                                                                val mimeType = res.mediaType?.name ?: "image/jpeg"
                                                                                return WebResourceResponse(mimeType, null, ByteArrayInputStream(res.data))
                                                                            }
                                                                        }
                                                                        return super.shouldInterceptRequest(view, request)
                                                                    }
                                                                }

                                                                @SuppressLint("SetJavaScriptEnabled")
                                                                settings.apply {
                                                                    javaScriptEnabled = true
                                                                    domStorageEnabled = false
                                                                    defaultTextEncodingName = "utf-8"
                                                                    layoutAlgorithm = WebSettings.LayoutAlgorithm.NORMAL
                                                                    textZoom = 100
                                                                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                                                    allowFileAccess = false
                                                                    allowContentAccess = false
                                                                }
                                                            }
                                                        },
                                                        update = { view ->
                                                            val basePath = page.basePath ?: ""
                                                            val baseUrl = "file:///android_asset/${if (basePath.isEmpty()) "" else "$basePath/"}"
                                                            val currentTag = "${baseUrl}|${page.content.hashCode()}"
                                                            if (view.tag != currentTag) {
                                                                view.loadDataWithBaseURL(baseUrl, page.content, "text/html", "UTF-8", null)
                                                                view.tag = currentTag
                                                            } else {
                                                                view.evaluateJavascript("scrollToPage($pageInChapter)", null)
                                                            }
                                                        },
                                                        modifier = Modifier.fillMaxSize()
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            else -> {
                                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    Text(stringResource(R.string.unsupported_format, format), color = Color(bookText))
                                }
                            }
                        }
                    }
                }

                // OVERLAY CONTROLS
                AnimatedVisibility(
                    visible = showControls,
                    enter = slideInVertically(initialOffsetY = { -it }) + fadeIn(),
                    exit = slideOutVertically(targetOffsetY = { -it }) + fadeOut(),
                    modifier = Modifier.align(Alignment.TopCenter)
                ) {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = Color(uiBg).copy(alpha = 0.95f),
                            titleContentColor = Color(uiText),
                            navigationIconContentColor = Color(uiText),
                            actionIconContentColor = Color(uiText)
                        ),
                        title = {
                            Text(book?.title ?: stringResource(R.string.app_name), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        },
                        navigationIcon = {
                            IconButton(onClick = onBack) {
                                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
                            }
                        },
                        actions = {
                            IconButton(onClick = { scope.launch { drawerState.open() } }) {
                                Icon(Icons.AutoMirrored.Filled.List, contentDescription = stringResource(R.string.toc_header))
                            }
                            if (format == "epub" || format == "pdf") {
                                IconButton(onClick = {
                                    activeLocator?.let { locator ->
                                        val match = viewModel.bookmarks.find { b ->
                                            val bProg = b.locations.totalProgression
                                            val locProg = locator.locations.totalProgression
                                            b.href == locator.href || (bProg != null && locProg != null && kotlin.math.abs(bProg - locProg) < 0.001)
                                        }
                                        if (match != null) {
                                            viewModel.removeBookmark(match)
                                        } else {
                                            viewModel.addBookmark(locator)
                                        }
                                    }
                                }) {
                                    val isBookmarked = activeLocator?.let { locator ->
                                        viewModel.bookmarks.any { b ->
                                            val bProg = b.locations.totalProgression
                                            val locProg = locator.locations.totalProgression
                                            b.href == locator.href || (bProg != null && locProg != null && kotlin.math.abs(bProg - locProg) < 0.001)
                                        }
                                    } ?: false
                                    Icon(
                                        if (isBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                                        contentDescription = stringResource(R.string.bookmark_label)
                                    )
                                }
                            }
                            IconButton(onClick = { showSettings = true }) {
                                Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.settings_title))
                            }
                        }
                    )
                }

                // Bottom scrubber & progress overlay
                AnimatedVisibility(
                    visible = showControls,
                    enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
                    exit = slideOutVertically(targetOffsetY = { it }) + fadeOut(),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
                    val currentBookFormat = book?.format?.lowercase() ?: ""
                    val currentProgress = when {
                        currentNavigator != null -> (viewModel.currentProgression ?: 0.0).coerceIn(0.0, 1.0)
                        viewModel.totalPagesCount > 1 -> (pagerState.currentPage.toDouble() / (viewModel.totalPagesCount - 1).toDouble()).coerceIn(0.0, 1.0)
                        else -> 0.0
                    }
                    val shownProgress = if (isScrubbing) scrubValue.toDouble() else currentProgress
                    val pct = (shownProgress * 100).toInt().coerceIn(0, 100)

                    val previewPage = if (isScrubbing && viewModel.totalPagesCount > 1) {
                        kotlin.math.round(shownProgress * (viewModel.totalPagesCount - 1)).toInt()
                            .coerceIn(0, viewModel.totalPagesCount - 1)
                    } else {
                        pagerState.currentPage
                    }

                    val previewChapter = if (currentNavigator != null) {
                        val indexedTitle = BookViewModel.findChapterForProgression(
                            viewModel.readerChapterMarkers,
                            shownProgress
                        )
                        if (isScrubbing) {
                            indexedTitle ?: activeLocator?.title?.takeIf { it.isNotBlank() } ?: ""
                        } else {
                            activeLocator?.title?.takeIf { it.isNotBlank() } ?: indexedTitle ?: ""
                        }
                    } else if (viewModel.readerToc.isNotEmpty() && viewModel.totalPagesCount > 1) {
                        val chapterIdx = viewModel.getChapterAndPage(previewPage).first
                        viewModel.readerToc.lastOrNull { it.pageIndex in 0..chapterIdx }?.title ?: ""
                    } else {
                        ""
                    }

                    val previewPositionLabel = when {
                        currentBookFormat == "pdf" && viewModel.readerPages.isNotEmpty() -> {
                            val totalPdf = viewModel.readerPages.size
                            val pageNum = if (isScrubbing) {
                                (kotlin.math.round(shownProgress * (totalPdf - 1)).toInt() + 1).coerceIn(1, totalPdf)
                            } else {
                                (viewModel.currentPageIndex + 1).coerceIn(1, totalPdf)
                            }
                            stringResource(R.string.reader_page_number, pageNum, totalPdf) + " · $pct%"
                        }
                        currentNavigator != null && viewModel.readerTotalPositions > 0 -> {
                            val totalPos = viewModel.readerTotalPositions
                            val posNum = if (isScrubbing) {
                                (kotlin.math.round(shownProgress * (totalPos - 1)).toInt() + 1).coerceIn(1, totalPos)
                            } else {
                                (activeLocator?.locations?.position
                                    ?: (kotlin.math.round(shownProgress * (totalPos - 1)).toInt() + 1))
                                    .coerceIn(1, totalPos)
                            }
                            stringResource(R.string.reader_page_number, posNum, totalPos) + " · $pct%"
                        }
                        currentNavigator != null -> stringResource(R.string.reader_progress_percent, pct)
                        else -> stringResource(R.string.reader_page_number, previewPage + 1, viewModel.totalPagesCount) + " · $pct%"
                    }

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (isScrubbing) {
                            Surface(
                                modifier = Modifier.padding(bottom = 8.dp),
                                color = Color(uiBg).copy(alpha = 0.96f),
                                shape = RoundedCornerShape(12.dp),
                                border = androidx.compose.foundation.BorderStroke(1.dp, Color(uiText).copy(alpha = 0.14f)),
                                shadowElevation = 6.dp
                            ) {
                                Column(
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    if (previewChapter.isNotBlank()) {
                                        Text(
                                            text = previewChapter,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color(uiText),
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            textAlign = TextAlign.Center
                                        )
                                        Spacer(modifier = Modifier.height(2.dp))
                                    }
                                    Text(
                                        text = previewPositionLabel,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }

                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            color = Color(uiBg).copy(alpha = 0.94f),
                            shape = RoundedCornerShape(16.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, Color(uiText).copy(alpha = 0.12f)),
                            shadowElevation = 6.dp
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = previewChapter,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = Color(uiText).copy(alpha = 0.72f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = previewPositionLabel,
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = Color(uiText)
                                    )
                                }
                                Slider(
                                    value = shownProgress.toFloat().coerceIn(0f, 1f),
                                    onValueChange = { value ->
                                        isScrubbing = true
                                        scrubValue = value.coerceIn(0f, 1f)
                                    },
                                    onValueChangeFinished = {
                                        val targetFraction = scrubValue.toDouble().coerceIn(0.0, 1.0)
                                        val nav = currentNavigator
                                        val pub = viewModel.currentPublication
                                        scope.launch {
                                            try {
                                                if (nav != null && pub != null) {
                                                    val targetLocator = viewModel.locateForScrub(pub, targetFraction)
                                                    if (targetLocator != null) {
                                                        viewModel.currentProgression =
                                                            targetLocator.locations.totalProgression ?: targetFraction
                                                        safeGo(nav, targetLocator, animated = false)
                                                    }
                                                } else if (viewModel.totalPagesCount > 1) {
                                                    val targetPage = kotlin.math.round(
                                                        targetFraction * (viewModel.totalPagesCount - 1)
                                                    ).toInt().coerceIn(0, viewModel.totalPagesCount - 1)
                                                    pagerState.scrollToPage(targetPage)
                                                }
                                            } finally {
                                                isScrubbing = false
                                            }
                                        }
                                    },
                                    valueRange = 0f..1f,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        }
                    }
                }
            }
        }

        if (showSettings) {
            AlertDialog(
                onDismissRequest = { showSettings = false },
                title = { Text(stringResource(R.string.reader_settings_title)) },
                text = {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        Text(stringResource(R.string.font_size_label, viewModel.readerFontSize), style = MaterialTheme.typography.bodyMedium)
                        Row(
                            modifier = Modifier.padding(top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Button(
                                onClick = { viewModel.updateReaderFontSize(-1) },
                                modifier = Modifier.weight(1f)
                            ) { Text("-") }
                            Spacer(Modifier.width(16.dp))
                            Button(
                                onClick = { viewModel.updateReaderFontSize(1) },
                                modifier = Modifier.weight(1f)
                            ) { Text("+") }
                        }

                        val fmt = book?.format?.lowercase() ?: ""
                        if (fmt == "pdf") {
                            Spacer(Modifier.height(16.dp))
                            Text(stringResource(R.string.scroll_mode_label), style = MaterialTheme.typography.bodyMedium)
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                FilterChip(
                                    modifier = Modifier.weight(1f),
                                    selected = viewModel.readerScrollMode == "Horizontal",
                                    onClick = { viewModel.updateReaderScrollMode("Horizontal") },
                                    label = { Text(stringResource(R.string.horizontal_label), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) }
                                )
                                FilterChip(
                                    modifier = Modifier.weight(1f),
                                    selected = viewModel.readerScrollMode == "Vertical",
                                    onClick = { viewModel.updateReaderScrollMode("Vertical") },
                                    label = { Text(stringResource(R.string.vertical_label), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) }
                                )
                            }
                        }

                        if (fmt != "pdf") {
                            Spacer(Modifier.height(16.dp))
                            Text(stringResource(R.string.theme_label), style = MaterialTheme.typography.bodyMedium)
                            Column(modifier = Modifier.padding(top = 8.dp)) {
                                val themeOptions = listOf(
                                    "System" to stringResource(R.string.theme_system),
                                    "Light" to stringResource(R.string.theme_light),
                                    "Sepia" to stringResource(R.string.theme_sepia),
                                    "Dark" to stringResource(R.string.theme_dark)
                                )
                                themeOptions.chunked(2).forEach { rowOptions ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        rowOptions.forEach { (value, label) ->
                                            FilterChip(
                                                modifier = Modifier.weight(1f),
                                                selected = viewModel.readerTheme == value,
                                                onClick = { viewModel.updateReaderTheme(value) },
                                                label = { Text(label, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (fmt == "epub") {
                            Spacer(Modifier.height(16.dp))
                            Text(stringResource(R.string.column_count_label), style = MaterialTheme.typography.bodyMedium)
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                listOf(
                                    "Auto" to R.string.column_count_auto,
                                    "Single" to R.string.column_count_single,
                                    "Two" to R.string.column_count_two
                                ).forEach { (mode, labelRes) ->
                                    FilterChip(
                                        modifier = Modifier.weight(1f),
                                        selected = viewModel.readerColumnCount == mode,
                                        onClick = { viewModel.updateReaderColumnCount(mode) },
                                        label = { Text(stringResource(labelRes), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center, maxLines = 1) }
                                    )
                                }
                            }
                        }

                        Spacer(Modifier.height(16.dp))
                        val dialogWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
                        val activityWindow = (context as? Activity)?.window
                        DisposableEffect(dialogWindow, viewModel.readerBrightness) {
                            applyWindowBrightness(dialogWindow, viewModel.readerBrightness)
                            onDispose {}
                        }
                        var brightnessDraft by remember(showSettings, viewModel.readerBrightness) {
                            mutableFloatStateOf(
                                if (viewModel.readerBrightness < 0f) 0.5f else viewModel.readerBrightness
                            )
                        }
                        var isDraggingBrightness by remember(showSettings) { mutableStateOf(false) }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            val brightnessText = if (isDraggingBrightness || viewModel.readerBrightness >= 0f) {
                                "${stringResource(R.string.brightness_label)}: ${(brightnessDraft * 100).toInt()}%"
                            } else {
                                stringResource(R.string.brightness_label)
                            }
                            Text(brightnessText, style = MaterialTheme.typography.bodyMedium)
                            if (viewModel.readerBrightness >= 0f || isDraggingBrightness) {
                                TextButton(
                                    onClick = {
                                        isDraggingBrightness = false
                                        viewModel.updateReaderBrightness(-1f)
                                        applyWindowBrightness(dialogWindow, -1f)
                                        applyWindowBrightness(activityWindow, -1f)
                                    },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp)
                                ) {
                                    Text(stringResource(R.string.brightness_system))
                                }
                            } else {
                                Text(
                                    text = stringResource(R.string.brightness_system),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                                )
                            }
                        }
                        Slider(
                            value = brightnessDraft,
                            onValueChange = { value ->
                                val clamped = value.coerceIn(0.05f, 1.0f)
                                isDraggingBrightness = true
                                brightnessDraft = clamped
                                applyWindowBrightness(dialogWindow, clamped)
                                applyWindowBrightness(activityWindow, clamped)
                            },
                            onValueChangeFinished = {
                                isDraggingBrightness = false
                                viewModel.updateReaderBrightness(brightnessDraft)
                            },
                            valueRange = 0.05f..1.0f,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.keep_screen_on_label),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = viewModel.readerKeepScreenOn,
                                onCheckedChange = { viewModel.updateReaderKeepScreenOn(it) }
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { showSettings = false }) { Text(stringResource(R.string.close)) }
                }
            )
        }

        if (bookmarkToDelete != null) {
            AlertDialog(
                onDismissRequest = { bookmarkToDeleteState.value = null },
                title = { Text(stringResource(R.string.delete_bookmark_title)) },
                text = { Text(stringResource(R.string.delete_bookmark_confirm)) },
                confirmButton = {
                    TextButton(
                        onClick = {
                            viewModel.removeBookmark(bookmarkToDelete)
                            bookmarkToDeleteState.value = null
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                    ) { Text(stringResource(R.string.delete)) }
                },
                dismissButton = {
                    TextButton(onClick = { bookmarkToDeleteState.value = null }) { Text(stringResource(R.string.cancel)) }
                }
            )
        }
    }
}
