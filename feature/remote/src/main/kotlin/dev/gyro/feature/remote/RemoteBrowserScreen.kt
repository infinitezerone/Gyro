package dev.gyro.feature.remote

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsIgnoringVisibility
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import dev.gyro.core.designsystem.component.control.rememberViewModeMotionSpecs
import dev.gyro.core.designsystem.component.control.viewModeSharedContentTransform
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import coil3.ImageLoader
import coil3.compose.rememberAsyncImagePainter
import coil3.request.ImageRequest
import coil3.request.crossfade
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.component.chrome.LocalSnackbarHostState
import dev.gyro.core.designsystem.component.chrome.showTransient
import dev.gyro.core.designsystem.component.platform.rememberNotificationPermissionRequester
import dev.gyro.core.data.thumbnail.ContentThumbnailFetcher
import dev.gyro.core.data.thumbnail.RemoteThumbnailLoader
import dev.gyro.core.ui.PortraitAwareThumbnailImage
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.media.FavoriteFolderOption
import dev.gyro.core.designsystem.component.media.FavoriteTargetPickerSheet
import dev.gyro.core.designsystem.component.chrome.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.control.GyroButton
import dev.gyro.core.designsystem.component.control.GyroButtonStyle
import dev.gyro.core.designsystem.component.overlay.GyroConfirmDialog
import dev.gyro.core.designsystem.component.chrome.GyroEmptyState
import dev.gyro.core.designsystem.component.chrome.GyroErrorState
import dev.gyro.core.designsystem.component.chrome.GyroFloatingMenuItem
import dev.gyro.core.designsystem.component.chrome.GyroFloatingMenuViewOption
import dev.gyro.core.designsystem.component.chrome.GyroFloatingMenuViewToggleRow
import dev.gyro.core.designsystem.component.chrome.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.chrome.GyroFloatingSearchTopBar
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.chrome.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.component.media.GyroFolderIcon
import dev.gyro.core.designsystem.component.chrome.GyroLoadingState
import dev.gyro.core.designsystem.component.overlay.GyroMediaDetailsDialog
import dev.gyro.core.designsystem.component.control.GyroSearchBar
import dev.gyro.core.designsystem.component.chrome.GyroSortFieldOption
import dev.gyro.core.designsystem.component.chrome.GyroSortMenu
import dev.gyro.core.designsystem.component.chrome.GyroTopBarMode
import dev.gyro.core.designsystem.component.media.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.media.MediaActionItem
import dev.gyro.core.designsystem.component.overlay.MediaDetailRow
import dev.gyro.core.designsystem.component.overlay.MediaDetailSection
import dev.gyro.core.designsystem.component.media.MediaFolderGridCard
import dev.gyro.core.designsystem.component.media.MediaFolderRow
import dev.gyro.core.designsystem.component.media.MediaItemCard
import dev.gyro.core.designsystem.component.media.MediaItemGridCard
import dev.gyro.core.designsystem.component.control.expressivePress
import dev.gyro.core.designsystem.component.overlay.formatMediaDateTime
import dev.gyro.core.designsystem.component.media.localizedMessage
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.RemoteError
import dev.gyro.core.model.RemoteFileEntry
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.RemoteUri
import dev.gyro.core.model.SubtitleFileTypes
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.ui.buildStreamDetailSections
import dev.gyro.core.ui.rememberLocalMediaStreamInfo
import java.io.File
import java.util.Locale
import kotlinx.coroutines.launch

/**
 * 远程来源目录浏览页：与首页同一套骨架（[GyroFloatingPageScaffold] + [MediaFolderRow] /
 * [MediaItemCard]），顶栏与首页文件夹详情一致（返回=上一级、当前目录名 + 数量徽标）。
 * 支持横向路径面包屑快捷跳转、目录/视频「加入合集」快捷方式、以及结构化错误提示。
 */
@OptIn(ExperimentalLayoutApi::class)
/** 距离列表末尾还剩几项时开始预取下一页。 */
private const val LOAD_MORE_PREFETCH = 8

