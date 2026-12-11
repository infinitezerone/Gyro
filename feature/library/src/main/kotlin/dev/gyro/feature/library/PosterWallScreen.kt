package dev.gyro.feature.library

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.gyro.core.a2ui.poster.BlockSelection
import dev.gyro.core.a2ui.poster.MediaPosterWall
import dev.gyro.core.a2ui.poster.PosterWallComposer
import dev.gyro.core.a2ui.poster.wallBlockId
import dev.gyro.core.a2ui.remote.RemoteA2uiSurface
import dev.gyro.core.designsystem.R
import dev.gyro.core.designsystem.component.GyroAdaptiveWidthDefaults
import dev.gyro.core.designsystem.component.GyroAlertDialog
import dev.gyro.core.designsystem.component.GyroButton
import dev.gyro.core.designsystem.component.GyroButtonStyle
import dev.gyro.core.designsystem.component.GyroEmptyState
import dev.gyro.core.designsystem.component.GyroFloatingPageScaffold
import dev.gyro.core.designsystem.component.GyroFloatingSearchTopBar
import dev.gyro.core.designsystem.component.GyroFloatingTopBar
import dev.gyro.core.designsystem.component.GyroFloatingTopBarActionButton
import dev.gyro.core.designsystem.component.GyroLoadingState
import dev.gyro.core.designsystem.component.GyroTextField
import dev.gyro.core.designsystem.component.GyroTopBarMode
import dev.gyro.core.designsystem.icon.GyroIcons
import dev.gyro.core.domain.model.MediaFeedState
import dev.gyro.core.model.PosterWallLayout
import dev.gyro.core.model.VideoMediaItem
import dev.gyro.core.ui.VideoThumbnail
import kotlinx.coroutines.launch

/**
 * 独立海报墙页：把本地片库铺成一整面封面墙来浏览。
 *
 * 两种布局来源，同一套渲染器：
 * - 端点为空（默认）→ [MediaPosterWall] 扮演 agent 自己拼消息。
 * - 端点非空 → [RemoteA2uiSurface] 从该 HTTP 端点拉 JSONL，布局由远端决定。
 *
 * 两条路最后都交给官方 `A2uiSurface` 和我们自己的 catalog 渲染，所以"换 agent"
 * 不会牵动任何渲染代码。
 */
