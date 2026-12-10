package com.example.bookiereader

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CollectionsBookmark
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Update
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.example.bookiereader.data.Book
import com.example.bookiereader.security.SecurityUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BookListScreen(
    viewModel: BookViewModel,
    onOpenBook: () -> Unit,
    onPlayAudiobook: () -> Unit,
    onLogout: () -> Unit,
    onSettings: () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val accentColor = colorScheme.primary
    
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { viewModel.importLocalBook(context, it) }
    }

    var isGridView by rememberSaveable { mutableStateOf(value = true) }
    
    var showSortMenu by rememberSaveable { mutableStateOf(value = false) }
    var showProfileMenu by rememberSaveable { mutableStateOf(value = false) }
    var bookToResetProgress by remember { mutableStateOf<Book?>(null) }

    val selectedBooks = rememberSaveable { mutableStateOf(setOf<Int>()) }
    val isSelectionMode = selectedBooks.value.isNotEmpty()

    val onToggleSelection: (Int) -> Unit = { bookId ->
        if (selectedBooks.value.contains(bookId)) {
            selectedBooks.value -= bookId
        } else {
            selectedBooks.value += bookId
        }
    }

    val sortedBooks = viewModel.filteredBooks
    val allSelected = sortedBooks.isNotEmpty() && (selectedBooks.value.size == sortedBooks.size)
    val snackbarHostState = remember { SnackbarHostState() }

    BackHandler(enabled = viewModel.selectedSeries != null) {
        viewModel.updateSelectedSeries(null)
    }

    LaunchedEffect(viewModel.errorMessage) {
        val msg = viewModel.errorMessage
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg)
            viewModel.clearError()
        }
    }

    Scaffold(
        containerColor = colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            val playingBook = viewModel.currentPlayingAudiobook
            if (playingBook != null) {
                MiniAudioPlayerBar(
                    book = playingBook,
                    viewModel = viewModel,
                    onOpenPlayer = onPlayAudiobook
                )
            }
        },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = colorScheme.background,
                    titleContentColor = colorScheme.onBackground,
                    actionIconContentColor = colorScheme.onBackground
                ),
                title = {
                    if (isSelectionMode) {
                        Text(pluralStringResource(R.plurals.selected_count, selectedBooks.value.size, selectedBooks.value.size))
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                painter = painterResource(id = R.drawable.ic_bookie_logo),
                                contentDescription = null,
                                modifier = Modifier.size(40.dp),
                                tint = Color.Unspecified
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                stringResource(R.string.app_name),
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                },
                navigationIcon = {
                    if (isSelectionMode) {
                        IconButton(onClick = { selectedBooks.value = emptySet() }) {
                            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.cancel_selection))
                        }
                    }
                },
                actions = {
                    if (isSelectionMode) {
                        IconButton(onClick = {
                            if (allSelected) {
                                selectedBooks.value = emptySet()
                            } else {
                                selectedBooks.value = sortedBooks.map { it.id }.toSet()
                            }
                        }) {
                            Icon(
                                if (allSelected) Icons.Default.RadioButtonUnchecked else Icons.Default.CheckCircle,
                                contentDescription = if (allSelected) stringResource(R.string.deselect_all) else stringResource(R.string.select_all)
                            )
                        }
                        IconButton(onClick = {
                            viewModel.deleteSelectedBooks(selectedBooks.value)
                            selectedBooks.value = emptySet()
                        }) {
                            Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.delete_selected), tint = colorScheme.error)
                        }
                    } else {
                        if (viewModel.isUpdateAvailable) {
                            IconButton(onClick = {
                                viewModel.updateUrl?.let { url ->
                                    if (SecurityUtils.isTrustedUpdateUrl(url)) {
                                        try {
                                            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, url.toUri())
                                            context.startActivity(intent)
                                        } catch (_: Exception) {}
                                    }
                                }
                            }) {
                                Icon(
                                    Icons.Default.Update,
                                    contentDescription = stringResource(R.string.update_available),
                                    tint = accentColor
                                )
                            }
                        }
                        IconButton(onClick = { 
                            launcher.launch(arrayOf(
                                "application/epub+zip",
                                "application/pdf",
                                "application/x-mobipocket-ebook",
                                "application/octet-stream"
                            ))
                        }) {
                            Icon(Icons.Default.Add, contentDescription = stringResource(R.string.import_book))
                        }
                        Box {
                            IconButton(onClick = { showProfileMenu = true }) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.AccountCircle, contentDescription = stringResource(R.string.profile))
                                    Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.more_options), modifier = Modifier.size(16.dp))
                                }
                            }
                            DropdownMenu(
                                expanded = showProfileMenu,
                                onDismissRequest = { showProfileMenu = false },
                                modifier = Modifier.background(colorScheme.surface)
                            ) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.settings), color = colorScheme.onSurface) },
                                    onClick = { 
                                        showProfileMenu = false
                                        onSettings()
                                    },
                                    leadingIcon = { Icon(Icons.Outlined.Settings, contentDescription = null, tint = colorScheme.onSurface) }
                                )
                                HorizontalDivider(color = colorScheme.onSurface.copy(alpha = 0.2f))
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.logout), color = Color.Red) },
                                    onClick = { 
                                        showProfileMenu = false
                                        onLogout()
                                    }
                                )
                            }
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
        ) {
            // Search Bar Row
            Row(
                modifier = Modifier
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                BasicTextField(
                    value = viewModel.searchQuery,
                    onValueChange = { viewModel.updateSearchQuery(it) },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .background(colorScheme.surface, RoundedCornerShape(8.dp)),
                    textStyle = TextStyle(color = colorScheme.onSurface, fontSize = 15.sp),
                    cursorBrush = SolidColor(colorScheme.onSurface),
                    singleLine = true,
                    decorationBox = { innerTextField ->
                        Row(
                            modifier = Modifier
                                .padding(horizontal = 12.dp)
                                .fillMaxSize(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                Icons.Default.Search,
                                contentDescription = null,
                                tint = colorScheme.onSurface.copy(alpha = 0.6f),
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                if (viewModel.searchQuery.isEmpty()) {
                                    Text(
                                        text = stringResource(R.string.search_placeholder),
                                        color = colorScheme.onSurface.copy(alpha = 0.6f),
                                        fontSize = 15.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                innerTextField()
                            }
                            if (viewModel.searchQuery.isNotEmpty()) {
                                IconButton(
                                    onClick = { viewModel.updateSearchQuery("") },
                                    modifier = Modifier.size(28.dp)
                                ) {
                                    Icon(
                                        Icons.Default.Close,
                                        contentDescription = stringResource(R.string.clear_search),
                                        tint = colorScheme.onSurface.copy(alpha = 0.6f),
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                )

                Spacer(modifier = Modifier.width(8.dp))
                
                // Filter/Sort Button
                Box {
                    IconButton(
                        onClick = { showSortMenu = true },
                        modifier = Modifier
                            .size(48.dp)
                            .background(colorScheme.surface, RoundedCornerShape(8.dp))
                    ) {
                        Icon(
                            Icons.Default.Tune,
                            contentDescription = stringResource(R.string.filter),
                            tint = if (viewModel.selectedFileType != null ||
                                viewModel.selectedReadingStatus != null ||
                                viewModel.selectedSeries != null ||
                                viewModel.groupBySeries
                            ) {
                                accentColor
                            } else {
                                colorScheme.onSurface.copy(alpha = 0.6f)
                            }
                        )
                    }
                    DropdownMenu(
                        expanded = showSortMenu,
                        onDismissRequest = { showSortMenu = false },
                        modifier = Modifier.background(colorScheme.surface)
                    ) {
                        Text(
                            text = stringResource(R.string.sort_by),
                            style = MaterialTheme.typography.labelSmall,
                            color = colorScheme.onSurface.copy(alpha = 0.6f),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                        mapOf(
                            "Title" to R.string.sort_by_title,
                            "Author" to R.string.sort_by_author,
                            "Series" to R.string.sort_by_series,
                            "Tag" to R.string.sort_by_tag,
                            "Type" to R.string.sort_by_type
                        ).forEach { (option, labelRes) ->
                            val label = if (option == "Type" && viewModel.sortBy == "Type") {
                                stringResource(labelRes) + if (viewModel.isTypeAscending) " ↑" else " ↓"
                            } else {
                                stringResource(labelRes)
                            }
                            DropdownMenuItem(
                                text = { Text(label, color = if (viewModel.sortBy == option) accentColor else colorScheme.onSurface) },
                                onClick = {
                                    viewModel.setSortOrder(option)
                                    showSortMenu = false
                                }
                            )
                        }
                        if (viewModel.allFileTypes.isNotEmpty()) {
                            HorizontalDivider(color = colorScheme.onSurface.copy(alpha = 0.15f))
                            Text(
                                text = stringResource(R.string.filter_by_file_type),
                                style = MaterialTheme.typography.labelSmall,
                                color = colorScheme.onSurface.copy(alpha = 0.6f),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                            val isAllTypes = viewModel.selectedFileType == null
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        stringResource(R.string.all_file_types),
                                        color = if (isAllTypes) accentColor else colorScheme.onSurface
                                    )
                                },
                                trailingIcon = if (isAllTypes) {
                                    { Icon(Icons.Default.Check, contentDescription = null, tint = accentColor, modifier = Modifier.size(18.dp)) }
                                } else null,
                                onClick = {
                                    viewModel.updateSelectedFileType(null)
                                    showSortMenu = false
                                }
                            )
                            viewModel.allFileTypes.forEach { fileType ->
                                val isSelectedType = viewModel.selectedFileType == fileType
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            fileType,
                                            color = if (isSelectedType) accentColor else colorScheme.onSurface
                                        )
                                    },
                                    trailingIcon = if (isSelectedType) {
                                        { Icon(Icons.Default.Check, contentDescription = null, tint = accentColor, modifier = Modifier.size(18.dp)) }
                                    } else null,
                                    onClick = {
                                        viewModel.updateSelectedFileType(fileType)
                                        showSortMenu = false
                                    }
                                )
                            }
                        }
                        HorizontalDivider(color = colorScheme.onSurface.copy(alpha = 0.15f))
                        Text(
                            text = stringResource(R.string.filter_by_status),
                            style = MaterialTheme.typography.labelSmall,
                            color = colorScheme.onSurface.copy(alpha = 0.6f),
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                        listOf(
                            null to R.string.all_statuses,
                            ReadingStatus.IN_PROGRESS to R.string.status_in_progress,
                            ReadingStatus.UNREAD to R.string.status_unread,
                            ReadingStatus.COMPLETED to R.string.status_completed
                        ).forEach { (status, labelRes) ->
                            val isSelectedStatus = viewModel.selectedReadingStatus == status
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        stringResource(labelRes),
                                        color = if (isSelectedStatus) accentColor else colorScheme.onSurface
                                    )
                                },
                                trailingIcon = if (isSelectedStatus) {
                                    { Icon(Icons.Default.Check, contentDescription = null, tint = accentColor, modifier = Modifier.size(18.dp)) }
                                } else null,
                                onClick = {
                                    viewModel.updateSelectedReadingStatus(status)
                                    showSortMenu = false
                                }
                            )
                        }
                        if (viewModel.allSeriesNames.isNotEmpty()) {
                            HorizontalDivider(color = colorScheme.onSurface.copy(alpha = 0.15f))
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        stringResource(R.string.group_by_series_menu),
                                        color = if (viewModel.groupBySeries) accentColor else colorScheme.onSurface
                                    )
                                },
                                trailingIcon = if (viewModel.groupBySeries) {
                                    { Icon(Icons.Default.Check, contentDescription = null, tint = accentColor, modifier = Modifier.size(18.dp)) }
                                } else null,
                                onClick = {
                                    viewModel.updateGroupBySeries(!viewModel.groupBySeries)
                                    showSortMenu = false
                                }
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.width(8.dp))
                
                // Grid/List Toggle Button
                IconButton(
                    onClick = { isGridView = !isGridView },
                    modifier = Modifier
                        .size(48.dp)
                        .background(colorScheme.surface, RoundedCornerShape(8.dp))
                ) {
                    Icon(
                        if (isGridView) Icons.AutoMirrored.Filled.List else Icons.Default.GridView,
                        contentDescription = stringResource(R.string.toggle_view), 
                        tint = colorScheme.onSurface.copy(alpha = 0.6f)
                    )
                }
            }

            // Downloaded & Tag Filter Chips
            val tags = listOf(stringResource(R.string.all_tags)) + viewModel.allTags
            androidx.compose.foundation.lazy.LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.padding(bottom = 8.dp)
            ) {
                item {
                    FilterChip(
                        selected = viewModel.filterDownloadedOnly,
                        onClick = { viewModel.filterDownloadedOnly = !viewModel.filterDownloadedOnly },
                        label = { Text(stringResource(R.string.filter_downloaded)) },
                        leadingIcon = {
                            Icon(
                                Icons.Default.Check,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        },
                        colors = FilterChipDefaults.filterChipColors(
                            containerColor = colorScheme.surface,
                            labelColor = colorScheme.onSurface.copy(alpha = 0.6f),
                            iconColor = colorScheme.onSurface.copy(alpha = 0.6f),
                            selectedContainerColor = accentColor.copy(alpha = 0.2f),
                            selectedLabelColor = accentColor,
                            selectedLeadingIconColor = accentColor
                        ),
                        border = null
                    )
                }

                if (viewModel.allSeriesNames.isNotEmpty()) {
                    item {
                        FilterChip(
                            selected = viewModel.groupBySeries,
                            onClick = { viewModel.updateGroupBySeries(!viewModel.groupBySeries) },
                            label = { Text(stringResource(R.string.group_by_series)) },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.CollectionsBookmark,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = colorScheme.surface,
                                labelColor = colorScheme.onSurface.copy(alpha = 0.6f),
                                iconColor = colorScheme.onSurface.copy(alpha = 0.6f),
                                selectedContainerColor = accentColor.copy(alpha = 0.2f),
                                selectedLabelColor = accentColor,
                                selectedLeadingIconColor = accentColor
                            ),
                            border = null
                        )
                    }
                }

                val activeSeries = viewModel.selectedSeries
                if (activeSeries != null) {
                    item {
                        FilterChip(
                            selected = true,
                            onClick = { viewModel.updateSelectedSeries(null) },
                            label = { Text(activeSeries) },
                            trailingIcon = {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = stringResource(R.string.clear_series_filter),
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = accentColor.copy(alpha = 0.2f),
                                selectedLabelColor = accentColor,
                                selectedTrailingIconColor = accentColor
                            ),
                            border = null
                        )
                    }
                }

                val activeFileType = viewModel.selectedFileType
                if (activeFileType != null) {
                    item {
                        FilterChip(
                            selected = true,
                            onClick = { viewModel.updateSelectedFileType(null) },
                            label = { Text(activeFileType) },
                            trailingIcon = {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = stringResource(R.string.clear_file_type_filter),
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = accentColor.copy(alpha = 0.2f),
                                selectedLabelColor = accentColor,
                                selectedTrailingIconColor = accentColor
                            ),
                            border = null
                        )
                    }
                }

                val activeStatus = viewModel.selectedReadingStatus
                if (activeStatus != null) {
                    val statusLabelRes = when (activeStatus) {
                        ReadingStatus.IN_PROGRESS -> R.string.status_in_progress
                        ReadingStatus.UNREAD -> R.string.status_unread
                        ReadingStatus.COMPLETED -> R.string.status_completed
                    }
                    item {
                        FilterChip(
                            selected = true,
                            onClick = { viewModel.updateSelectedReadingStatus(null) },
                            label = { Text(stringResource(statusLabelRes)) },
                            trailingIcon = {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = stringResource(R.string.clear_status_filter),
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = accentColor.copy(alpha = 0.2f),
                                selectedLabelColor = accentColor,
                                selectedTrailingIconColor = accentColor
                            ),
                            border = null
                        )
                    }
                }

                if (tags.size > 1) {
                    items(tags) { tag ->
                        val isAll = tag == stringResource(R.string.all_tags)
                        FilterChip(
                            selected = (isAll && viewModel.selectedTag == null) || (tag == viewModel.selectedTag),
                            onClick = { viewModel.updateSelectedTag(if (isAll) "All" else tag) },
                            label = { Text(tag) },
                            colors = FilterChipDefaults.filterChipColors(
                                containerColor = colorScheme.surface,
                                labelColor = colorScheme.onSurface.copy(alpha = 0.6f),
                                selectedContainerColor = accentColor.copy(alpha = 0.2f),
                                selectedLabelColor = accentColor
                            ),
                            border = null
                        )
                    }
                }
            }

            val activeSeriesHeader = viewModel.selectedSeries
            if (activeSeriesHeader != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = { viewModel.updateSelectedSeries(null) }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                            tint = colorScheme.onBackground
                        )
                    }
                    Text(
                        text = activeSeriesHeader,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    val countText = if (sortedBooks.size == 1) {
                        stringResource(R.string.series_book_count_singular)
                    } else {
                        stringResource(R.string.series_book_count, sortedBooks.size)
                    }
                    Text(
                        text = countText,
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onBackground.copy(alpha = 0.65f),
                        modifier = Modifier.padding(end = 12.dp)
                    )
                }
            }

            val pullToRefreshState = rememberPullToRefreshState()
            
            PullToRefreshBox(
                state = pullToRefreshState,
                isRefreshing = viewModel.isLoading,
                onRefresh = { viewModel.refreshBooks() },
                modifier = Modifier.fillMaxSize()
            ) {
                if (sortedBooks.isEmpty() && !viewModel.isLoading) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(stringResource(R.string.no_books_found), color = colorScheme.onSurface.copy(alpha = 0.6f))
                    }
                } else {
                    val continueBooks = viewModel.continueReadingBooks
                    val showContinueSection = !isSelectionMode &&
                        viewModel.searchQuery.isBlank() &&
                        viewModel.selectedTag == null &&
                        viewModel.selectedFileType == null &&
                        viewModel.selectedReadingStatus == null &&
                        viewModel.selectedSeries == null &&
                        !viewModel.filterDownloadedOnly &&
                        continueBooks.isNotEmpty()
                    val isSeriesGroupedView = viewModel.groupBySeries && viewModel.selectedSeries == null

                    if (isGridView) {
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(minSize = 160.dp),
                            contentPadding = PaddingValues(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            if (showContinueSection) {
                                item(key = "continue_reading", span = { GridItemSpan(maxLineSpan) }) {
                                    ContinueReadingSection(
                                        books = continueBooks,
                                        viewModel = viewModel,
                                        onOpenBook = onOpenBook,
                                        onPlayAudiobook = onPlayAudiobook,
                                        onResetProgress = { bookToResetProgress = it }
                                    )
                                }
                            }
                            if (isSeriesGroupedView) {
                                val (seriesGroups, standaloneBooks) = viewModel.groupedFilteredBooks
                                items(seriesGroups, key = { "series_${it.name.lowercase()}" }) { group ->
                                    SeriesGridCard(
                                        group = group,
                                        viewModel = viewModel,
                                        onClick = { viewModel.updateSelectedSeries(group.name) }
                                    )
                                }
                                if (standaloneBooks.isNotEmpty() && seriesGroups.isNotEmpty()) {
                                    item(key = "standalone_header", span = { GridItemSpan(maxLineSpan) }) {
                                        Text(
                                            text = stringResource(R.string.standalone_books),
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = colorScheme.onBackground,
                                            modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                                        )
                                    }
                                }
                                items(standaloneBooks, key = { "book_${it.id}" }) { book ->
                                    BookGridItem(
                                        book = book,
                                        viewModel = viewModel,
                                        onOpenBook = onOpenBook,
                                        onPlayAudiobook = onPlayAudiobook,
                                        isSelected = selectedBooks.value.contains(book.id),
                                        isSelectionMode = isSelectionMode,
                                        onToggleSelection = { onToggleSelection(book.id) }
                                    )
                                }
                            } else {
                                items(sortedBooks, key = { "book_${it.id}" }) { book ->
                                    BookGridItem(
                                        book = book,
                                        viewModel = viewModel,
                                        onOpenBook = onOpenBook,
                                        onPlayAudiobook = onPlayAudiobook,
                                        isSelected = selectedBooks.value.contains(book.id),
                                        isSelectionMode = isSelectionMode,
                                        onToggleSelection = { onToggleSelection(book.id) }
                                    )
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxSize()
                        ) {
                            if (showContinueSection) {
                                item(key = "continue_reading") {
                                    ContinueReadingSection(
                                        books = continueBooks,
                                        viewModel = viewModel,
                                        onOpenBook = onOpenBook,
                                        onPlayAudiobook = onPlayAudiobook,
                                        onResetProgress = { bookToResetProgress = it }
                                    )
                                }
                            }
                            if (isSeriesGroupedView) {
                                val (seriesGroups, standaloneBooks) = viewModel.groupedFilteredBooks
                                items(seriesGroups, key = { "series_${it.name.lowercase()}" }) { group ->
                                    SeriesListItem(
                                        group = group,
                                        viewModel = viewModel,
                                        onClick = { viewModel.updateSelectedSeries(group.name) }
                                    )
                                }
                                if (standaloneBooks.isNotEmpty() && seriesGroups.isNotEmpty()) {
                                    item(key = "standalone_header") {
                                        Text(
                                            text = stringResource(R.string.standalone_books),
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = colorScheme.onBackground,
                                            modifier = Modifier.padding(top = 8.dp, bottom = 2.dp)
                                        )
                                    }
                                }
                                items(standaloneBooks, key = { "book_${it.id}" }) { book ->
                                    BookListItem(
                                        book = book,
                                        viewModel = viewModel,
                                        onOpenBook = onOpenBook,
                                        onPlayAudiobook = onPlayAudiobook,
                                        isSelected = selectedBooks.value.contains(book.id),
                                        isSelectionMode = isSelectionMode,
                                        onToggleSelection = { onToggleSelection(book.id) }
                                    )
                                }
                            } else {
                                items(sortedBooks, key = { "book_${it.id}" }) { book ->
                                    BookListItem(
                                        book = book,
                                        viewModel = viewModel,
                                        onOpenBook = onOpenBook,
                                        onPlayAudiobook = onPlayAudiobook,
                                        isSelected = selectedBooks.value.contains(book.id),
                                        isSelectionMode = isSelectionMode,
                                        onToggleSelection = { onToggleSelection(book.id) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val resetTarget = bookToResetProgress
    if (resetTarget != null) {
        AlertDialog(
            onDismissRequest = { bookToResetProgress = null },
            title = { Text(stringResource(R.string.reset_progress_title)) },
            text = { Text(stringResource(R.string.reset_progress_confirm, resetTarget.title)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.resetBookProgress(resetTarget)
                        bookToResetProgress = null
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = colorScheme.error)
                ) { Text(stringResource(R.string.reset)) }
            },
            dismissButton = {
                TextButton(onClick = { bookToResetProgress = null }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }
}

@Composable
fun BookGridItem(
    book: Book,
    viewModel: BookViewModel,
    onOpenBook: () -> Unit,
    onPlayAudiobook: () -> Unit,
    isSelected: Boolean,
    isSelectionMode: Boolean,
    onToggleSelection: () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val accentColor = colorScheme.primary
    var showMenu by remember { mutableStateOf(false) }
    
    val application = LocalContext.current.applicationContext as BookieReaderApplication
    val imageLoader = application.imageLoader
    
    // Check if downloaded locally
    val isDownloaded = viewModel.isBookDownloaded(book.id)
    val isDownloading = viewModel.downloadingBookIds[book.id] == true
    val localCover = if (isDownloaded) viewModel.getLocalBookCover(book.id) else null

    // If local cover exists, use it; otherwise use network coverUrl
    val coverModel = localCover ?: (viewModel.baseUrl + "books/" + book.id + "/cover" + 
        if (viewModel.sessionCacheBuster.isNotEmpty()) "?v=${viewModel.sessionCacheBuster}" else "")
    
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (isSelected) accentColor.copy(alpha = 0.2f) else colorScheme.surface)
            .combinedClickable(
                onClick = {
                    if (isSelectionMode) {
                        onToggleSelection()
                    } else {
                        if (book.isAudiobook) {
                            if (viewModel.currentPlayingAudiobook?.id != book.id) {
                                viewModel.playAudiobook(context, book)
                            }
                            onPlayAudiobook()
                        } else {
                            viewModel.downloadAndOpenBook(context, book, onOpenBook)
                        }
                    }
                },
                onLongClick = {
                    if (!isSelectionMode) {
                        onToggleSelection()
                    }
                }
            )
    ) {
        Box {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(coverModel)
                    .crossfade(true)
                    .build(),
                imageLoader = imageLoader,
                contentDescription = book.title,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.7f)
                    .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)),
                contentScale = ContentScale.Crop
            )

            // Badges at bottom of cover
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (isDownloaded) {
                    Box(
                        modifier = Modifier
                            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                            .padding(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = stringResource(R.string.downloaded),
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                if (book.isAudiobook) {
                    Box(
                        modifier = Modifier
                            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                            .padding(4.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Headphones,
                            contentDescription = "Audiobook",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            if (isDownloading) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(Color.Black.copy(alpha = 0.5f)),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(32.dp),
                        color = Color.White,
                        strokeWidth = 3.dp
                    )
                }
            }
            
            if (isSelectionMode) {
                if (isSelected) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .background(accentColor.copy(alpha = 0.3f))
                    )
                }
                IconButton(
                    onClick = onToggleSelection,
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp)
                ) {
                    Icon(
                        if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                        contentDescription = null,
                        tint = if (isSelected) accentColor else Color.White.copy(alpha = 0.7f),
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            if (!isSelectionMode) {
                Box(modifier = Modifier.align(Alignment.TopStart)) {
                    IconButton(
                        onClick = { showMenu = true },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(Icons.Default.MoreVert, contentDescription = null, tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                    DropdownMenu(
                        expanded = showMenu,
                        onDismissRequest = { showMenu = false },
                        modifier = Modifier.background(colorScheme.surface)
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.select), color = colorScheme.onSurface) },
                            onClick = {
                                showMenu = false
                                onToggleSelection()
                            }
                        )
                        if (book.id > 0) {
                            if (isDownloaded) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.delete_download), color = colorScheme.onSurface) },
                                    onClick = {
                                        showMenu = false
                                        viewModel.removeBookDownload(book)
                                    }
                                )
                            } else {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.download), color = colorScheme.onSurface) },
                                    enabled = !isDownloading,
                                    onClick = {
                                        showMenu = false
                                        viewModel.downloadBookForOffline(book)
                                    }
                                )
                            }
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.delete), color = Color.Red) },
                            onClick = {
                                showMenu = false
                                viewModel.deleteBook(book)
                            }
                        )
                    }
                }
            }
        }
        
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = book.title,
                style = MaterialTheme.typography.bodyMedium,
                color = colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            val subtitle = if (book.series != null) {
                stringResource(
                    R.string.book_of_series, 
                    book.seriesOrder?.let { if (it % 1 == 0.0) it.toInt() else it } ?: "?", 
                    book.series
                )
            } else {
                book.author ?: stringResource(R.string.unknown_author)
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colorScheme.onSurface.copy(alpha = 0.6f),
                minLines = 1,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
            ) {
                if (book.progress != null && book.progress > 0f) {
                    LinearProgressIndicator(
                        progress = { book.progress },
                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(2.dp)),
                        color = accentColor,
                        trackColor = accentColor.copy(alpha = 0.2f)
                    )
                }
            }
        }
    }
}

