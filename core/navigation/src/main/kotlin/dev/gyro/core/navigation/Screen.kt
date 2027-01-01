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

/** Initial filter chip for [Screen.History]. */
@Serializable
enum class HistoryPlaybackFilter {
    ALL,
    LOCAL,
    REMOTE,
}

/** Gyro global type-safe screen route definitions (Navigation 3) */
@Serializable
sealed interface Screen : NavKey {

    /** Home 'Local' top-level destination. */
    @Serializable
    data object Local : Screen

    /** Home 'Network' top-level destination. */
    @Serializable
    data object Network : Screen

    /** Home 'Playlists' top-level destination. */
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

    /** Standalone management page for custom subtitle fonts. */
    @Serializable
    data object SubtitleFonts : Screen

    @Serializable
    data object OnlineSubtitleSources : Screen

    @Serializable
    data object AiSubtitleSettings : Screen

    /** Remote source directory browser (SMB / WebDAV); [initialPath] jumps straight to a folder shortcut target. */
    @Serializable
    data class RemoteBrowser(
        val sourceId: String,
        val initialPath: String? = null,
    ) : Screen

        /**
     * Remote source editor page; [sourceId] null means new, and [initialType] only applies to new sources.
     * [browseAfterSave] false returns to the previous page after saving (backup page); true goes straight to remote browsing.
     */
    @Serializable
    data class RemoteSourceEditor(
        val sourceId: String? = null,
        val initialType: RemoteSourceType? = null,
        val browseAfterSave: Boolean = true,
    ) : Screen

    /** Standalone playback history page. */
    @Serializable
    data class History(
        val initialFilter: HistoryPlaybackFilter = HistoryPlaybackFilter.ALL,
    ) : Screen

    /** Standalone visit history page for browsing discoveries. */
    @Serializable
    data object BrowserHistory : Screen

    /** Offline download center (queue, progress and completed files). */
    @Serializable
    data object Downloads : Screen

    /** Built-in web browser and media sniffer screen. */
    @Serializable
    data class Browser(
        val initialUrl: String? = null,
    ) : Screen

    /** Local playlist virtual directory page (aggregates M3U/M3U8/PLS playlists auto-discovered on the device). */
    @Serializable
    data object LocalPlaylists : Screen

    /** Local folder detail page (browses all videos under [FolderId]; null means all videos). */
    @Serializable
    data class FolderDetail(
        val folderId: FolderId? = null,
    ) : Screen

        /**
     * Unified search page. The search domain is decided by the entry point and not switched in-page:
     * Home 'Local' enters [SearchScope.LOCAL], favorites/playlists enter [SearchScope.PLAYLIST]; a non-null [initialFolder] preselects that folder for local search (in-folder search).
     */
    @Serializable
    data class Search(
        val initialFolder: FolderId? = null,
        val scope: SearchScope = SearchScope.LOCAL,
    ) : Screen

    /** Collection detail page (browses all items under a collection/sub-collection). */
    @Serializable
    data class CollectionDetail(
        val folderId: String,
        val title: String,
    ) : Screen
}

/** Whether this is one of the three top-level home destinations (Local / Network / Playlists). */
val Screen.isHomeDestination: Boolean
    get() = this is Screen.Local || this is Screen.Network || this is Screen.Playlist
