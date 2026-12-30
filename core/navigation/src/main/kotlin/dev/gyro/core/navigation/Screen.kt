package dev.gyro.core.navigation

import android.net.Uri
import androidx.core.net.toUri
import androidx.navigation3.runtime.NavKey
import dev.gyro.core.model.FolderId
import dev.gyro.core.model.RemoteSourceType
import dev.gyro.core.model.SearchScope
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/**
 * Custom serializer for Android [Uri] to support Navigation 3 backstack serialization.
 */
object UriSerializer : KSerializer<Uri> {
    override val descriptor = PrimitiveSerialDescriptor("android.net.Uri", PrimitiveKind.STRING)

    @Volatile
    var uriParser: (String) -> Uri = { str -> str.toUri() }

    override fun serialize(encoder: Encoder, value: Uri) {
        encoder.encodeString(value.toString())
    }

    override fun deserialize(decoder: Decoder): Uri {
        return uriParser(decoder.decodeString())
    }
}

/** Initial tab destination for [Screen.History]. */
@Serializable
enum class HistoryTab {
    PLAYBACK,
    BROWSER,
}

/** Initial filter chip for the playback tab of [Screen.History]. */
@Serializable
enum class HistoryPlaybackFilter {
    ALL,
    LOCAL,
    REMOTE,
}

/**
 * Gyro 全局类型安全页面路由定义 (Navigation 3)
 */
@Serializable
sealed interface Screen : NavKey {

    /** 首页「本地」一级目的地。 */
    @Serializable
    data object Local : Screen

    /** 首页「网络」一级目的地。 */
    @Serializable
    data object Network : Screen

    /** 首页「播单」一级目的地。 */
    @Serializable
    data object Playlist : Screen

    @Serializable
    data class Player(
        @Serializable(with = UriSerializer::class)
        val uri: Uri
    ) : Screen

    @Serializable
    data object Settings : Screen

    @Serializable
    data object FolderManagement : Screen

    @Serializable
    data object StorageManagement : Screen

    @Serializable
    data object BackupRestore : Screen

    @Serializable
    data object About : Screen

    @Serializable
    data object Diagnostics : Screen

    @Serializable
    data object DebugMenu : Screen

    @Serializable
    data object MpvConfigEditor : Screen

    @Serializable
    data object GestureSettings : Screen

    @Serializable
    data object VideoRenderingSettings : Screen

    @Serializable
    data object AudioSettings : Screen

    @Serializable
    data object SubtitleSettings : Screen

    @Serializable
    data object DanmakuSettings : Screen

    /** 自定义字幕字体的独立管理页。 */
    @Serializable
    data object SubtitleFonts : Screen

    @Serializable
    data object OnlineSubtitleSources : Screen

    @Serializable
    data object AiSubtitleSettings : Screen

    /** 远程来源目录浏览页（SMB / WebDAV）；[initialPath] 用于收藏夹的目录快捷方式直达。 */
    @Serializable
    data class RemoteBrowser(
        val sourceId: String,
        val initialPath: String? = null,
    ) : Screen

    /**
     * 远程来源编辑页；[sourceId] 为 null 表示新增，[initialType] 只对新增生效。
     * [browseAfterSave] 为 false 时新建保存后返回上一页（备份页），为 true 时直接进入远程浏览。
     */
    @Serializable
    data class RemoteSourceEditor(
        val sourceId: String? = null,
        val initialType: RemoteSourceType? = null,
        val browseAfterSave: Boolean = true,
    ) : Screen

    /** 播放历史与浏览历史独立浏览页。 */
    @Serializable
    data class History(
        val initialTab: HistoryTab = HistoryTab.PLAYBACK,
        val initialFilter: HistoryPlaybackFilter = HistoryPlaybackFilter.ALL,
    ) : Screen

    /** Offline download center (queue, progress and completed files). */
    @Serializable
    data object Downloads : Screen

    /** Built-in web browser and media sniffer screen. */
    @Serializable
    data class Browser(
        val initialUrl: String? = null,
    ) : Screen

    /** 本地播单虚拟目录页（汇总设备上自动扫描到的 M3U/M3U8/PLS 播单）。 */
    @Serializable
    data object LocalPlaylists : Screen

    /** 本地文件夹详情页（浏览指定 [FolderId] 下的全部视频；为 null 表示全部视频）。 */
    @Serializable
    data class FolderDetail(
        val folderId: FolderId? = null,
    ) : Screen

    /**
     * 统一搜索页。搜索域由入口决定，页面内不再切换：
     * 首页「本地」进 [SearchScope.LOCAL]，收藏播单进 [SearchScope.PLAYLIST]；[initialFolder] 非空时把本地检索预选到该目录（文件夹内部搜索）。
     */
    @Serializable
    data class Search(
        val initialFolder: FolderId? = null,
        val scope: SearchScope = SearchScope.LOCAL,
    ) : Screen

    /** 合集详情页（浏览指定合集/子合集下的全部条目）。 */
    @Serializable
    data class CollectionDetail(
        val folderId: String,
        val title: String,
    ) : Screen
}

/** 是否为首页三大一级目的地（本地 / 网络 / 播单）。 */
val Screen.isHomeDestination: Boolean
    get() = this is Screen.Local || this is Screen.Network || this is Screen.Playlist