@Composable
fun BookListItem(
    book: Book,
    viewModel: BookViewModel,
    onOpenBook: () -> Unit,
    onPlayAudiobook: () -> Unit,
    isSelected: Boolean,
    isSelectionMode: Boolean,
    onToggleSelection: () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val accentColor = colorScheme.primary
    var showMenu by remember { mutableStateOf(false) }

    val isDownloaded = viewModel.isBookDownloaded(book.id)
    val isDownloading = viewModel.downloadingBookIds[book.id] == true
    val localCover = if (isDownloaded) viewModel.getLocalBookCover(book.id) else null

    val application = LocalContext.current.applicationContext as BookieReaderApplication
    val imageLoader = application.imageLoader
    
    val coverModel = localCover ?: (viewModel.baseUrl + "books/" + book.id + "/cover" + 
        if (viewModel.sessionCacheBuster.isNotEmpty()) "?v=${viewModel.sessionCacheBuster}" else "")
    
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (isSelected) accentColor.copy(alpha = 0.2f) else colorScheme.surface)
            .combinedClickable(
                onClick = {
                    if (isSelectionMode) {
                        onToggleSelection()
                    } else {
                        if (book.isAudiobook) {
                            if (viewModel.currentPlayingAudiobook?.id != book.id) {
                                viewModel.playAudiobook(context, book)
                            }
                            onPlayAudiobook()
                        } else {
                            viewModel.downloadAndOpenBook(context, book, onOpenBook)
                        }
                    }
                },
                onLongClick = {
                    if (!isSelectionMode) {
                        onToggleSelection()
                    }
                }
            )
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(contentAlignment = Alignment.Center) {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(coverModel)
                    .crossfade(true)
                    .build(),
                imageLoader = imageLoader,
                contentDescription = null,
                modifier = Modifier
                    .size(60.dp, 80.dp)
                    .clip(RoundedCornerShape(4.dp)),
                contentScale = ContentScale.Crop
            )

            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                if (isDownloaded) {
                    Box(
                        modifier = Modifier
                            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                            .padding(2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Check,
                            contentDescription = stringResource(R.string.downloaded),
                            tint = Color.White,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }
                if (book.isAudiobook) {
                    Box(
                        modifier = Modifier
                            .background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                            .padding(2.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Headphones,
                            contentDescription = "Audiobook",
                            tint = Color.White,
                            modifier = Modifier.size(12.dp)
                        )
                    }
                }
            }

            if (isDownloading) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .background(Color.Black.copy(alpha = 0.5f)),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        color = Color.White,
                        strokeWidth = 2.dp
                    )
                }
            }

            if (isSelectionMode) {
                IconButton(onClick = onToggleSelection) {
                    Icon(
                        if (isSelected) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                        contentDescription = null,
                        tint = if (isSelected) accentColor else Color.White.copy(alpha = 0.7f),
                        modifier = Modifier.size(28.dp)
                    )
                }
            }
        }
        
        Spacer(modifier = Modifier.width(16.dp))
        
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = book.title,
                style = MaterialTheme.typography.bodyMedium,
                color = colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val subtitle = if (book.series != null) {
                stringResource(
                    R.string.book_of_series, 
                    book.seriesOrder?.let { if (it % 1 == 0.0) it.toInt() else it } ?: "?", 
                    book.series
                )
            } else {
                book.author ?: stringResource(R.string.unknown_author)
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colorScheme.onSurface.copy(alpha = 0.6f),
                maxLines = 1
            )
            Text(
                text = book.format.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = accentColor
            )

            if (book.progress != null && book.progress > 0f) {
                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { book.progress },
                    modifier = Modifier.fillMaxWidth(),
                    color = accentColor,
                    trackColor = accentColor.copy(alpha = 0.2f)
                )
            }
        }
        
        Box {
            IconButton(onClick = { showMenu = true }) {
                Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.more_options), tint = colorScheme.onSurface.copy(alpha = 0.6f))
            }
            DropdownMenu(
                expanded = showMenu,
                onDismissRequest = { showMenu = false },
                modifier = Modifier.background(colorScheme.surface)
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.select), color = colorScheme.onSurface) },
                    onClick = {
                        showMenu = false
                        onToggleSelection()
                    }
                )
                if (book.id > 0) {
                    if (isDownloaded) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.delete_download), color = colorScheme.onSurface) },
                            onClick = {
                                showMenu = false
                                viewModel.removeBookDownload(book)
                            }
                        )
                    } else {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.download), color = colorScheme.onSurface) },
                            enabled = !isDownloading,
                            onClick = {
                                showMenu = false
                                viewModel.downloadBookForOffline(book)
                            }
                        )
                    }
                }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.delete), color = Color.Red) },
                    onClick = {
                        showMenu = false
                        viewModel.deleteBook(book)
                    }
                )
            }
        }
    }
}