@Composable
fun PosterWallScreen(
    viewModel: FolderDetailViewModel,
    settingsViewModel: PosterWallSettingsViewModel,
    onBack: () -> Unit,
    onPlayVideo: (VideoMediaItem, List<VideoMediaItem>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val remoteEndpoint by settingsViewModel.remoteEndpoint.collectAsStateWithLifecycle()
    val layout by settingsViewModel.layout.collectAsStateWithLifecycle()
    val coroutineScope = rememberCoroutineScope()

    var showEndpointDialog by rememberSaveable { mutableStateOf(false) }
    var isQuerying by rememberSaveable { mutableStateOf(false) }
    // `appliedQuery` is what the agent has been asked for; `draftQuery` is what is being typed.
    // Keeping them apart means the wall only re-requests on submit, not on every keystroke.
    var appliedQuery by rememberSaveable { mutableStateOf("") }
    var draftQuery by rememberSaveable { mutableStateOf("") }

    var editing by rememberSaveable { mutableStateOf(false) }
    // 编辑期改的是草稿，墙实时跟着变；点"保存"才落盘，点"取消"直接丢弃。
    var draftLayout by remember { mutableStateOf(layout) }
    // 存的是**渲染**出来的栏下标（用户点中的那一栏），不是规格里的区块下标。
    var selectedBlock by rememberSaveable { mutableStateOf<Int?>(null) }

    val readyFeed = uiState.mediaFeed as? MediaFeedState.Ready
    val totalCount = readyFeed?.totalCount ?: 0
    val isRemote = remoteEndpoint.isNotBlank()

    // 退出编辑态时把草稿拉回已保存的值，避免下次进入还带着上次没保存的改动。
    LaunchedEffect(layout, editing) {
        if (!editing) draftLayout = layout
    }

    val activeLayout = if (editing) draftLayout else layout
    val renderedSections = remember(draftLayout, readyFeed?.filteredVideos) {
        PosterWallComposer.expand(draftLayout, readyFeed?.filteredVideos.orEmpty())
    }
    // 面板改的是规格区块，用户点的是渲染出来的栏；`ByFolder` 下两者数量不同，必须映射。
    val selectedSection = selectedBlock?.let { renderedSections.getOrNull(it)?.sectionIndex }

    if (showEndpointDialog) {
        PosterWallEndpointDialog(
            currentEndpoint = remoteEndpoint,
            onDismiss = { showEndpointDialog = false },
            onSubmit = { endpoint ->
                settingsViewModel.setRemoteEndpoint(endpoint)
                showEndpointDialog = false
            },
        )
    }

    GyroFloatingPageScaffold(
        modifier = modifier.fillMaxSize(),
        topBarMode = GyroTopBarMode.Immersive,
        contentMaxWidth = GyroAdaptiveWidthDefaults.VideoGridMaxWidth,
        floatingBottomBar = if (editing) {
            {
                PosterWallEditBar(
                    layout = draftLayout,
                    renderedSectionCount = renderedSections.size,
                    selectedSection = selectedSection,
                    onColumnsChange = { columns ->
                        draftLayout = draftLayout.copy(columns = columns)
                    },
                    onSectionChange = { index, section ->
                        draftLayout = draftLayout.copy(
                            sections = draftLayout.sections.mapIndexed { i, existing ->
                                if (i == index) section else existing
                            },
                        )
                    },
                    onReset = {
                        draftLayout = PosterWallLayout.Default
                        selectedBlock = 0
                    },
                    onCancel = {
                        draftLayout = layout
                        selectedBlock = null
                        editing = false
                    },
                    onSave = {
                        settingsViewModel.setLayout(draftLayout)
                        selectedBlock = null
                        editing = false
                    },
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
            }
        } else {
            null
        },
        topBar = {
            if (editing) {
                GyroFloatingTopBar(
                    title = "版式编辑",
                    onBack = {
                        // 返回等于放弃改动：编辑态下"返回"的语义是退出编辑，不是退出页面。
                        draftLayout = layout
                        selectedBlock = null
                        editing = false
                    },
                    subtitle = draftLayout.summary(renderedSections.size, selectedSection),
                )
            } else if (isQuerying) {
                GyroFloatingSearchTopBar(
                    query = draftQuery,
                    onQueryChange = { draftQuery = it },
                    placeholder = stringResource(R.string.poster_wall_query_hint),
                    onBack = {
                        isQuerying = false
                        draftQuery = appliedQuery
                    },
                    onSubmit = { appliedQuery = draftQuery.trim() },
                )
            } else {
                GyroFloatingTopBar(
                    title = stringResource(R.string.poster_wall_title),
                    onBack = onBack,
                    subtitle = when {
                        isRemote && appliedQuery.isNotBlank() -> appliedQuery
                        isRemote -> stringResource(R.string.poster_wall_remote_active)
                        totalCount > 0 -> pluralStringResource(
                            R.plurals.home_video_count,
                            totalCount,
                            totalCount,
                        )
                        else -> null
                    },
                    actions = {
                        // 只有远端模式下"输入"才有意义：本地布局不接受参数。
                        if (isRemote) {
                            GyroFloatingTopBarActionButton(
                                onClick = {
                                    draftQuery = appliedQuery
                                    isQuerying = true
                                },
                                icon = GyroIcons.Search,
                                contentDescription = stringResource(R.string.poster_wall_query_hint),
                            )
                        }
                        // 远端布局由 agent 决定，本地才谈得上"编辑版式"。
                        if (!isRemote) {
                            GyroFloatingTopBarActionButton(
                                onClick = {
                                    draftLayout = layout
                                    // 单栏没有可点的区块，直接选中它，
                                    // 否则面板只能改全局列数，进不去分组/排序。
                                    selectedBlock = if (layout.sections.size == 1) 0 else null
                                    editing = true
                                },
                                icon = GyroIcons.Tune,
                                contentDescription = "版式",
                            )
                        }
                        GyroFloatingTopBarActionButton(
                            onClick = { showEndpointDialog = true },
                            icon = GyroIcons.Link,
                            contentDescription = stringResource(R.string.poster_wall_remote_title),
                        )
                    },
                )
            }
        },
    ) { contentPadding ->
        val layoutDirection = LocalLayoutDirection.current
        val wallPadding = PaddingValues(
            start = contentPadding.calculateStartPadding(layoutDirection) + 16.dp,
            top = contentPadding.calculateTopPadding() + 7.dp,
            end = contentPadding.calculateEndPadding(layoutDirection) + 16.dp,
            bottom = contentPadding.calculateBottomPadding() + 7.dp,
        )

        if (isRemote) {
            RemoteA2uiSurface(
                endpoint = remoteEndpoint,
                query = appliedQuery.ifBlank { null },
                // 远端只能给出 mediaId，能不能点开由宿主决定：这里按 id / uri 回查本地片库，
                // 查不到就静默不响应——agent 不该能凭空造出一个可播放目标。
                onPosterClick = { mediaId ->
                    val target = readyFeed?.filteredVideos?.firstOrNull {
                        it.id.toString() == mediaId || it.uriString == mediaId
                    }
                    if (target != null) {
                        coroutineScope.launch {
                            onPlayVideo(target, viewModel.playbackQueue())
                        }
                    }
                },
                artwork = { url, artworkModifier ->
                    VideoThumbnail(uri = Uri.parse(url), modifier = artworkModifier)
                },
                modifier = Modifier
                    .fillMaxSize()
                    .padding(wallPadding),
            )
        } else {
            when (val feed = uiState.mediaFeed) {
                is MediaFeedState.Loading -> {
                    GyroLoadingState(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(contentPadding),
                    )
                }
                is MediaFeedState.Ready -> {
                    if (feed.filteredVideos.isEmpty()) {
                        GyroEmptyState(
                            icon = GyroIcons.Movie,
                            title = stringResource(R.string.poster_wall_empty_title),
                            description = stringResource(R.string.poster_wall_empty_desc),
                            modifier = Modifier.padding(contentPadding),
                        )
                    } else {
                        MediaPosterWall(
                            items = feed.filteredVideos,
                            onOpen = { videoItem ->
                                coroutineScope.launch {
                                    onPlayVideo(videoItem, viewModel.playbackQueue())
                                }
                            },
                            onLoadMore = { if (feed.hasMore) viewModel.loadMore() },
                            artwork = { url, artworkModifier ->
                                VideoThumbnail(uri = Uri.parse(url), modifier = artworkModifier)
                            },
                            layout = activeLayout,
                            selection = BlockSelection(
                                selectedId = selectedBlock?.let { wallBlockId(it) },
                                enabled = editing,
                                onSelect = { blockId ->
                                    selectedBlock = sectionIndexFromBlockId(blockId)
                                },
                            ),
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(wallPadding)
                                // 编辑面板浮在底部，给内容让出它的高度，否则最后一行被压住。
                                .padding(bottom = if (editing) EDIT_BAR_CLEARANCE else 0.dp),
                        )
                    }
                }
            }
        }
    }
}

/** 端点编辑弹窗。"清空"和"保存空串"是同一个动作：都回到本地布局。 */
@Composable
private fun PosterWallEndpointDialog(
    currentEndpoint: String,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit,
) {
    var draft by remember(currentEndpoint) { mutableStateOf(currentEndpoint) }

    GyroAlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = GyroIcons.Link,
                contentDescription = null,
            )
        },
        title = { Text(text = stringResource(R.string.poster_wall_remote_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(text = stringResource(R.string.poster_wall_remote_desc))
                GyroTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = stringResource(R.string.poster_wall_remote_hint),
                    showClearButton = true,
                )
            }
        },
        confirmButton = {
            GyroButton(
                text = stringResource(R.string.action_save),
                onClick = { onSubmit(draft) },
                height = 38.dp,
                contentPadding = PaddingValues(horizontal = 16.dp),
            )
        },
        dismissButton = {
            GyroButton(
                text = stringResource(R.string.action_clear),
                onClick = { onSubmit("") },
                style = GyroButtonStyle.Outlined,
                height = 38.dp,
                contentPadding = PaddingValues(horizontal = 16.dp),
            )
        },
    )
}

/** 区块 id 形如 `s2-wall`，取中间的下标映射回 `PosterWallLayout.sections`。 */
private fun sectionIndexFromBlockId(blockId: String): Int? =
    blockId.removePrefix("s").substringBefore('-').toIntOrNull()

/**
 * 编辑面板的大致高度，只用于给墙让出避让空间。
 *
 * 不参与面板自身布局：面板高度由内容决定，这里只是一个保守的遮挡补偿。
 */
private val EDIT_BAR_CLEARANCE = 220.dp