@Composable
fun RemoteBrowserScreen(
    onBack: () -> Unit,
    onPlayVideo: (item: VideoMediaItem, currentList: List<VideoMediaItem>) -> Unit,
    modifier: Modifier = Modifier,
    onEditSource: ((String) -> Unit)? = null,
    onOpenDownloads: (() -> Unit)? = null,
    viewModel: RemoteBrowserViewModel,
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val favoriteFolders by viewModel.favoriteFolders.collectAsStateWithLifecycle()
    val viewMode by viewModel.viewMode.collectAsStateWithLifecycle()
    val gridState = rememberLazyGridState()
    val listState = rememberLazyGridState()
    val activeGridState = if (viewMode == RemoteViewMode.GRID) gridState else listState
    val snackbarHostState = LocalSnackbarHostState.current
    val keyboardController = LocalSoftwareKeyboardController.current

    var actionTargetEntry by remember { mutableStateOf<RemoteFileEntry?>(null) }
    var detailTargetEntry by remember { mutableStateOf<RemoteFileEntry?>(null) }
    var favoriteRequest by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pendingBatchDownload by remember { mutableStateOf<Pair<List<RemoteFileEntry>, Int>?>(null) }
    val downloadQueuedMessage = stringResource(R.string.download_queued_message)
    val viewDownloadsShort = stringResource(R.string.downloads_action_view_short)
    val allSkippedMessage = stringResource(R.string.downloads_batch_all_skipped)
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val notificationPermissionRequester = rememberNotificationPermissionRequester()

    LaunchedEffect(activeGridState.isScrollInProgress, state.isSearching) {
        if (activeGridState.isScrollInProgress && state.isSearching) {
            keyboardController?.hide()
        }
    }

    LaunchedEffect(viewModel, onOpenDownloads) {
        viewModel.events.collect { event ->
            when (event) {
                RemoteBrowserEvent.SourceDeleted -> onBack()
                RemoteBrowserEvent.DownloadQueued -> {
                    notificationPermissionRequester.requestIfNeeded()
                    val result = snackbarHostState.showTransient(
                        message = downloadQueuedMessage,
                        actionLabel = if (onOpenDownloads != null) viewDownloadsShort else null,
                    )
                    if (result == SnackbarResult.ActionPerformed) onOpenDownloads?.invoke()
                }
                is RemoteBrowserEvent.BatchDownloadQueued -> {
                    notificationPermissionRequester.requestIfNeeded()
                    val msg = if (event.count == 1) {
                        downloadQueuedMessage
                    } else {
                        resources.getString(R.string.downloads_batch_queued_fmt, event.count)
                    }
                    val result = snackbarHostState.showTransient(
                        message = msg,
                        actionLabel = if (onOpenDownloads != null) viewDownloadsShort else null,
                    )
                    if (result == SnackbarResult.ActionPerformed) onOpenDownloads?.invoke()
                }
                is RemoteBrowserEvent.ShowMessage -> snackbarHostState.showTransient(event.message)
            }
        }
    }

    // 搜索中先退出搜索；目录栈非空时拦截系统返回先回到上一级目录。
    BackHandler(enabled = state.isSearching || state.pathStack.isNotEmpty()) {
        if (state.isSearching) {
            viewModel.toggleSearch(false)
        } else {
            viewModel.goUp()
        }
    }

    // 顶栏返回直接退出目录浏览页；逐级回退交给系统返回手势与面包屑栏。
    val onHeaderBack: () -> Unit = onBack
    val headerTitle = state.source?.let { source ->
        state.currentFolderName.ifEmpty { source.name }
    } ?: stringResource(R.string.remote_browser_title)
    val displayEntries = state.filteredEntries
    val itemCount = displayEntries.size
    val thumbnailImageLoader = rememberRemoteThumbnailImageLoader(
        enabled = state.source?.let { it.useTls && it.allowSelfSignedTls } == true,
    )

    fun playEntry(entry: RemoteFileEntry) {
        // 播放 URI 的 scheme 必须来自已加载的来源；source 未就绪时忽略点击。
        state.source?.let { source ->
            val videos = state.entries
                .filter { it.isPlayableVideo }
                .map { it.toMediaItem(source.id, source.type) }
            onPlayVideo(entry.toMediaItem(source.id, source.type), videos)
        }
    }

    fun requestAddFavorite(entry: RemoteFileEntry) {
        val source = state.source ?: return
        val remoteUri = RemoteUri.build(source.type, source.id, entry.path)
        val title = if (entry.isDirectory) entry.name else entry.displayTitle
        favoriteRequest = remoteUri to title
    }

    actionTargetEntry?.let { entry ->
        val source = state.source
        if (source != null) {
            val subtitle = if (entry.isDirectory) {
                "${source.name} · ${entry.path}"
            } else {
                formattedSize(entry.sizeBytes)
            }
            MediaActionBottomSheet(
                title = if (entry.isDirectory) entry.name else entry.displayTitle,
                subtitle = subtitle,
                actions = buildList {
                    if (entry.isDirectory) {
                        add(
                            MediaActionItem(
                                label = stringResource(R.string.favorite_open_dir),
                                icon = GyroIcons.FolderOpen,
                                onClick = {
                                    actionTargetEntry = null
                                    viewModel.navigateTo(entry.path)
                                },
                            )
                        )
                    } else if (entry.isPlayableVideo) {
                        add(
                            MediaActionItem(
                                label = stringResource(R.string.action_play),
                                icon = GyroIcons.Play,
                                onClick = {
                                    actionTargetEntry = null
                                    playEntry(entry)
                                },
                            )
                        )
                        val dlStatus = state.downloadStatusByPath[entry.path]
                        val alreadyInDownloads = dlStatus == DownloadStatus.COMPLETED ||
                            dlStatus == DownloadStatus.QUEUED ||
                            dlStatus == DownloadStatus.DOWNLOADING
                        if (alreadyInDownloads && onOpenDownloads != null) {
                            add(
                                MediaActionItem(
                                    label = stringResource(R.string.downloads_action_view),
                                    icon = GyroIcons.Download,
                                    onClick = {
                                        actionTargetEntry = null
                                        onOpenDownloads()
                                    },
                                )
                            )
                        } else if (!alreadyInDownloads) {
                            add(
                                MediaActionItem(
                                    label = stringResource(R.string.download_action),
                                    icon = GyroIcons.Download,
                                    onClick = {
                                        actionTargetEntry = null
                                        viewModel.enqueueDownload(entry)
                                    },
                                )
                            )
                        }
                    }
                    add(
                        MediaActionItem(
                            label = stringResource(R.string.action_add_favorite),
                            icon = GyroIcons.Star,
                            onClick = {
                                actionTargetEntry = null
                                requestAddFavorite(entry)
                            },
                        )
                    )
                    add(
                        MediaActionItem(
                            label = stringResource(R.string.action_view_details),
                            icon = GyroIcons.Info,
                            onClick = {
                                actionTargetEntry = null
                                detailTargetEntry = entry
                            },
                        )
                    )
                },
                onDismiss = { actionTargetEntry = null },
            )
        }
    }

    detailTargetEntry?.let { entry ->
        val formatBadge = if (entry.isPlayableVideo) {
            entry.name.substringAfterLast('.', "").takeIf { it.isNotBlank() }?.uppercase(Locale.US)
        } else {
            null
        }
        val offlinePath = if (entry.isPlayableVideo) state.completedLocalPathByPath[entry.path] else null
        val fileRows = listOfNotNull(
            MediaDetailRow(
                label = stringResource(R.string.video_details_filename),
                value = entry.name,
                copyable = true,
            ),
            MediaDetailRow(
                label = stringResource(R.string.media_details_path),
                value = entry.path.ifBlank { "/" },
                copyable = true,
            ),
            offlinePath?.let {
                MediaDetailRow(
                    label = stringResource(R.string.downloads_detail_status),
                    value = stringResource(R.string.downloads_badge_offline),
                )
            },
            formattedSize(entry.sizeBytes).takeIf { !entry.isDirectory && entry.sizeBytes > 0L }?.let {
                MediaDetailRow(
                    label = stringResource(R.string.video_details_size),
                    value = it,
                )
            },
            formatBadge?.let {
                MediaDetailRow(
                    label = stringResource(R.string.video_details_format),
                    value = it,
                )
            },
            formatMediaDateTime(entry.lastModifiedMs)?.let {
                MediaDetailRow(
                    label = stringResource(R.string.media_details_modified_time),
                    value = it,
                )
            },
        )
        if (!entry.isPlayableVideo) {
            GyroMediaDetailsDialog(
                title = stringResource(R.string.media_details_title),
                rows = fileRows,
                onDismiss = { detailTargetEntry = null },
            )
        } else {
            val probeUri = offlinePath?.let { path ->
                remember(path) { android.net.Uri.fromFile(File(path)).toString() }
            }
            val (streamInfo, isProbing) = rememberLocalMediaStreamInfo(probeUri)
            val streamSections = buildStreamDetailSections(streamInfo = streamInfo)
            GyroMediaDetailsDialog(
                title = stringResource(R.string.video_details_title),
                sections = buildList {
                    add(MediaDetailSection(stringResource(R.string.media_details_section_file), fileRows))
                    addAll(streamSections)
                },
                isLoadingExtra = isProbing,
                onDismiss = { detailTargetEntry = null },
            )
        }
    }

    pendingBatchDownload?.let { (candidates, skipped) ->
        val totalBytes = candidates.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        val baseMessage = if (totalBytes > 0L) {
            stringResource(
                R.string.downloads_batch_confirm_msg_size_fmt,
                candidates.size,
                formattedSize(totalBytes),
            )
        } else {
            stringResource(R.string.downloads_batch_confirm_msg_fmt, candidates.size)
        }
        val message = if (skipped > 0) {
            baseMessage + "\n" + stringResource(R.string.downloads_batch_confirm_skipped_fmt, skipped)
        } else {
            baseMessage
        }
        GyroConfirmDialog(
            title = stringResource(R.string.downloads_batch_confirm_title),
            message = message,
            confirmText = stringResource(R.string.download_action),
            onConfirm = {
                pendingBatchDownload = null
                viewModel.enqueueDownloads(candidates)
            },
            onDismiss = { pendingBatchDownload = null },
        )
    }

    favoriteRequest?.let { (uri, title) ->
        FavoriteTargetPickerSheet(
            folders = favoriteFolders.map { FavoriteFolderOption(it.id, it.title) },
            onPickFolder = { parentId ->
                favoriteRequest = null
                viewModel.addFavorite(uri, title, parentId)
            },
            onCreateNewFolder = { folderName ->
                favoriteRequest = null
                viewModel.addFavoriteToNewFolder(uri, title, folderName)
            },
            onDismiss = { favoriteRequest = null },
        )
    }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = if (viewMode == RemoteViewMode.GRID) {
            GyroAdaptiveWidthDefaults.VideoGridMaxWidth
        } else {
            GyroAdaptiveWidthDefaults.MediaListMaxWidth
        },
        topBar = {
            if (state.isSearching) {
                GyroFloatingSearchTopBar(
                    state = viewModel.searchQueryState,
                    placeholder = stringResource(R.string.remote_search_current_dir_hint),
                    onBack = { viewModel.toggleSearch(false) },
                    onSubmit = viewModel::submitSearch,
                    searchAction = viewModel::submitSearch,
                )
            } else {
                var showMoreMenu by remember { mutableStateOf(false) }
                val viewOptions = listOf(
                    GyroFloatingMenuViewOption(
                        value = RemoteViewMode.GRID,
                        label = stringResource(R.string.view_mode_grid),
                        icon = GyroIcons.GridView,
                    ),
                    GyroFloatingMenuViewOption(
                        value = RemoteViewMode.LIST,
                        label = stringResource(R.string.view_mode_list),
                        icon = GyroIcons.ViewList,
                    ),
                )
                val sortOptions = listOf(
                    GyroSortFieldOption(RemoteSortField.NAME, stringResource(R.string.sort_field_name)),
                    GyroSortFieldOption(RemoteSortField.LATEST, stringResource(R.string.sort_field_modified)),
                    GyroSortFieldOption(RemoteSortField.SIZE, stringResource(R.string.sort_field_size)),
                )
                GyroFloatingTopBar(
                    title = headerTitle,
                    onBack = onHeaderBack,
                    titleTrailing = if (itemCount > 0) {
                        {
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "$itemCount",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = GyroColors.Primary,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(GyroColors.Primary.copy(alpha = 0.15f))
                                    .padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    } else {
                        null
                    },
                    actions = {
                        GyroFloatingTopBarActionButton(
                            onClick = { viewModel.toggleSearch(true) },
                            icon = GyroIcons.Search,
                            contentDescription = stringResource(R.string.action_search),
                        )
                        Box {
                            GyroFloatingTopBarActionButton(
                                onClick = { showMoreMenu = true },
                                icon = GyroIcons.MoreVert,
                                contentDescription = stringResource(R.string.cd_more_options),
                            )
                            GyroSortMenu(
                                expanded = showMoreMenu,
                                options = sortOptions,
                                currentField = state.sortOrder.field,
                                isAscending = state.sortOrder.isAscending,
                                onSelectField = { field -> viewModel.setSortOrder(field.defaultOrder()) },
                                onToggleDirection = { viewModel.setSortOrder(state.sortOrder.toggleDirection()) },
                                onDismissRequest = { showMoreMenu = false },
                                header = {
                                    GyroFloatingMenuViewToggleRow(
                                        options = viewOptions,
                                        selectedValue = viewMode,
                                        onSelect = { mode ->
                                            viewModel.setViewMode(mode)
                                            showMoreMenu = false
                                        },
                                    )
                                },
                                footer = {
                                    HorizontalDivider(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        thickness = 0.5.dp,
                                        color = GyroColors.PanelDivider,
                                    )
                                    GyroFloatingMenuItem(
                                        label = stringResource(R.string.remote_filter_video_only),
                                        leadingIcon = if (state.videoOnly) GyroIcons.Check else GyroIcons.Movie,
                                        selected = state.videoOnly,
                                        onClick = {
                                            showMoreMenu = false
                                            viewModel.toggleVideoOnly()
                                        },
                                    )
                                    if (onEditSource != null) {
                                        GyroFloatingMenuItem(
                                            label = stringResource(R.string.remote_edit_server),
                                            leadingIcon = GyroIcons.Edit,
                                            onClick = {
                                                showMoreMenu = false
                                                onEditSource(viewModel.sourceId)
                                            },
                                        )
                                    }
                                    if (displayEntries.any { it.isPlayableVideo }) {
                                        GyroFloatingMenuItem(
                                            label = stringResource(R.string.downloads_action_download_all_videos),
                                            leadingIcon = GyroIcons.Download,
                                            onClick = {
                                                showMoreMenu = false
                                                val allVideos = displayEntries.filter { it.isPlayableVideo }
                                                val candidates = allVideos.filter { entry ->
                                                    val st = state.downloadStatusByPath[entry.path]
                                                    st != DownloadStatus.COMPLETED &&
                                                        st != DownloadStatus.QUEUED &&
                                                        st != DownloadStatus.DOWNLOADING
                                                }
                                                val skipped = allVideos.size - candidates.size
                                                when {
                                                    candidates.isEmpty() -> scope.launch {
                                                        snackbarHostState.showTransient(allSkippedMessage)
                                                    }
                                                    candidates.size == 1 -> viewModel.enqueueDownloads(candidates)
                                                    else -> pendingBatchDownload = candidates to skipped
                                                }
                                            },
                                        )
                                    }
                                    if (onOpenDownloads != null) {
                                        GyroFloatingMenuItem(
                                            label = stringResource(R.string.downloads_title),
                                            leadingIcon = GyroIcons.Download,
                                            onClick = {
                                                showMoreMenu = false
                                                onOpenDownloads()
                                            },
                                        )
                                    }
                                },
                            )
                        }
                    },
                )
            }
        },
        content = { contentPadding ->
            val layoutDirection = LocalLayoutDirection.current
            val showBreadcrumbs = !state.isSearching
            val bodyPadding = if (showBreadcrumbs) {
                PaddingValues(
                    start = contentPadding.calculateStartPadding(layoutDirection),
                    top = 4.dp,
                    end = contentPadding.calculateEndPadding(layoutDirection),
                    bottom = contentPadding.calculateBottomPadding(),
                )
            } else {
                contentPadding
            }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (state.isSearching) Modifier.imePadding() else Modifier),
            ) {
                if (showBreadcrumbs) {
                    RemoteBreadcrumbBar(
                        rootLabel = state.source?.name?.ifBlank { null }
                            ?: stringResource(R.string.remote_root_breadcrumb),
                        segments = state.breadcrumbSegments,
                        onNavigateDepth = viewModel::navigateToBreadcrumb,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(
                                start = contentPadding.calculateStartPadding(layoutDirection),
                                top = contentPadding.calculateTopPadding(),
                                end = contentPadding.calculateEndPadding(layoutDirection),
                            ),
                    )
                }

                // 远端目录不会自己推更新，下拉即重列当前目录（远端有新文件时立即可见）。
                PullToRefreshBox(
                    isRefreshing = state.isRefreshing,
                    onRefresh = viewModel::refreshFromUser,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                ) {
                    when {
                        state.isLoading -> GyroLoadingState(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(bodyPadding),
                            message = stringResource(R.string.remote_loading),
                        )

                        state.error != null -> {
                            val err = state.error!!
                            val configLikely = err is RemoteError.AuthFailed ||
                                err is RemoteError.TlsError ||
                                err is RemoteError.InvalidConfig
                            val editLabel = if (onEditSource != null) {
                                stringResource(R.string.remote_edit_server)
                            } else {
                                null
                            }
                            GyroErrorState(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(bodyPadding),
                                message = err.localizedMessage(),
                                retryLabel = if (configLikely && editLabel != null) editLabel else stringResource(R.string.remote_retry),
                                onRetry = if (configLikely && onEditSource != null) {
                                    { onEditSource(viewModel.sourceId) }
                                } else {
                                    { viewModel.refresh() }
                                },
                                secondaryActionLabel = if (configLikely && editLabel != null) {
                                    stringResource(R.string.remote_retry)
                                } else {
                                    editLabel
                                },
                                onSecondaryAction = if (configLikely && onEditSource != null) {
                                    { viewModel.refresh() }
                                } else if (onEditSource != null) {
                                    { onEditSource(viewModel.sourceId) }
                                } else {
                                    null
                                },
                            )
                        }

                        state.entries.isEmpty() -> GyroEmptyState(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(bodyPadding),
                            icon = GyroIcons.FolderOpen,
                            title = stringResource(R.string.remote_empty_dir),
                        )

                        displayEntries.isEmpty() -> {
                            val isFilteredEmpty = state.videoOnly && state.committedSearchQuery.isBlank()
                            GyroEmptyState(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(bodyPadding),
                                icon = if (isFilteredEmpty) GyroIcons.Movie else GyroIcons.Search,
                                title = stringResource(
                                    if (isFilteredEmpty) {
                                        R.string.remote_filter_video_empty_title
                                    } else {
                                        R.string.home_empty_search_title
                                    },
                                ),
                                description = if (isFilteredEmpty) {
                                    stringResource(R.string.remote_filter_video_empty_desc)
                                } else {
                                    null
                                },
                                actions = if (isFilteredEmpty) {
                                    {
                                        GyroButton(
                                            text = stringResource(R.string.remote_filter_show_all),
                                            onClick = viewModel::toggleVideoOnly,
                                            style = GyroButtonStyle.Tonal,
                                        )
                                    }
                                } else {
                                    {}
                                },
                            )
                        }

                        else -> {
                            val isGridMode = viewMode == RemoteViewMode.GRID
                            val gridContentPadding = if (isGridMode) {
                                PaddingValues(
                                    start = bodyPadding.calculateStartPadding(layoutDirection) + 16.dp,
                                    top = bodyPadding.calculateTopPadding() + 7.dp,
                                    end = bodyPadding.calculateEndPadding(layoutDirection) + 16.dp,
                                    bottom = bodyPadding.calculateBottomPadding() + 7.dp,
                                )
                            } else {
                                bodyPadding
                            }

                            // 服务端分页：滚到接近末尾时预取下一页；无更多或正在加载时 loadMore 内部直接忽略。
                            // snapshotFlow 自身只在该索引变化时发射，不需要额外 distinctUntilChanged。
                            LaunchedEffect(activeGridState, itemCount, state.nextOffset) {
                                snapshotFlow {
                                    activeGridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                                }.collect { lastVisible ->
                                    if (itemCount > 0 &&
                                        lastVisible >= itemCount - LOAD_MORE_PREFETCH &&
                                        state.nextOffset != null
                                    ) {
                                        viewModel.loadMore()
                                    }
                                }
                            }

                            val viewModeMotion = rememberViewModeMotionSpecs()

                            @OptIn(ExperimentalSharedTransitionApi::class)
                            SharedTransitionLayout(modifier = Modifier.fillMaxSize()) {
                                AnimatedContent(
                                    targetState = viewMode,
                                    transitionSpec = { viewModeSharedContentTransform() },
                                    label = "remote_browser_view_mode",
                                ) { targetMode ->
                                    val targetIsGrid = targetMode == RemoteViewMode.GRID
                                    val targetPadding = if (targetIsGrid) {
                                        PaddingValues(
                                            start = bodyPadding.calculateStartPadding(layoutDirection) + 16.dp,
                                            top = bodyPadding.calculateTopPadding() + 7.dp,
                                            end = bodyPadding.calculateEndPadding(layoutDirection) + 16.dp,
                                            bottom = bodyPadding.calculateBottomPadding() + 7.dp,
                                        )
                                    } else {
                                        bodyPadding
                                    }
                                    LazyVerticalGrid(
                                        columns = if (targetIsGrid) GridCells.Adaptive(minSize = 152.dp) else GridCells.Fixed(1),
                                        state = if (targetIsGrid) gridState else listState,
                                        modifier = Modifier.fillMaxSize(),
                                        contentPadding = targetPadding,
                                        horizontalArrangement = if (targetIsGrid) {
                                            Arrangement.spacedBy(12.dp)
                                        } else {
                                            Arrangement.spacedBy(0.dp)
                                        },
                                        verticalArrangement = if (targetIsGrid) {
                                            Arrangement.spacedBy(14.dp)
                                        } else {
                                            Arrangement.spacedBy(0.dp)
                                        },
                                    ) {
                                        if (targetIsGrid) {
                                            items(displayEntries, key = { it.path }) { entry ->
                                                val entryDownloadStatus = state.downloadStatusByPath[entry.path]
                                                val sharedDirModifier = if (entry.isDirectory) {
                                                    Modifier.sharedBounds(
                                                        sharedContentState = rememberSharedContentState(
                                                            key = "remote_dir:${entry.path}",
                                                        ),
                                                        animatedVisibilityScope = this@AnimatedContent,
                                                        boundsTransform = { _, _ -> viewModeMotion.boundsSpec },
                                                        resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(
                                                            contentScale = ContentScale.Fit,
                                                            alignment = Alignment.Center,
                                                        ),
                                                    )
                                                } else {
                                                    Modifier
                                                }
                                                val sharedThumbModifier = if (entry.isPlayableVideo) {
                                                    Modifier.sharedElement(
                                                        sharedContentState = rememberSharedContentState(
                                                            key = "remote_video:${entry.path}",
                                                        ),
                                                        animatedVisibilityScope = this@AnimatedContent,
                                                        boundsTransform = { _, _ -> viewModeMotion.boundsSpec },
                                                    )
                                                } else {
                                                    Modifier
                                                }
                                                RemoteGridCard(
                                                    entry = entry,
                                                    downloadStatus = entryDownloadStatus,
                                                    imageLoader = thumbnailImageLoader,
                                                    iconModifier = sharedDirModifier,
                                                    thumbnailModifier = sharedThumbModifier,
                                                    onClick = {
                                                        when {
                                                            entry.isDirectory -> viewModel.navigateTo(entry.path)
                                                            entry.isPlayableVideo -> playEntry(entry)
                                                        }
                                                    },
                                                    onLongClick = if (entry.isDirectory || entry.isPlayableVideo) {
                                                        { actionTargetEntry = entry }
                                                    } else {
                                                        null
                                                    },
                                                    onMoreClick = if (entry.isPlayableVideo) {
                                                        { actionTargetEntry = entry }
                                                    } else {
                                                        null
                                                    },
                                                    modifier = Modifier.fillMaxWidth(),
                                                )
                                            }
                                        } else {
                                            itemsIndexed(
                                                items = displayEntries,
                                                key = { _, entry -> entry.path },
                                                span = { _, _ -> GridItemSpan(maxLineSpan) },
                                            ) { _, entry ->
                                                when {
                                                    entry.isDirectory -> {
                                                        val sharedDirModifier = Modifier.sharedBounds(
                                                            sharedContentState = rememberSharedContentState(
                                                                key = "remote_dir:${entry.path}",
                                                            ),
                                                            animatedVisibilityScope = this@AnimatedContent,
                                                            boundsTransform = { _, _ -> viewModeMotion.boundsSpec },
                                                            resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(
                                                                contentScale = ContentScale.Fit,
                                                                alignment = Alignment.Center,
                                                            ),
                                                        )
                                                        MediaFolderRow(
                                                            name = entry.name,
                                                            subtitle = "",
                                                            onClick = { viewModel.navigateTo(entry.path) },
                                                            onLongClick = { actionTargetEntry = entry },
                                                            showDivider = false,
                                                            iconModifier = sharedDirModifier,
                                                        )
                                                    }

                                                    entry.isPlayableVideo -> {
                                                        val badge = when (state.downloadStatusByPath[entry.path]) {
                                                            DownloadStatus.COMPLETED -> stringResource(R.string.downloads_badge_offline)
                                                            DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING ->
                                                                stringResource(R.string.downloads_badge_downloading)
                                                            else -> null
                                                        }
                                                        val sharedThumbModifier = Modifier.sharedElement(
                                                            sharedContentState = rememberSharedContentState(
                                                                key = "remote_video:${entry.path}",
                                                            ),
                                                            animatedVisibilityScope = this@AnimatedContent,
                                                            boundsTransform = { _, _ -> viewModeMotion.boundsSpec },
                                                        )
                                                        MediaItemCard(
                                                            title = entry.displayTitle,
                                                            subtitle = formattedSize(entry.sizeBytes),
                                                            accentBadge = badge,
                                                            onClick = { playEntry(entry) },
                                                            onMoreClick = { actionTargetEntry = entry },
                                                            showDivider = false,
                                                            thumbnailModifier = sharedThumbModifier,
                                                        ) {
                                                            RemoteVideoThumbnail(
                                                                thumbnailUrl = entry.thumbnailUrl,
                                                                imageLoader = thumbnailImageLoader,
                                                                modifier = Modifier.fillMaxSize(),
                                                            )
                                                        }
                                                    }

                                                    else -> {
                                                        val kind = entry.entryKind()
                                                        val typeLabel = when (kind) {
                                                            RemoteEntryKind.SUBTITLE -> stringResource(R.string.remote_file_type_subtitle)
                                                            RemoteEntryKind.AUDIO -> stringResource(R.string.remote_file_type_audio)
                                                            else -> null
                                                        }
                                                        val rowSubtitle = if (typeLabel != null) {
                                                            "$typeLabel  ${formattedSize(entry.sizeBytes)}"
                                                        } else {
                                                            formattedSize(entry.sizeBytes)
                                                        }
                                                        MediaFolderRow(
                                                            name = entry.name,
                                                            subtitle = rowSubtitle,
                                                            // 非视频文件不可播放：置灰、不可点。
                                                            onClick = {},
                                                            enabled = false,
                                                            showDivider = false,
                                                            leading = {
                                                                Icon(
                                                                    imageVector = when (kind) {
                                                                        RemoteEntryKind.SUBTITLE -> GyroIcons.Subtitles
                                                                        RemoteEntryKind.AUDIO -> GyroIcons.AudioTrack
                                                                        else -> GyroIcons.Info
                                                                    },
                                                                    contentDescription = null,
                                                                    tint = GyroColors.TextSecondary,
                                                                    modifier = Modifier.size(24.dp),
                                                                )
                                                            },
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun RemoteBreadcrumbBar(
    rootLabel: String,
    segments: List<String>,
    onNavigateDepth: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrollState = rememberScrollState()
    LaunchedEffect(segments.size) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }

    Row(
        modifier = modifier
            .horizontalScroll(scrollState)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        BreadcrumbChip(
            label = rootLabel,
            isCurrent = segments.isEmpty(),
            onClick = { onNavigateDepth(0) },
        )
        segments.forEachIndexed { index, segment ->
            Icon(
                imageVector = GyroIcons.ChevronRight,
                contentDescription = null,
                tint = GyroColors.TextMuted,
                modifier = Modifier.size(14.dp),
            )
            val isLast = index == segments.lastIndex
            BreadcrumbChip(
                label = segment,
                isCurrent = isLast,
                onClick = { onNavigateDepth(index + 1) },
            )
        }
    }
}

@Composable
private fun BreadcrumbChip(
    label: String,
    isCurrent: Boolean,
    onClick: () -> Unit,
) {
    val bgColor = if (isCurrent) {
        GyroColors.Primary.copy(alpha = 0.14f)
    } else {
        GyroColors.SurfaceVariant
    }
    val textColor = if (isCurrent) GyroColors.Primary else GyroColors.TextSecondary

    Text(
        text = label,
        fontSize = 12.sp,
        fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Medium,
        color = textColor,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(bgColor)
            .clickable(enabled = !isCurrent, onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 4.dp),
    )
}

private enum class RemoteEntryKind {
    DIRECTORY,
    VIDEO,
    SUBTITLE,
    AUDIO,
    OTHER,
}

private val AUDIO_EXTENSIONS = setOf("mp3", "flac", "aac", "wav", "m4a", "ogg", "opus", "alac", "ape")

private fun RemoteFileEntry.entryKind(): RemoteEntryKind = when {
    isDirectory -> RemoteEntryKind.DIRECTORY
    isPlayableVideo -> RemoteEntryKind.VIDEO
    SubtitleFileTypes.isSubtitleFile(name) -> RemoteEntryKind.SUBTITLE
    name.substringAfterLast('.', "").lowercase(Locale.US) in AUDIO_EXTENSIONS -> RemoteEntryKind.AUDIO
    else -> RemoteEntryKind.OTHER
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RemoteGridCard(
    entry: RemoteFileEntry,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    downloadStatus: DownloadStatus? = null,
    onLongClick: (() -> Unit)? = null,
    onMoreClick: (() -> Unit)? = null,
    imageLoader: ImageLoader? = null,
    iconModifier: Modifier = Modifier,
    thumbnailModifier: Modifier = Modifier,
) {
    val kind = remember(entry.name, entry.isDirectory) { entry.entryKind() }
    if (kind == RemoteEntryKind.DIRECTORY) {
        MediaFolderGridCard(
            name = entry.name,
            onClick = onClick,
            onLongClick = onLongClick,
            iconModifier = iconModifier,
            modifier = modifier,
        )
        return
    }

    val enabled = kind == RemoteEntryKind.VIDEO
    val subtitle = when (kind) {
        RemoteEntryKind.SUBTITLE ->
            "${stringResource(R.string.remote_file_type_subtitle)}  ${formattedSize(entry.sizeBytes)}"
        RemoteEntryKind.AUDIO ->
            "${stringResource(R.string.remote_file_type_audio)}  ${formattedSize(entry.sizeBytes)}"
        else -> formattedSize(entry.sizeBytes)
    }
    val badge = when {
        kind != RemoteEntryKind.VIDEO -> null
        downloadStatus == DownloadStatus.COMPLETED -> stringResource(R.string.downloads_badge_offline)
        downloadStatus == DownloadStatus.QUEUED || downloadStatus == DownloadStatus.DOWNLOADING ->
            stringResource(R.string.downloads_badge_downloading)
        else -> null
    }
    MediaItemGridCard(
        title = entry.displayTitle,
        subtitle = subtitle,
        accentBadge = badge,
        enabled = enabled,
        onClick = onClick,
        onLongClick = onLongClick,
        onMoreClick = onMoreClick,
        thumbnailBackground = when (kind) {
            RemoteEntryKind.VIDEO -> GyroColors.Primary.copy(alpha = 0.11f)
            else -> GyroColors.SurfaceVariant.copy(alpha = 0.52f)
        },
        modifier = modifier,
        thumbnailModifier = thumbnailModifier,
    ) {
        when (kind) {
            RemoteEntryKind.VIDEO -> {
                RemoteVideoThumbnail(
                    thumbnailUrl = entry.thumbnailUrl,
                    imageLoader = imageLoader,
                    circleBackdrop = true,
                    iconSize = 24.dp,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            RemoteEntryKind.SUBTITLE,
            RemoteEntryKind.AUDIO,
            RemoteEntryKind.OTHER,
            RemoteEntryKind.DIRECTORY -> {
                Icon(
                    imageVector = when (kind) {
                        RemoteEntryKind.SUBTITLE -> GyroIcons.Subtitles
                        RemoteEntryKind.AUDIO -> GyroIcons.AudioTrack
                        else -> GyroIcons.Info
                    },
                    contentDescription = null,
                    tint = GyroColors.TextMuted.copy(alpha = 0.72f),
                    modifier = Modifier.size(28.dp),
                )
            }
        }
    }
}

@Composable
private fun RemoteVideoThumbnail(
    thumbnailUrl: String?,
    modifier: Modifier = Modifier,
    imageLoader: ImageLoader? = null,
    iconSize: androidx.compose.ui.unit.Dp = 28.dp,
    circleBackdrop: Boolean = false,
) {
    Box(
        modifier = modifier.background(GyroColors.Primary.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        if (circleBackdrop) {
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(GyroColors.Primary.copy(alpha = 0.18f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = GyroIcons.Play,
                    contentDescription = null,
                    tint = GyroColors.Primary,
                    modifier = Modifier.size(iconSize),
                )
            }
        } else {
            Icon(
                imageVector = GyroIcons.Play,
                contentDescription = null,
                tint = GyroColors.Primary,
                modifier = Modifier.size(iconSize),
            )
        }
        if (!thumbnailUrl.isNullOrBlank()) {
            val context = LocalContext.current
            val request = remember(thumbnailUrl, context) {
                ImageRequest.Builder(context)
                    .data(thumbnailUrl)
                    .size(ContentThumbnailFetcher.DEFAULT_WIDTH, ContentThumbnailFetcher.DEFAULT_HEIGHT)
                    .crossfade(true)
                    .build()
            }
            val painter = if (imageLoader != null) {
                rememberAsyncImagePainter(model = request, imageLoader = imageLoader)
            } else {
                rememberAsyncImagePainter(model = request)
            }
            PortraitAwareThumbnailImage(
                painter = painter,
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun rememberRemoteThumbnailImageLoader(enabled: Boolean): ImageLoader {
    val context = LocalContext.current
    if (!enabled) {
        return remember(context) { RemoteThumbnailLoader.get(context) }
    }
    val loader = remember(context) {
        RemoteThumbnailLoader.createSelfSigned(context)
    }
    DisposableEffect(loader) {
        onDispose { loader.shutdown() }
    }
    return loader
}

private fun RemoteFileEntry.toMediaItem(sourceId: String, type: RemoteSourceType): VideoMediaItem =
    VideoMediaItem(
        id = RemoteUri.stableItemId(sourceId, path),
        uriString = RemoteUri.build(
            type,
            sourceId,
            path,
        ),
        displayName = displayTitle,
        durationMs = 0,
        sizeBytes = sizeBytes,
        width = 0,
        height = 0,
        dateModified = lastModifiedMs,
        folderName = "",
        thumbnailUrl = thumbnailUrl,
    )

private fun formattedSize(sizeBytes: Long): String = when {
    sizeBytes >= 1L shl 30 -> "%.1f GB".format(sizeBytes / 1073741824.0)
    sizeBytes >= 1L shl 20 -> "%.1f MB".format(sizeBytes / 1048576.0)
    else -> "%d KB".format(sizeBytes / 1024)
}