@Composable
fun MiniAudioPlayerBar(
    book: Book,
    viewModel: BookViewModel,
    onOpenPlayer: () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val application = context.applicationContext as BookieReaderApplication
    val imageLoader = application.imageLoader

    val isDownloaded = viewModel.isBookDownloaded(book.id)
    val localCover = if (isDownloaded) viewModel.getLocalBookCover(book.id) else null
    val coverModel: Any = localCover ?: (viewModel.baseUrl + "books/" + book.id + "/cover" +
        if (viewModel.sessionCacheBuster.isNotEmpty()) "?v=${viewModel.sessionCacheBuster}" else "")

    val progress = if (viewModel.audioDuration > 0) {
        (viewModel.audioPosition.toFloat() / viewModel.audioDuration.toFloat()).coerceIn(0f, 1f)
    } else 0f

    val subtitle = viewModel.audioChapters.getOrNull(viewModel.currentAudioChapterIndex)?.title
        ?: book.author
        ?: stringResource(R.string.unknown_author)

    Surface(
        color = colorScheme.surface,
        tonalElevation = 4.dp,
        shadowElevation = 8.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
        ) {
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp),
                color = colorScheme.primary,
                trackColor = colorScheme.primary.copy(alpha = 0.2f)
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenPlayer)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AsyncImage(
                    model = ImageRequest.Builder(context)
                        .data(coverModel)
                        .crossfade(true)
                        .build(),
                    imageLoader = imageLoader,
                    contentDescription = book.title,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(6.dp)),
                    contentScale = ContentScale.Crop
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = book.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = colorScheme.onSurface
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = colorScheme.onSurface.copy(alpha = 0.6f)
                    )
                    if (viewModel.isSleepTimerActive) {
                        val timerText = if (viewModel.sleepTimerEndOfChapter) {
                            stringResource(R.string.sleep_timer_chapter_short)
                        } else {
                            BookViewModel.formatSleepTimer(viewModel.sleepTimerRemainingSeconds, false)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Bedtime,
                                contentDescription = stringResource(R.string.sleep_timer),
                                tint = colorScheme.primary,
                                modifier = Modifier.size(12.dp)
                            )
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(
                                text = timerText,
                                style = MaterialTheme.typography.labelSmall,
                                color = colorScheme.primary
                            )
                        }
                    }
                }
                IconButton(onClick = { viewModel.skipAudiobookBackward() }) {
                    Icon(
                        imageVector = Icons.Default.FastRewind,
                        contentDescription = stringResource(R.string.skip_backward),
                        tint = colorScheme.onSurface
                    )
                }
                IconButton(onClick = { viewModel.toggleAudiobookPlayback(context, book) }) {
                    if (viewModel.isAudioLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp
                        )
                    } else {
                        Icon(
                            imageVector = if (viewModel.isAudioPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (viewModel.isAudioPlaying) stringResource(R.string.pause) else stringResource(R.string.play),
                            tint = colorScheme.primary
                        )
                    }
                }
                IconButton(onClick = { viewModel.stopAudiobookPlayback() }) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.stop),
                        tint = colorScheme.onSurface.copy(alpha = 0.7f)
                    )
                }
            }
        }
    }
}

