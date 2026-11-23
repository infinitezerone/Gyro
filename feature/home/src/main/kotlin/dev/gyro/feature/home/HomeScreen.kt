package dev.gyro.feature.home

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroCard
import dev.gyro.core.designsystem.component.GyroCircleActionButton
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffoldDefaults
import dev.gyro.core.designsystem.component.GyroOptionBottomSheet
import dev.gyro.core.designsystem.component.GyroOptionItem
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.component.MediaActionBottomSheet
import dev.gyro.core.designsystem.component.MediaActionItem
import dev.gyro.core.designsystem.component.MediaFolderRow
import dev.gyro.core.designsystem.component.MediaItemCard
import dev.gyro.core.designsystem.component.rememberLocalNetworkPermissionRunner
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.designsystem.theme.GyroColors
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.domain.model.VideoSortOrder
import dev.gyro.core.model.FavoriteNode
import dev.gyro.core.model.FavoritesOverview
import dev.gyro.core.model.PlaybackProgress
import dev.gyro.core.model.RemoteSource
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.model.time.formatDuration
import dev.gyro.feature.home.component.ContinueWatchingRow
import dev.gyro.feature.home.component.FolderSortOrder
import dev.gyro.feature.home.component.GyroFloatingNavigationBar
import dev.gyro.feature.home.component.LocalFolderSummary
import dev.gyro.feature.home.component.buildLocalFolderSummaries
import dev.gyro.feature.home.component.sortLocalFolderSummaries
import dev.gyro.feature.home.component.formatTotalSize
import dev.gyro.feature.home.component.parseLocalTitleAndFormat
import kotlinx.coroutines.launch

enum class HomeTab {
    FILES,
    RECENT,
}

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    modifier: Modifier = Modifier,
    onOpenSingleUri: (Uri) -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenRemoteSource: (String) -> Unit = {},
    onEditRemoteSource: (String?) -> Unit = {},
    onOpenFavorites: () -> Unit = {},
    onWarmUpPlayer: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val history by viewModel.recentHistory.collectAsStateWithLifecycle()
    val favoritesOverview by viewModel.favoritesOverview.collectAsStateWithLifecycle()
    val favoriteFolders by viewModel.favoriteFolders.collectAsStateWithLifecycle()
    val remoteSources by viewModel.remoteSources.collectAsStateWithLifecycle()
    val context = LocalContext.current

    // 首页就绪且短暂空闲后预热 mpv native 核心：把 libmpv 加载与 context 创建挪出
    // 「首次进入播放页」的转场瞬间，消除冷启动后第一次进播放页的掉帧。幂等。
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(1_500)
        onWarmUpPlayer()
    }

    // Android Photo & Video Picker (PickVisualMedia)
    val pickVisualMediaLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri: Uri? ->
        uri?.let(onOpenSingleUri)
    }

    // SAF File Picker
    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let(onOpenSingleUri)
    }

    // SAF Directory Picker (OpenDocumentTree)
    val openFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        treeUri?.let { viewModel.addCustomFolder(it) }
    }

    // Permission Launcher (supports Android 14+ partial media access via READ_MEDIA_VISUAL_USER_SELECTED)
    val requiredPermissions = remember {
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> {
                arrayOf(
                    Manifest.permission.READ_MEDIA_VIDEO,
                    Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED,
                )
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                arrayOf(Manifest.permission.READ_MEDIA_VIDEO)
            }
            else -> {
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val isGranted = results.values.any { it }
        viewModel.onPermissionResult(isGranted)
    }

    LaunchedEffect(Unit) {
        val granted = requiredPermissions.any { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
        viewModel.onPermissionResult(granted)
    }

    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val localNetworkDeniedMsg = stringResource(R.string.remote_local_network_permission_required)
    val withLocalNetworkPermission = rememberLocalNetworkPermissionRunner()
    val deleteConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.refreshVideos()
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is HomeUiEvent.RequestDeleteConsent -> {
                    deleteConsentLauncher.launch(
                        IntentSenderRequest.Builder(event.intentSender).build()
                    )
                }
                is HomeUiEvent.ShowMessage -> {
                    snackbarHostState.showSnackbar(event.message)
                }
            }
        }
    }

    HomeContent(
        uiState = uiState,
        history = history,
        favoritesOverview = favoritesOverview,
        favoriteFolders = favoriteFolders,
        remoteSources = remoteSources,
        snackbarHostState = snackbarHostState,
        onPlayVideo = onPlayVideo,
        onLoadMore = viewModel::loadMore,
        onOpenUri = onOpenSingleUri,
        onOpenRemoteSource = { id ->
            withLocalNetworkPermission(
                onGranted = { onOpenRemoteSource(id) },
                onDenied = {
                    coroutineScope.launch {
                        snackbarHostState.showSnackbar(localNetworkDeniedMsg)
                    }
                },
            )
        },
        onEditRemoteSource = onEditRemoteSource,
        onDeleteRemoteSource = { viewModel.deleteRemoteSource(it) },
        onOpenFavorites = onOpenFavorites,
        onAddFavorite = { uri, title, parentId -> viewModel.addFavorite(uri, title, parentId) },
        onAddFavoriteToNewFolder = { uri, title, folderName ->
            viewModel.addFavoriteToNewFolder(uri, title, folderName)
        },
        onOpenFile = {
            if (ActivityResultContracts.PickVisualMedia.isPhotoPickerAvailable(context)) {
                pickVisualMediaLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly)
                )
            } else {
                openDocumentLauncher.launch(arrayOf("video/*"))
            }
        },
        onPickFolder = { openFolderLauncher.launch(null) },
        onOpenSettings = onOpenSettings,
        onRequestPermission = { permissionLauncher.launch(requiredPermissions) },
        onRefresh = { viewModel.refreshVideos() },
        onSelectFolder = { viewModel.selectFolder(it) },
        onSetSortOrder = { viewModel.setSortOrder(it) },
        onDeleteVideo = { viewModel.deleteVideo(it) },
        onSearchQueryChange = { viewModel.onSearchQueryChange(it) },
        onToggleSearch = { viewModel.toggleSearch(it) },
        onPlayNetworkStream = { uri ->
            viewModel.recordNetworkStream(uri)
            onOpenSingleUri(uri)
        },
        onDeletePlaybackRecord = { uriString ->
            viewModel.deletePlaybackRecord(uriString.toUri())
        },
        onPlayRecordFromStart = { record ->
            viewModel.resetProgressAndPlay(
                uri = record.uriString.toUri(),
                isNetworkStream = record.isRemotePlayback,
                title = record.title,
                durationMs = record.durationMs,
            ) {
                onOpenSingleUri(record.uriString.toUri())
            }
        },
        modifier = modifier
    )
}