@Composable
fun ContinueReadingSection(
    books: List<Book>,
    viewModel: BookViewModel,
    onOpenBook: () -> Unit,
    onPlayAudiobook: () -> Unit,
    onResetProgress: (Book) -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    Column(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Text(
            text = stringResource(R.string.continue_reading),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = colorScheme.onBackground,
            modifier = Modifier.padding(bottom = 8.dp)
        )
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(books, key = { it.id }) { book ->
                ContinueReadingCard(
                    book = book,
                    viewModel = viewModel,
                    onOpenBook = onOpenBook,
                    onPlayAudiobook = onPlayAudiobook,
                    onResetProgress = onResetProgress
                )
            }
        }
    }
}

@Composable
fun ContinueReadingCard(
    book: Book,
    viewModel: BookViewModel,
    onOpenBook: () -> Unit,
    onPlayAudiobook: () -> Unit,
    onResetProgress: (Book) -> Unit
) {
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val accentColor = colorScheme.primary
    val application = context.applicationContext as BookieReaderApplication
    val imageLoader = application.imageLoader

    val isDownloaded = viewModel.isBookDownloaded(book.id)
    val localCover = if (isDownloaded) viewModel.getLocalBookCover(book.id) else null
    val coverModel: Any = localCover ?: (viewModel.baseUrl + "books/" + book.id + "/cover" +
        if (viewModel.sessionCacheBuster.isNotEmpty()) "?v=${viewModel.sessionCacheBuster}" else "")
    val progress = (book.progress ?: 0f).coerceIn(0f, 1f)

    Row(
        modifier = Modifier
            .width(220.dp)
            .height(94.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(colorScheme.surface)
            .combinedClickable(
                onClick = {
                    if (book.isAudiobook) {
                        if (viewModel.currentPlayingAudiobook?.id != book.id) {
                            viewModel.playAudiobook(context, book)
                        }
                        onPlayAudiobook()
                    } else {
                        viewModel.downloadAndOpenBook(context, book, onOpenBook)
                    }
                },
                onLongClick = { onResetProgress(book) }
            )
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(coverModel)
                    .crossfade(true)
                    .build(),
                imageLoader = imageLoader,
                contentDescription = book.title,
                modifier = Modifier
                    .size(52.dp, 74.dp)
                    .clip(RoundedCornerShape(6.dp)),
                contentScale = ContentScale.Crop
            )
            if (book.isAudiobook) {
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(3.dp)
                        .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(4.dp))
                        .padding(2.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Headphones,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(12.dp)
                    )
                }
            }
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = book.title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = colorScheme.onSurface,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "${(progress * 100).toInt()}%",
                style = MaterialTheme.typography.labelSmall,
                color = accentColor
            )
            Spacer(modifier = Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                color = accentColor,
                trackColor = accentColor.copy(alpha = 0.2f)
            )
        }
    }
}

@Composable
fun SeriesGridCard(
    group: SeriesGroup,
    viewModel: BookViewModel,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val accentColor = colorScheme.primary
    val application = context.applicationContext as BookieReaderApplication
    val imageLoader = application.imageLoader

    val leadBook = group.books.first()
    val isDownloaded = viewModel.isBookDownloaded(leadBook.id)
    val localCover = if (isDownloaded) viewModel.getLocalBookCover(leadBook.id) else null
    val coverModel: Any = localCover ?: (viewModel.baseUrl + "books/" + leadBook.id + "/cover" +
        if (viewModel.sessionCacheBuster.isNotEmpty()) "?v=${viewModel.sessionCacheBuster}" else "")

    val completedCount = group.books.count { BookViewModel.readingStatusOf(it) == ReadingStatus.COMPLETED }
    val avgProgress = if (group.books.isNotEmpty()) {
        (group.books.sumOf { (it.progress ?: 0f).coerceIn(0f, 1f).toDouble() } / group.books.size).toFloat()
    } else 0f

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colorScheme.surface)
            .clickable(onClick = onClick)
    ) {
        Box {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(coverModel)
                    .crossfade(true)
                    .build(),
                imageLoader = imageLoader,
                contentDescription = group.name,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(0.7f)
                    .clip(RoundedCornerShape(topStart = 8.dp, topEnd = 8.dp)),
                contentScale = ContentScale.Crop
            )
            Row(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(8.dp)
                    .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(6.dp))
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.CollectionsBookmark,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(14.dp)
                )
                Text(
                    text = "${group.books.size}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
        }
        Column(modifier = Modifier.padding(12.dp)) {
            Text(
                text = group.name,
                style = MaterialTheme.typography.bodyMedium,
                color = colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(4.dp))
            val subtitle = if (completedCount > 0) {
                stringResource(R.string.series_progress_summary, completedCount, group.books.size)
            } else if (group.books.size == 1) {
                stringResource(R.string.series_book_count_singular)
            } else {
                stringResource(R.string.series_book_count, group.books.size)
            }
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = colorScheme.onSurface.copy(alpha = 0.6f),
                minLines = 1,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
            ) {
                if (avgProgress > 0f) {
                    LinearProgressIndicator(
                        progress = { avgProgress },
                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(2.dp)),
                        color = accentColor,
                        trackColor = accentColor.copy(alpha = 0.2f)
                    )
                }
            }
        }
    }
}