@Composable
fun HomeContent(
    uiState: HomeUiState,
    history: List<PlaybackProgress>,
    favoritesOverview: FavoritesOverview,
    remoteSources: List<RemoteSource>,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    onLoadMore: () -> Unit = {},
    onOpenFile: () -> Unit,
    onPickFolder: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenRemoteSource: (String) -> Unit = {},
    onEditRemoteSource: (String?) -> Unit = {},
    onDeleteRemoteSource: (String) -> Unit = {},
    onOpenFavorites: () -> Unit = {},
    /** 收藏内容到指定文件夹；[String]? 为 null 表示收藏夹根目录。 */
    onAddFavorite: (String, String, String?) -> Unit = { _, _, _ -> },
    /** 先在收藏夹根目录新建文件夹，再把内容收进去（目标弹层的「＋新建文件夹」）。 */
    onAddFavoriteToNewFolder: (String, String, String) -> Unit = { _, _, _ -> },
    /** 收藏夹里的全部文件夹；为空时收藏直接进根目录，不弹选择。 */
    favoriteFolders: List<FavoriteNode> = emptyList(),
    onOpenUri: (Uri) -> Unit = {},
    onRequestPermission: () -> Unit,
    onRefresh: () -> Unit,
    onSelectFolder: (String?) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onToggleSearch: (Boolean) -> Unit,
    onPlayNetworkStream: (Uri) -> Unit,
    onDeletePlaybackRecord: (String) -> Unit = {},
    onPlayRecordFromStart: (PlaybackProgress) -> Unit = {},
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    onSetSortOrder: (VideoSortOrder) -> Unit = {},
    onDeleteVideo: (VideoMediaItem) -> Unit = {},
    onPlayFromBeginning: (VideoMediaItem, List<VideoMediaItem>) -> Unit = { item, list -> onPlayVideo(item, list) },
) {
    var currentTab by rememberSaveable { mutableStateOf(HomeTab.FILES) }
    var showAllVideos by rememberSaveable { mutableStateOf(false) }
    var folderSortOrder by rememberSaveable { mutableStateOf(FolderSortOrder.NAME_ASC) }
    var showSortMenu by remember { mutableStateOf(false) }
    var showFolderSortMenu by remember { mutableStateOf(false) }
    var showFabMenu by remember { mutableStateOf(false) }
    var showStreamDialog by remember { mutableStateOf(false) }
    var sourceActionTarget by remember { mutableStateOf<RemoteSource?>(null) }
    var sourceDeleteTarget by remember { mutableStateOf<RemoteSource?>(null) }
    var favoriteRequest by remember { mutableStateOf<FavoriteRequest?>(null) }
    var showFavoritePicker by remember { mutableStateOf(false) }
    var showFavoriteNewFolderDialog by remember { mutableStateOf(false) }

    // 收藏目标选择：有子夹才弹选择（一步到位不打断），否则直接收进根目录。
    val requestFavorite: (String, String) -> Unit = { uri, title ->
        if (favoriteFolders.isEmpty()) {
            onAddFavorite(uri, title, null)
        } else {
            favoriteRequest = FavoriteRequest(uri, title)
            showFavoritePicker = true
        }
    }

    val readyFeed = uiState.mediaFeed as? MediaFeedState.Ready
    val activeFolder = readyFeed?.effectiveSelectedFolder
    val isFilesTab = currentTab == HomeTab.FILES
    val isInFolderDetail = isFilesTab && activeFolder != null
    val isInAllVideos = isFilesTab && showAllVideos && activeFolder == null && !uiState.isSearching
    val isListMode = isFilesTab && (activeFolder != null || showAllVideos || uiState.isSearching)
    val showFloatingBottomBar = !uiState.isSearching && !isInFolderDetail && !isInAllVideos

    BackHandler(enabled = (isInFolderDetail || isInAllVideos) && !uiState.isSearching) {
        if (isInFolderDetail) {
            onSelectFolder(null)
        } else {
            showAllVideos = false
        }
    }

    // 「继续观看」合并流：本地在播 + 远程/网络流在播（后者不在 MediaStore 里，此前首页不可见）。
    val mergedContinue = remember(readyFeed, history) {
        buildList {
            readyFeed?.rawVideos?.forEach { item ->
                val progress = readyFeed.playbackMap[item.uriString]
                if (progress != null && progress.positionMs > 2000L && !progress.isCompleted) {
                    add(item to progress)
                }
            }
            history.filter { it.isRemotePlayback && it.positionMs > 2000L && !it.isCompleted }
                .forEach { add(it.toContinueItem() to it) }
        }.sortedByDescending { it.second.lastPlayedTimestamp }
    }
    val folderSummaries = remember(readyFeed, folderSortOrder) {
        // Totals come from SQL: the rendered list is a window, so counting its rows would under-report.
        readyFeed?.folderSummaries
            ?.map {
                LocalFolderSummary(
                    folderName = it.folderName,
                    videoCount = it.videoCount,
                    totalSizeBytes = it.totalSizeBytes,
                    latestModified = it.latestModified,
                )
            }
            ?.let { sortLocalFolderSummaries(it, folderSortOrder) }
            ?: emptyList()
    }

    // 来源行的动作抽屉与删除确认
    sourceActionTarget?.let { source ->
        MediaActionBottomSheet(
            title = source.name.ifBlank { source.host },
            subtitle = source.rootLabel,
            actions = listOf(
                MediaActionItem(
                    label = stringResource(R.string.remote_edit),
                    icon = GyroIcons.Edit,
                    onClick = {
                        sourceActionTarget = null
                        onEditRemoteSource(source.id)
                    },
                ),
                MediaActionItem(
                    label = stringResource(R.string.remote_delete),
                    icon = GyroIcons.Delete,
                    isDestructive = true,
                    onClick = {
                        sourceActionTarget = null
                        sourceDeleteTarget = source
                    },
                ),
            ),
            onDismiss = { sourceActionTarget = null },
        )
    }
    sourceDeleteTarget?.let { source ->
        AlertDialog(
            onDismissRequest = { sourceDeleteTarget = null },
            title = { Text(stringResource(R.string.remote_delete_confirm_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.remote_delete_confirm_message,
                        source.name.ifBlank { source.host },
                    )
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        sourceDeleteTarget = null
                        onDeleteRemoteSource(source.id)
                    }
                ) {
                    Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { sourceDeleteTarget = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
    if (showStreamDialog) {
        OpenNetworkStreamDialog(
            recentStreams = history.filter { it.isNetworkStream },
            onPlayStream = onPlayNetworkStream,
            // 重播列表里的已有流：不清进度（重置会把历史续播点异步清零）。
            onPlayExistingStream = onOpenUri,
            onDeleteStream = { onDeletePlaybackRecord(it.toString()) },
            onDismissRequest = { showStreamDialog = false },
            onAddFavorite = { uri, title -> requestFavorite(uri, title) },
        )
    }
    if (showFavoritePicker) {
        val request = favoriteRequest
        GyroOptionBottomSheet(
            title = stringResource(R.string.favorite_pick_target_title),
            options = buildList {
                add(GyroOptionItem(title = stringResource(R.string.favorite_title), selected = true))
                favoriteFolders.forEach { folder ->
                    add(GyroOptionItem(title = folder.title))
                }
                add(GyroOptionItem(title = "＋ " + stringResource(R.string.favorite_new_folder)))
            },
            onSelect = { index ->
                showFavoritePicker = false
                if (request != null) {
                    when {
                        index < 1 + favoriteFolders.size ->
                            onAddFavorite(
                                request.uri,
                                request.title,
                                if (index == 0) null else favoriteFolders[index - 1].id,
                            )
                        else -> showFavoriteNewFolderDialog = true
                    }
                }
            },
            onDismiss = { showFavoritePicker = false },
        )
    }
    if (showFavoriteNewFolderDialog) {
        NameInputDialog(
            title = stringResource(R.string.favorite_new_folder),
            hint = stringResource(R.string.favorite_new_folder_hint),
            onConfirm = { folderName ->
                showFavoriteNewFolderDialog = false
                val request = favoriteRequest
                favoriteRequest = null
                if (request != null) {
                    onAddFavoriteToNewFolder(request.uri, request.title, folderName)
                }
            },
            onDismiss = { showFavoriteNewFolderDialog = false },
        )
    }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = if (uiState.isSearching) GyroTopBarMode.Solid else GyroTopBarMode.Immersive,
        snackbarHost = {
            SnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier
                    .navigationBarsPadding()
                    .padding(bottom = if (showFloatingBottomBar) 76.dp else 12.dp),
            )
        },
        topBar = {
            if (uiState.isSearching) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = GyroColors.SurfaceVariant
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { onToggleSearch(false) }) {
                            Icon(
                                GyroIcons.Back,
                                contentDescription = stringResource(R.string.cd_close_search),
                                tint = GyroColors.TextPrimary
                            )
                        }
                        OutlinedTextField(
                            value = uiState.searchQuery,
                            onValueChange = onSearchQueryChange,
                            placeholder = {
                                Text(
                                    stringResource(R.string.home_search_hint),
                                    color = GyroColors.TextSecondary
                                )
                            },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = GyroColors.TextPrimary,
                                unfocusedTextColor = GyroColors.TextPrimary,
                                focusedBorderColor = Color.Transparent,
                                unfocusedBorderColor = Color.Transparent
                            ),
                            singleLine = true,
                            trailingIcon = {
                                if (uiState.searchQuery.isNotEmpty()) {
                                    IconButton(onClick = { onSearchQueryChange("") }) {
                                        Icon(
                                            GyroIcons.Close,
                                            contentDescription = stringResource(R.string.action_clear),
                                            tint = GyroColors.TextSecondary
                                        )
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .height(GyroFloatingPageScaffoldDefaults.TopBarHeight)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    when {
                        isInFolderDetail -> {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                GyroCircleActionButton(
                                    onClick = { onSelectFolder(null) },
                                    icon = GyroIcons.Back,
                                    contentDescription = stringResource(R.string.action_back),
                                    size = 40.dp,
                                    iconSize = 20.dp,
                                    containerColor = if (GyroColors.IsDark) GyroColors.SurfaceVariant else Color.White,
                                    contentColor = GyroColors.TextPrimary,
                                    border = null,
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = activeFolder.ifBlank { stringResource(R.string.home_folder_unknown) },
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 18.sp,
                                    color = GyroColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                val folderVideoCount = readyFeed?.filteredVideos?.size ?: 0
                                if (folderVideoCount > 0) {
                                    Spacer(Modifier.width(8.dp))
                                    CountChip(folderVideoCount)
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                        }
                        isInAllVideos -> {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                GyroCircleActionButton(
                                    onClick = { showAllVideos = false },
                                    icon = GyroIcons.Back,
                                    contentDescription = stringResource(R.string.action_back),
                                    size = 40.dp,
                                    iconSize = 20.dp,
                                    containerColor = if (GyroColors.IsDark) GyroColors.SurfaceVariant else Color.White,
                                    contentColor = GyroColors.TextPrimary,
                                    border = null,
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = stringResource(R.string.home_all_videos),
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 18.sp,
                                    color = GyroColors.TextPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val allVideoCount = readyFeed?.filteredVideos?.size ?: 0
                                if (allVideoCount > 0) {
                                    Spacer(Modifier.width(8.dp))
                                    CountChip(allVideoCount)
                                }
                            }
                            Spacer(Modifier.width(8.dp))
                        }
                        else -> {
                            Text(
                                text = when (currentTab) {
                                    HomeTab.FILES -> stringResource(R.string.app_name)
                                    HomeTab.RECENT -> stringResource(R.string.home_tab_recent)
                                },
                                fontWeight = FontWeight.Bold,
                                fontSize = 20.sp,
                                color = GyroColors.TextPrimary,
                            )
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (isFilesTab && !isInFolderDetail && !isInAllVideos) {
                            GyroCircleActionButton(
                                onClick = { onToggleSearch(true) },
                                icon = GyroIcons.Search,
                                contentDescription = stringResource(R.string.action_search),
                                size = 40.dp,
                                iconSize = 20.dp,
                                containerColor = if (GyroColors.IsDark) GyroColors.SurfaceVariant else Color.White,
                                contentColor = GyroColors.TextPrimary,
                                border = null,
                            )
                        }
                        GyroCircleActionButton(
                            onClick = onOpenSettings,
                            icon = GyroIcons.Settings,
                            contentDescription = stringResource(R.string.cd_settings),
                            size = 40.dp,
                            iconSize = 20.dp,
                            containerColor = if (GyroColors.IsDark) GyroColors.SurfaceVariant else Color.White,
                            contentColor = GyroColors.TextPrimary,
                            border = null,
                        )
                    }
                }
            }
        },
        floatingBottomBar = if (showFloatingBottomBar) {
            {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    GyroFloatingNavigationBar(
                        currentTab = currentTab,
                        onTabSelected = { currentTab = it },
                    )

                    // 常驻「+」圆钮：所有低频添加动作收纳于此（菜单向上弹出）。
                    Box {
                        GyroCircleActionButton(
                            onClick = { showFabMenu = true },
                            icon = GyroIcons.Add,
                            contentDescription = stringResource(R.string.cd_more_options),
                            size = 56.dp,
                            iconSize = 24.dp,
                            containerColor = GyroColors.Primary,
                            contentColor = if (GyroColors.IsDark) Color(0xFF1E085A) else Color.White,
                            border = null,
                        )
                        DropdownMenu(
                            expanded = showFabMenu,
                            onDismissRequest = { showFabMenu = false },
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_open_file)) },
                                leadingIcon = {
                                    Icon(GyroIcons.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                },
                                onClick = {
                                    showFabMenu = false
                                    onOpenFile()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_add_folder)) },
                                leadingIcon = {
                                    Icon(GyroIcons.CreateNewFolder, contentDescription = null, modifier = Modifier.size(18.dp))
                                },
                                onClick = {
                                    showFabMenu = false
                                    onPickFolder()
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.remote_add_source)) },
                                leadingIcon = {
                                    Icon(GyroIcons.Globe, contentDescription = null, modifier = Modifier.size(18.dp))
                                },
                                onClick = {
                                    showFabMenu = false
                                    onEditRemoteSource(null)
                                },
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_open_network_stream)) },
                                leadingIcon = {
                                    Icon(GyroIcons.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                                },
                                onClick = {
                                    showFabMenu = false
                                    showStreamDialog = true
                                },
                            )
                        }
                    }
                }
            }
        } else null,
    ) {
        val topClearance = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() +
            GyroFloatingPageScaffoldDefaults.ContentTopClearance
        val bottomClearance = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() +
            if (showFloatingBottomBar) GyroFloatingPageScaffoldDefaults.ContentBottomClearance else 24.dp

        when (currentTab) {
            HomeTab.RECENT -> {
                RecentTab(
                    history = history,
                    onPlayItem = { record ->
                        if (record.isRemotePlayback) {
                            onOpenUri(record.uriString.toUri())
                        } else {
                            val localMatch = readyFeed?.rawVideos?.firstOrNull { it.uriString == record.uriString }
                            val item = localMatch ?: record.toContinueItem()
                            onPlayVideo(item, listOf(item))
                        }
                    },
                    onPlayFromStart = onPlayRecordFromStart,
                    onDeleteItem = { record -> onDeletePlaybackRecord(record.uriString) },
                    onAddFavorite = { record ->
                        requestFavorite(
                            record.uriString,
                            record.title.ifBlank { record.uriString.substringAfterLast('/') },
                        )
                    },
                    contentPadding = PaddingValues(
                        top = topClearance + 8.dp,
                        bottom = bottomClearance,
                    ),
                )
            }
            HomeTab.FILES -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(
                        top = topClearance + 4.dp,
                        bottom = bottomClearance,
                    ),
                    verticalArrangement = Arrangement.spacedBy(0.dp)
                ) {
                    if (!isListMode) {
                        // 1. 继续观看（本地 + 远程/流式混排）
                        if (mergedContinue.isNotEmpty()) {
                            item(key = "continue") {
                                ContinueWatchingRow(
                                    inProgressVideos = mergedContinue,
                                    onPlayVideo = { videoItem ->
                                        val progress = mergedContinue
                                            .firstOrNull { it.first.uriString == videoItem.uriString }?.second
                                        if (progress?.isRemotePlayback == true) {
                                            onOpenUri(videoItem.uriString.toUri())
                                        } else {
                                            onPlayVideo(videoItem, readyFeed?.filteredVideos ?: emptyList())
                                        }
                                    },
                                    modifier = Modifier.padding(top = 8.dp, bottom = 10.dp),
                                )
                            }
                        }

                        // 2. 收藏夹入口卡（虚拟目录：URL 流 / 本地视频 / 远程目录快捷方式的归宿）
                        item(key = "favorites") {
                            FavoritesEntryCard(
                                overview = favoritesOverview,
                                onClick = onOpenFavorites,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 6.dp),
                            )
                        }

                        // 3. 本地文件夹分组（权限/加载/空态都收在组内，不影响「网络位置」可见性）
                        item(key = "local_header") {
                            GroupHeaderRow(
                                title = stringResource(R.string.home_local_group),
                                action = if (folderSummaries.isNotEmpty()) {
                                    {
                                        Box {
                                            TextButton(
                                                onClick = { showFolderSortMenu = true },
                                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                            ) {
                                                Icon(
                                                    imageVector = GyroIcons.Sort,
                                                    contentDescription = stringResource(R.string.action_sort),
                                                    tint = GyroColors.TextSecondary,
                                                    modifier = Modifier.size(15.dp),
                                                )
                                                Spacer(Modifier.width(4.dp))
                                                Text(
                                                    text = stringResource(folderSortShortLabelRes(folderSortOrder)),
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.Medium,
                                                    color = GyroColors.TextSecondary,
                                                )
                                            }
                                            DropdownMenu(
                                                expanded = showFolderSortMenu,
                                                onDismissRequest = { showFolderSortMenu = false },
                                            ) {
                                                FolderSortOrder.entries.forEach { order ->
                                                    DropdownMenuItem(
                                                        text = { Text(stringResource(folderSortOptionLabelRes(order))) },
                                                        trailingIcon = {
                                                            if (folderSortOrder == order) {
                                                                Icon(
                                                                    GyroIcons.Check,
                                                                    contentDescription = null,
                                                                    tint = GyroColors.Primary,
                                                                )
                                                            }
                                                        },
                                                        onClick = {
                                                            folderSortOrder = order
                                                            showFolderSortMenu = false
                                                        },
                                                    )
                                                }
                                            }
                                        }
                                    }
                                } else null,
                            )
                        }
                        when {
                            !uiState.hasPermission -> {
                                item(key = "local_permission") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = 32.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        PermissionRequiredView(
                                            onRequestPermission = onRequestPermission,
                                            onOpenFile = onOpenFile,
                                        )
                                    }
                                }
                            }
                            else -> when (val feed = uiState.mediaFeed) {
                                MediaFeedState.Loading -> {
                                    item(key = "local_loading") {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 32.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            CircularProgressIndicator(
                                                color = GyroColors.Primary,
                                                modifier = Modifier.size(32.dp),
                                            )
                                        }
                                    }
                                }
                                is MediaFeedState.Ready -> {
                                    when {
                                        feed.rawVideos.isEmpty() -> {
                                            item(key = "local_empty") {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(vertical = 32.dp),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    EmptyVideosView(onOpenFile = onOpenFile, onPickFolder = onPickFolder)
                                                }
                                            }
                                        }
                                        else -> {
                                            // 「全部视频」快捷入口
                                            item(key = "all_videos_entry") {
                                                MediaFolderRow(
                                                    name = stringResource(R.string.home_all_videos),
                                                    subtitle = pluralStringResource(
                                                        R.plurals.home_video_count,
                                                        feed.filteredVideos.size,
                                                        feed.filteredVideos.size,
                                                    ),
                                                    onClick = { showAllVideos = true },
                                                    showDivider = folderSummaries.isNotEmpty(),
                                                    leading = {
                                                        Icon(
                                                            imageVector = GyroIcons.Movie,
                                                            contentDescription = null,
                                                            tint = GyroColors.Primary,
                                                            modifier = Modifier.size(26.dp),
                                                        )
                                                    },
                                                )
                                            }
                                            itemsIndexed(
                                                items = folderSummaries,
                                                key = { _, folder -> "folder:${folder.folderName}" },
                                            ) { index, folder ->
                                                val videoCountText = pluralStringResource(
                                                    R.plurals.home_video_count,
                                                    folder.videoCount,
                                                    folder.videoCount,
                                                )
                                                MediaFolderRow(
                                                    name = folder.folderName.ifBlank { stringResource(R.string.home_folder_unknown) },
                                                    subtitle = "$videoCountText · ${formatTotalSize(folder.totalSizeBytes)}",
                                                    onClick = { onSelectFolder(folder.folderName) },
                                                    showDivider = index < folderSummaries.lastIndex,
                                                )
                                            }
                                        }
                                    }
                                }
                                else -> {}
                            }
                        }

                        // 4. 网络位置分组（SMB / WebDAV 来源）
                        item(key = "network_header") {
                            GroupHeaderRow(title = stringResource(R.string.home_network_group))
                        }
                        if (remoteSources.isEmpty()) {
                            item(key = "network_add") {
                                MediaFolderRow(
                                    name = stringResource(R.string.remote_add_source),
                                    subtitle = stringResource(R.string.remote_sources_empty_hint),
                                    onClick = { onEditRemoteSource(null) },
                                    showDivider = false,
                                    leading = {
                                        Icon(
                                            imageVector = GyroIcons.Add,
                                            contentDescription = null,
                                            tint = GyroColors.Primary,
                                            modifier = Modifier.size(26.dp),
                                        )
                                    },
                                )
                            }
                        } else {
                            itemsIndexed(
                                items = remoteSources,
                                key = { _, source -> "source:${source.id}" },
                            ) { index, source ->
                                RemoteSourceRow(
                                    source = source,
                                    onOpen = { onOpenRemoteSource(source.id) },
                                    onLongClick = { sourceActionTarget = source },
                                    showDivider = index < remoteSources.lastIndex,
                                )
                            }
                        }
                    } else {
                        // 列表模式：文件夹详情 / 全部视频 / 搜索结果
                        item(key = "list_header") {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 16.dp, end = 12.dp, top = 12.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                if (uiState.isSearching) {
                                    Text(
                                        text = stringResource(R.string.home_all_videos),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = GyroColors.TextPrimary,
                                    )
                                } else {
                                    val listCount = readyFeed?.filteredVideos?.size ?: 0
                                    Text(
                                        text = pluralStringResource(R.plurals.home_video_count, listCount, listCount),
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = GyroColors.TextSecondary,
                                    )
                                }

                                Box {
                                    TextButton(
                                        onClick = { showSortMenu = true },
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                                    ) {
                                        Icon(
                                            imageVector = GyroIcons.Sort,
                                            contentDescription = stringResource(R.string.action_sort),
                                            tint = GyroColors.TextSecondary,
                                            modifier = Modifier.size(15.dp),
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Text(
                                            text = stringResource(sortShortLabelRes(uiState.sortOrder)),
                                            fontSize = 12.5.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = GyroColors.TextSecondary,
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = showSortMenu,
                                        onDismissRequest = { showSortMenu = false },
                                    ) {
                                        VideoSortOrder.entries.forEach { order ->
                                            DropdownMenuItem(
                                                text = { Text(stringResource(sortOptionLabelRes(order))) },
                                                trailingIcon = {
                                                    if (uiState.sortOrder == order) {
                                                        Icon(
                                                            GyroIcons.Check,
                                                            contentDescription = null,
                                                            tint = GyroColors.Primary,
                                                        )
                                                    }
                                                },
                                                onClick = {
                                                    onSetSortOrder(order)
                                                    showSortMenu = false
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        when (val feed = uiState.mediaFeed) {
                            is MediaFeedState.Ready -> {
                                if (feed.filteredVideos.isEmpty()) {
                                    item(key = "search_empty") {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(vertical = 32.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            EmptySearchView()
                                        }
                                    }
                                } else {
                                    itemsIndexed(
                                        items = feed.filteredVideos,
                                        key = { _, item -> item.uriString },
                                    ) { index, videoItem ->
                                        // Ask for the next window a few rows before the end so the
                                        // scroll never reaches a hard stop.
                                        if (feed.hasMore && index >= feed.filteredVideos.lastIndex - 4) {
                                            LaunchedEffect(feed.filteredVideos.size) { onLoadMore() }
                                        }
                                        val progress = feed.playbackMap[videoItem.uriString]
                                        VideoCard(
                                            item = videoItem,
                                            playbackProgress = progress,
                                            onClick = { onPlayVideo(videoItem, feed.filteredVideos) },
                                            onPlayFromStart = { onPlayFromBeginning(videoItem, feed.filteredVideos) },
                                            onDelete = { onDeleteVideo(videoItem) },
                                            onAddFavorite = requestFavorite,
                                            showFolderInSubtitle = activeFolder == null,
                                            showDivider = index < feed.filteredVideos.lastIndex,
                                        )
                                    }
                                }
                            }
                            else -> {}
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CountChip(count: Int) {
    Text(
        text = "$count",
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = GyroColors.Primary,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(GyroColors.Primary.copy(alpha = 0.15f))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

@Composable
private fun GroupHeaderRow(
    title: String,
    action: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            color = GyroColors.TextPrimary,
        )
        action?.invoke()
    }
}

@Composable
private fun FavoritesEntryCard(
    overview: FavoritesOverview,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GyroCard(onClick = onClick, modifier = modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(GyroColors.Primary.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = GyroIcons.Star,
                    contentDescription = null,
                    tint = GyroColors.Primary,
                    modifier = Modifier.size(18.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text = stringResource(
                    R.string.home_favorites_entry_fmt,
                    overview.folderCount,
                    overview.itemCount,
                ),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = GyroColors.TextPrimary,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = GyroIcons.ChevronRight,
                contentDescription = null,
                tint = GyroColors.TextMuted,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun RemoteSourceRow(
    source: RemoteSource,
    onOpen: () -> Unit,
    onLongClick: () -> Unit,
    showDivider: Boolean,
) {
    MediaFolderRow(
        name = source.name.ifBlank { source.host },
        subtitle = source.rootLabel,
        onClick = onOpen,
        onLongClick = onLongClick,
        showDivider = showDivider,
        leading = {
            Icon(
                imageVector = if (source.type == RemoteSourceType.SMB) GyroIcons.FolderOpen else GyroIcons.Globe,
                contentDescription = null,
                tint = GyroColors.Primary,
                modifier = Modifier.size(26.dp),
            )
        },
        trailing = {
            Text(
                text = when (source.type) {
                    RemoteSourceType.SMB -> stringResource(R.string.remote_type_smb)
                    RemoteSourceType.WEBDAV -> stringResource(R.string.remote_type_webdav)
                },
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                color = GyroColors.Primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(GyroColors.Primary.copy(alpha = 0.12f))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        },
    )
}

/** 远程/网络流播放记录的「继续观看」卡片数据：无 MediaStore 元数据，用历史记录自身补齐。 */
private fun PlaybackProgress.toContinueItem(): VideoMediaItem = VideoMediaItem(
    id = uriString.hashCode().toLong(),
    uriString = uriString,
    displayName = title.ifBlank { uriString.substringAfterLast('/') },
    durationMs = durationMs,
    sizeBytes = 0,
    width = videoWidth,
    height = videoHeight,
    dateModified = lastPlayedTimestamp,
    folderName = "",
)

@StringRes
private fun sortOptionLabelRes(order: VideoSortOrder): Int = when (order) {
    VideoSortOrder.DATE_MODIFIED_DESC -> R.string.sort_date_desc
    VideoSortOrder.DATE_MODIFIED_ASC -> R.string.sort_date_asc
    VideoSortOrder.NAME_ASC -> R.string.sort_name_asc
    VideoSortOrder.NAME_DESC -> R.string.sort_name_desc
    VideoSortOrder.SIZE_DESC -> R.string.sort_size_desc
    VideoSortOrder.DURATION_DESC -> R.string.sort_duration_desc
}

@StringRes
private fun sortShortLabelRes(order: VideoSortOrder): Int = when (order) {
    VideoSortOrder.DATE_MODIFIED_DESC -> R.string.sort_short_date_desc
    VideoSortOrder.DATE_MODIFIED_ASC -> R.string.sort_short_date_asc
    VideoSortOrder.NAME_ASC -> R.string.sort_short_name_asc
    VideoSortOrder.NAME_DESC -> R.string.sort_short_name_desc
    VideoSortOrder.SIZE_DESC -> R.string.sort_short_size_desc
    VideoSortOrder.DURATION_DESC -> R.string.sort_short_duration_desc
}

@StringRes
private fun folderSortOptionLabelRes(order: FolderSortOrder): Int = when (order) {
    FolderSortOrder.NAME_ASC -> R.string.folder_sort_name_asc
    FolderSortOrder.NAME_DESC -> R.string.folder_sort_name_desc
    FolderSortOrder.LATEST_MODIFIED_DESC -> R.string.folder_sort_latest_desc
    FolderSortOrder.VIDEO_COUNT_DESC -> R.string.folder_sort_count_desc
    FolderSortOrder.TOTAL_SIZE_DESC -> R.string.folder_sort_size_desc
}

@StringRes
private fun folderSortShortLabelRes(order: FolderSortOrder): Int = when (order) {
    FolderSortOrder.NAME_ASC -> R.string.folder_sort_short_name_asc
    FolderSortOrder.NAME_DESC -> R.string.folder_sort_short_name_desc
    FolderSortOrder.LATEST_MODIFIED_DESC -> R.string.folder_sort_short_latest_desc
    FolderSortOrder.VIDEO_COUNT_DESC -> R.string.folder_sort_short_count_desc
    FolderSortOrder.TOTAL_SIZE_DESC -> R.string.folder_sort_short_size_desc
}

/** 一次收藏请求：内容 URI + 展示标题（历史记录/视频文件/网络流共用）。 */
private data class FavoriteRequest(val uri: String, val title: String)

@Composable
private fun VideoCard(
    item: VideoMediaItem,
    playbackProgress: PlaybackProgress?,
    onClick: () -> Unit,
    onPlayFromStart: () -> Unit,
    onDelete: () -> Unit = {},
    onAddFavorite: ((uri: String, title: String) -> Unit)? = null,
    showFolderInSubtitle: Boolean = true,
    showDivider: Boolean = false,
) {
    var showActionSheet by remember { mutableStateOf(false) }
    var showDetailsDialog by remember { mutableStateOf(false) }
    var showConfirmDialog by remember { mutableStateOf(false) }

    val (cleanTitle, formatBadge) = remember(item.displayName) {
        parseLocalTitleAndFormat(item.displayName)
    }
    val accentBadge = item.resolutionBadge?.takeIf { it == "4K" || it == "8K" }
    val inlineResolution = item.resolutionBadge?.takeIf { accentBadge == null }
    val hasResume = playbackProgress != null && playbackProgress.positionMs > 2000L && !playbackProgress.isCompleted
    val remainingMs = if (hasResume) (item.durationMs - playbackProgress.positionMs).coerceAtLeast(0L) else 0L
    val subtitle = if (hasResume && remainingMs > 0L) {
        listOfNotNull(
            stringResource(R.string.home_remaining_time, formatDuration(remainingMs)),
            item.formattedSize,
            inlineResolution,
        ).joinToString(" · ")
    } else {
        listOfNotNull(
            item.folderName.takeIf { showFolderInSubtitle && it.isNotBlank() },
            item.formattedSize,
            inlineResolution,
        ).joinToString(" · ")
    }

    if (showActionSheet) {
        val playFromStartLabel = stringResource(R.string.action_play_from_start)
        val viewDetailsLabel = stringResource(R.string.action_view_details)
        val deleteLabel = stringResource(R.string.action_delete)
        val actions = buildList {
            if (hasResume) {
                add(
                    MediaActionItem(
                        label = playFromStartLabel,
                        icon = GyroIcons.Replay,
                        onClick = onPlayFromStart,
                    ),
                )
            }
            if (onAddFavorite != null) {
                add(
                    MediaActionItem(
                        label = stringResource(R.string.action_add_favorite),
                        icon = GyroIcons.Star,
                        onClick = {
                            showActionSheet = false
                            onAddFavorite(item.uriString, cleanTitle)
                        },
                    ),
                )
            }
            add(
                MediaActionItem(
                    label = viewDetailsLabel,
                    icon = GyroIcons.Info,
                    onClick = { showDetailsDialog = true },
                ),
            )
            add(
                MediaActionItem(
                    label = deleteLabel,
                    icon = GyroIcons.Delete,
                    isDestructive = true,
                    onClick = { showConfirmDialog = true },
                ),
            )
        }
        MediaActionBottomSheet(
            title = cleanTitle,
            subtitle = subtitle,
            actions = actions,
            onDismiss = { showActionSheet = false },
        )
    }

    if (showDetailsDialog) {
        VideoDetailsDialog(
            item = item,
            formatBadge = formatBadge,
            onDismiss = { showDetailsDialog = false },
        )
    }

    if (showConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showConfirmDialog = false },
            title = { Text(item.displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = { Text(stringResource(R.string.home_delete_video_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showConfirmDialog = false
                        onDelete()
                    }
                ) {
                    Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }

    MediaItemCard(
        title = cleanTitle,
        subtitle = subtitle,
        onClick = onClick,
        onMoreClick = { showActionSheet = true },
        accentBadge = accentBadge,
        durationBadge = item.formattedDuration.takeIf { item.durationMs > 0 },
        progressFraction = if (hasResume) playbackProgress.progressFraction else null,
        isCompleted = playbackProgress?.isCompleted == true,
        showDivider = showDivider,
    ) {
        val thumbnailUri = remember(item.uriString) { item.uriString.toUri() }
        VideoThumbnail(
            uri = thumbnailUri,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun VideoDetailsDialog(
    item: VideoMediaItem,
    formatBadge: String?,
    onDismiss: () -> Unit,
) {
    val resolutionText = if (item.width > 0 && item.height > 0) {
        "${item.width} × ${item.height}"
    } else {
        "--"
    }
    val detailRows = listOfNotNull(
        stringResource(R.string.video_details_filename) to item.displayName,
        item.folderName.takeIf { it.isNotBlank() }?.let { stringResource(R.string.video_details_folder) to it },
        stringResource(R.string.video_details_resolution) to resolutionText,
        (stringResource(R.string.video_details_duration) to item.formattedDuration).takeIf { item.durationMs > 0L },
        stringResource(R.string.video_details_size) to item.formattedSize,
        formatBadge?.let { stringResource(R.string.video_details_format) to it },
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.video_details_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                detailRows.forEach { (label, value) ->
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = label,
                            fontSize = 11.5.sp,
                            color = GyroColors.TextSecondary,
                        )
                        Text(
                            text = value,
                            fontSize = 13.5.sp,
                            color = GyroColors.TextPrimary,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_confirm))
            }
        },
    )
}

@Composable
private fun PermissionRequiredView(
    onRequestPermission: () -> Unit,
    onOpenFile: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = GyroIcons.Error,
            contentDescription = null,
            tint = GyroColors.Primary,
            modifier = Modifier.size(56.dp)
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.home_permission_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = GyroColors.TextPrimary
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.home_permission_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = GyroColors.TextSecondary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Spacer(modifier = Modifier.height(24.dp))
        Button(
            onClick = onRequestPermission,
            colors = ButtonDefaults.buttonColors(
                containerColor = GyroColors.Primary,
                contentColor = Color.Black
            ),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(stringResource(R.string.action_grant_permission), fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(8.dp))
        TextButton(onClick = onOpenFile) {
            Text(stringResource(R.string.action_open_file), color = GyroColors.Primary)
        }
    }
}

@Composable
private fun EmptyVideosView(
    onOpenFile: () -> Unit,
    onPickFolder: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = GyroIcons.Movie,
            contentDescription = null,
            tint = GyroColors.TextSecondary,
            modifier = Modifier.size(56.dp)
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.home_empty_videos_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = GyroColors.TextPrimary
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.home_empty_videos_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = GyroColors.TextSecondary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Spacer(modifier = Modifier.height(24.dp))
        Button(
            onClick = onOpenFile,
            colors = ButtonDefaults.buttonColors(
                containerColor = GyroColors.Primary,
                contentColor = Color.Black
            ),
            shape = RoundedCornerShape(12.dp)
        ) {
            Text(stringResource(R.string.action_open_file), fontWeight = FontWeight.Bold)
        }
        Spacer(modifier = Modifier.height(8.dp))
        TextButton(onClick = onPickFolder) {
            Text(stringResource(R.string.action_add_folder), color = GyroColors.Primary)
        }
    }
}

@Composable
private fun EmptySearchView(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = GyroIcons.Search,
            contentDescription = null,
            tint = GyroColors.TextSecondary,
            modifier = Modifier.size(48.dp)
        )
        Spacer(modifier = Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.home_empty_search_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = GyroColors.TextPrimary
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.home_empty_search_desc),
            style = MaterialTheme.typography.bodyMedium,
            color = GyroColors.TextSecondary,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
    }
}