@Composable
fun SeriesListItem(
    group: SeriesGroup,
    viewModel: BookViewModel,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val accentColor = colorScheme.primary
    val application = context.applicationContext as BookieReaderApplication
    val imageLoader = application.imageLoader

    val leadBook = group.books.first()
    val isDownloaded = viewModel.isBookDownloaded(leadBook.id)
    val localCover = if (isDownloaded) viewModel.getLocalBookCover(leadBook.id) else null
    val coverModel: Any = localCover ?: (viewModel.baseUrl + "books/" + leadBook.id + "/cover" +
        if (viewModel.sessionCacheBuster.isNotEmpty()) "?v=${viewModel.sessionCacheBuster}" else "")

    val completedCount = group.books.count { BookViewModel.readingStatusOf(it) == ReadingStatus.COMPLETED }
    val avgProgress = if (group.books.isNotEmpty()) {
        (group.books.sumOf { (it.progress ?: 0f).coerceIn(0f, 1f).toDouble() } / group.books.size).toFloat()
    } else 0f

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(colorScheme.surface)
            .clickable(onClick = onClick)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box {
            AsyncImage(
                model = ImageRequest.Builder(context)
                    .data(coverModel)
                    .crossfade(true)
                    .build(),
                imageLoader = imageLoader,
                contentDescription = group.name,
                modifier = Modifier
                    .size(52.dp, 74.dp)
                    .clip(RoundedCornerShape(4.dp)),
                contentScale = ContentScale.Crop
            )
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(2.dp)
                    .background(Color.Black.copy(alpha = 0.72f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 4.dp, vertical = 2.dp)
            ) {
                Text(
                    text = "${group.books.size}",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
        }
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = group.name,
                style = MaterialTheme.typography.bodyMedium,
                color = colorScheme.onSurface,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val countText = if (group.books.size == 1) {
                stringResource(R.string.series_book_count_singular)
            } else {
                stringResource(R.string.series_book_count, group.books.size)
            }
            val summaryText = if (completedCount > 0) {
                "$countText · ${stringResource(R.string.series_progress_summary, completedCount, group.books.size)}"
            } else {
                countText
            }
            Text(
                text = summaryText,
                style = MaterialTheme.typography.bodySmall,
                color = colorScheme.onSurface.copy(alpha = 0.65f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (avgProgress > 0f) {
                Spacer(modifier = Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { avgProgress },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                    color = accentColor,
                    trackColor = accentColor.copy(alpha = 0.2f)
                )
            }
        }
        Icon(
            imageVector = Icons.Default.CollectionsBookmark,
            contentDescription = null,
            tint = accentColor,
            modifier = Modifier.padding(horizontal = 8.dp).size(20.dp)
        )
    }
}
