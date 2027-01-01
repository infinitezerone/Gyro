package dev.gyro.core.designsystem.icon

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import dev.gyro.core.designsystem.R

/**
 * The single icon set for the app, sourced from Material Symbols Rounded.
 *
 * All icons are stored as standard Android VectorDrawable XML (`res/drawable/ic_*.xml`):
 * - every axis is unified to `style=rounded`, `fill=1` (solid), `wght=500` (bold) and `grade=0`;
 *   the off state provides a `fill=0` outline variant (e.g. [SubtitlesOutline]).
 * - all use a `24dp` canvas and a `960x960` viewBox with `fillColor="#FFFFFFFF"`, relying on no `?attr/`
 *   or other platform theme attributes, so Compose `Icon(tint = ...)` tinting and IDE live preview work, and direct migration to
 *   KMP / Compose Multiplatform `composeResources` stays easy.
 * - directional icons declare `android:autoMirrored="true"` in XML, mirroring automatically in RTL languages.
 * - system-level APIs (e.g. PiP `RemoteAction`) can reference the `@DrawableRes` entries in [GyroIcons.Res] directly.
 */
object GyroIcons {

    /** `@DrawableRes` index for system-level APIs (e.g. PiP `RemoteAction`, notifications or shortcuts). */
    object Res {
        // region Playback controls
        /** Material Symbols `play_arrow` · fill=1 · wght=500 */
        @DrawableRes val Play: Int = R.drawable.ic_play

        /** Material Symbols `pause` · fill=1 · wght=500 */
        @DrawableRes val Pause: Int = R.drawable.ic_pause

        /** Material Symbols `replay` · fill=1 · wght=500 */
        @DrawableRes val Replay: Int = R.drawable.ic_replay

        /** Material Symbols `history` · fill=1 · wght=500 */
        @DrawableRes val History: Int = R.drawable.ic_history

        /** Material Symbols `skip_next` · fill=1 · wght=500 */
        @DrawableRes val SkipNext: Int = R.drawable.ic_skip_next

        /** Material Symbols `fast_rewind` · fill=1 · wght=500 */
        @DrawableRes val FastRewind: Int = R.drawable.ic_fast_rewind

        /** Material Symbols `fast_forward` · fill=1 · wght=500 */
        @DrawableRes val FastForward: Int = R.drawable.ic_fast_forward

        /** Material Symbols `repeat` · fill=1 · wght=500 · autoMirrored */
        @DrawableRes val Repeat: Int = R.drawable.ic_repeat

        /** Material Symbols `repeat_one` · fill=1 · wght=500 · autoMirrored */
        @DrawableRes val RepeatOne: Int = R.drawable.ic_repeat_one
        // endregion

        // region Player overlays
        /** Material Symbols `fullscreen` · fill=1 · wght=500 */
        @DrawableRes val FullscreenEnter: Int = R.drawable.ic_fullscreen_enter

        /** Material Symbols `fullscreen_exit` · fill=1 · wght=500 */
        @DrawableRes val FullscreenExit: Int = R.drawable.ic_fullscreen_exit

        /** Material Symbols `lock` · fill=1 · wght=500 */
        @DrawableRes val Lock: Int = R.drawable.ic_lock

        /** Material Symbols `lock_open` · fill=1 · wght=500 */
        @DrawableRes val LockOpen: Int = R.drawable.ic_lock_open

        /** Material Symbols `photo_camera` · fill=1 · wght=500 */
        @DrawableRes val Screenshot: Int = R.drawable.ic_screenshot

        /** Material Symbols `pip` · fill=1 · wght=500 */
        @DrawableRes val Pip: Int = R.drawable.ic_pip

        /** Material Symbols `cast` · fill=1 · wght=500 */
        @DrawableRes val Cast: Int = R.drawable.ic_cast
        // endregion

        // region Gesture feedback and timer/sync
        /** Material Symbols `light_mode` · fill=1 · wght=500 */
        @DrawableRes val Brightness: Int = R.drawable.ic_brightness

        /** Material Symbols `volume_up` · fill=1 · wght=500 · autoMirrored */
        @DrawableRes val VolumeHigh: Int = R.drawable.ic_volume_high

        /** Material Symbols `volume_down` · fill=1 · wght=500 · autoMirrored */
        @DrawableRes val VolumeLow: Int = R.drawable.ic_volume_low

        /** Material Symbols `volume_off` · fill=1 · wght=500 · autoMirrored */
        @DrawableRes val VolumeMute: Int = R.drawable.ic_volume_mute

        /** Material Symbols `bedtime` · fill=1 · wght=500 */
        @DrawableRes val SleepTimer: Int = R.drawable.ic_sleep_timer

        /** Material Symbols `sync` · fill=1 · wght=500 */
        @DrawableRes val Sync: Int = R.drawable.ic_sync
        // endregion

        // region Navigation and common actions
        /** Material Symbols `arrow_back_ios_new` · fill=1 · wght=500 · autoMirrored */
        @DrawableRes val Back: Int = R.drawable.ic_back

        /** Material Symbols `more_horiz` · fill=1 · wght=500 */
        @DrawableRes val More: Int = R.drawable.ic_more

        /** Material Symbols `more_vert` · fill=1 · wght=500 */
        @DrawableRes val MoreVert: Int = R.drawable.ic_more_vert

        /** Material Symbols `arrow_forward_ios` · fill=1 · wght=500 · autoMirrored */
        @DrawableRes val ChevronRight: Int = R.drawable.ic_chevron_right

        /** Material Symbols `close` · fill=1 · wght=500 */
        @DrawableRes val Close: Int = R.drawable.ic_close

        /** Material Symbols `add` · fill=1 · wght=500 */
        @DrawableRes val Add: Int = R.drawable.ic_add

        /** Material Symbols `check` · fill=1 · wght=500 */
        @DrawableRes val Check: Int = R.drawable.ic_check

        /** Material Symbols `search` · fill=1 · wght=500 */
        @DrawableRes val Search: Int = R.drawable.ic_search

        /** Material Symbols `arrow_upward` · fill=1 · wght=500 */
        @DrawableRes val ArrowUpward: Int = R.drawable.ic_arrow_upward

        /** Material Symbols `arrow_downward` · fill=1 · wght=500 */
        @DrawableRes val ArrowDownward: Int = R.drawable.ic_arrow_downward

        /** Material Symbols `unfold_more` · fill=1 · wght=500 */
        @DrawableRes val UnfoldMore: Int = R.drawable.ic_unfold_more

        /** Material Symbols `refresh` · fill=1 · wght=500 */
        @DrawableRes val Refresh: Int = R.drawable.ic_refresh

        /** Material Symbols `restart_alt` · fill=1 · wght=500 */
        @DrawableRes val RestartAlt: Int = R.drawable.ic_restart_alt

        /** Material Symbols `help` · fill=1 · wght=500 · autoMirrored */
        @DrawableRes val Help: Int = R.drawable.ic_help

        /** Material Symbols `error` · fill=1 · wght=500 */
        @DrawableRes val Error: Int = R.drawable.ic_error

        /** Material Symbols `settings` · fill=1 · wght=500 */
        @DrawableRes val Settings: Int = R.drawable.ic_settings

        /** Material Symbols `link` · fill=1 · wght=500 */
        @DrawableRes val Link: Int = R.drawable.ic_link

        /** Material Symbols `language` / `public` · fill=0 · wght=500 */
        @DrawableRes val Globe: Int = R.drawable.ic_globe

        /** Material Symbols `language` / `public` · fill=1 solid variant */
        @DrawableRes val GlobeFilled: Int = R.drawable.ic_globe_filled

        /** Material Symbols `cloud` · fill=1 · wght=500 */
        @DrawableRes val Cloud: Int = R.drawable.ic_cloud

        /** Material Symbols `cloud` · fill=0 · wght=500 */
        @DrawableRes val CloudOutline: Int = R.drawable.ic_cloud_outline
        // endregion

        // region Files and editor
        /** Material Symbols `folder` · fill=1 · wght=500 */
        @DrawableRes val Folder: Int = R.drawable.ic_folder

        /** Material Symbols `folder` · fill=0 · wght=500 (unselected state) */
        @DrawableRes val FolderOutline: Int = R.drawable.ic_folder_outline

        /** Material Symbols `folder_open` · fill=1 · wght=500 */
        @DrawableRes val FolderOpen: Int = R.drawable.ic_folder_open

        /** Material Symbols `folder_off` · fill=1 · wght=500 */
        @DrawableRes val FolderOff: Int = R.drawable.ic_folder_off

        /** Material Symbols `create_new_folder` · fill=1 · wght=500 */
        @DrawableRes val CreateNewFolder: Int = R.drawable.ic_create_new_folder

        /** Material Symbols `star` · fill=1 · wght=500 */
        @DrawableRes val Star: Int = R.drawable.ic_star

        /** Material Symbols `grid_view` · fill=1 · wght=500 */
        @DrawableRes val GridView: Int = R.drawable.ic_grid_view

        /** Material Symbols `view_list` · fill=1 · wght=500 · autoMirrored */
        @DrawableRes val ViewList: Int = R.drawable.ic_view_list

        /** Material Symbols `visibility` · fill=1 · wght=500 */
        @DrawableRes val Visibility: Int = R.drawable.ic_visibility

        /** Material Symbols `visibility_off` · fill=1 · wght=500 */
        @DrawableRes val VisibilityOff: Int = R.drawable.ic_visibility_off

        /** Material Symbols `delete` · fill=1 · wght=500 */
        @DrawableRes val Delete: Int = R.drawable.ic_delete

        /** Material Symbols `save` · fill=1 · wght=500 */
        @DrawableRes val Save: Int = R.drawable.ic_save

        /** Material Symbols `content_copy` · fill=1 · wght=500 */
        @DrawableRes val ContentCopy: Int = R.drawable.ic_content_copy

        /** Material Symbols `edit` · fill=1 · wght=500 */
        @DrawableRes val Edit: Int = R.drawable.ic_edit

        /** Material Symbols `screen_rotation` · fill=1 · wght=500 */
        @DrawableRes val ScreenRotation: Int = R.drawable.ic_screen_rotation

        /** Material Symbols `flip` · fill=1 · wght=500 */
        @DrawableRes val Flip: Int = R.drawable.ic_flip
        // endregion

        // region Audio/video parameters
        /** Material Symbols `closed_caption` · fill=1 · wght=500 (subtitles on state) */
        @DrawableRes val Subtitles: Int = R.drawable.ic_subtitles

        /** Material Symbols `closed_caption` · fill=0 · wght=500 (switch off state) */
        @DrawableRes val SubtitlesOutline: Int = R.drawable.ic_subtitles_outline

        /** Custom: Material Symbols `closed_caption` rounded frame with the 'dan' glyph from Noto Sans SC Medium (OFL) outlined · fill=1 */
        @DrawableRes val Danmaku: Int = R.drawable.ic_danmaku

        /** Material Symbols `playlist_play` · fill=1 · wght=500 · autoMirrored */
        @DrawableRes val PlaylistPlay: Int = R.drawable.ic_playlist_play

        /** Material Symbols `subscriptions` · fill=1 · wght=500 */
        @DrawableRes val Subscriptions: Int = R.drawable.ic_subscriptions

        /** Material Symbols `subscriptions` · fill=0 · wght=500 */
        @DrawableRes val SubscriptionsOutline: Int = R.drawable.ic_subscriptions_outline

        /** Material Symbols `headphones` · fill=1 · wght=500 */
        @DrawableRes val Headphones: Int = R.drawable.ic_headphones

        /** Material Symbols `music_note` · fill=1 · wght=500 */
        @DrawableRes val AudioTrack: Int = R.drawable.ic_audio_track

        /** Material Symbols `graphic_eq` · fill=1 · wght=500 */
        @DrawableRes val GraphicEq: Int = R.drawable.ic_graphic_eq

        /** Material Symbols `tune` · fill=1 · wght=500 */
        @DrawableRes val Tune: Int = R.drawable.ic_tune

        /** Material Symbols `speed` · fill=1 · wght=500 */
        @DrawableRes val Speed: Int = R.drawable.ic_speed

        /** Material Symbols `auto_awesome` · fill=1 · wght=500 */
        @DrawableRes val AutoAwesome: Int = R.drawable.ic_auto_awesome

        /** Material Symbols `tonality` · fill=1 · wght=500 */
        @DrawableRes val ColorTone: Int = R.drawable.ic_color_tone

        /** Material Symbols `info` · fill=1 · wght=500 */
        @DrawableRes val Info: Int = R.drawable.ic_info

        /** Material Symbols `monitoring` · fill=1 · wght=500 */
        @DrawableRes val Monitoring: Int = R.drawable.ic_monitoring

        /** Material Symbols `video_library` · fill=1 · wght=500 */
        @DrawableRes val VideoLibrary: Int = R.drawable.ic_video_library

        /** Material Symbols `movie` · fill=1 · wght=500 */
        @DrawableRes val Movie: Int = R.drawable.ic_movie

        /** Material Symbols `fit_screen` · fill=1 · wght=500 */
        @DrawableRes val FitScreen: Int = R.drawable.ic_fit_screen

        /** Material Symbols `share` · fill=1 · wght=500 */
        @DrawableRes val Share: Int = R.drawable.ic_share

        /** Material Symbols `open_in_new` · fill=1 · wght=500 */
        @DrawableRes val OpenInNew: Int = R.drawable.ic_open_in_new

        /** Material Symbols `download` · fill=1 · wght=500 */
        @DrawableRes val Download: Int = R.drawable.ic_download

        /** Material Symbols `drive_file_move` · fill=1 · wght=500 · autoMirrored */
        @DrawableRes val DriveFileMove: Int = R.drawable.ic_drive_file_move

        /** Material Symbols `file_save` · fill=1 · wght=500 */
        @DrawableRes val FileSave: Int = R.drawable.ic_file_save

        /** Material Symbols `light_mode` · fill=0 · wght=500 */
        @DrawableRes val LightModeOutline: Int = R.drawable.ic_light_mode_outline

        /** Material Symbols `bedtime` · fill=0 · wght=500 */
        @DrawableRes val SleepTimerOutline: Int = R.drawable.ic_sleep_timer_outline

        /** Material Symbols `home` · fill=1 · wght=500 */
        @DrawableRes val Home: Int = R.drawable.ic_home

        /** Material Symbols `radar` · fill=1 · wght=500 */
        @DrawableRes val Radar: Int = R.drawable.ic_radar

        /** Material Symbols `desktop_windows` · fill=0 · wght=500 */
        @DrawableRes val DesktopWindows: Int = R.drawable.ic_desktop_windows
        // endregion
    }

    // region Playback controls

    val Play: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Play)

    val Pause: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Pause)

    val Replay: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Replay)

    val History: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.History)

    val SkipNext: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.SkipNext)

    val FastRewind: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.FastRewind)

    val FastForward: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.FastForward)

    val Repeat: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Repeat)

    val RepeatOne: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.RepeatOne)

    // endregion

    // region Player overlays

    val FullscreenEnter: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.FullscreenEnter)

    val FullscreenExit: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.FullscreenExit)

    val Lock: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Lock)

    val LockOpen: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.LockOpen)

    val Screenshot: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Screenshot)

    val Pip: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Pip)

    val Cast: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Cast)

    // endregion

    // region Gesture feedback and timer/sync

    val Brightness: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Brightness)

    val VolumeHigh: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.VolumeHigh)

    val VolumeLow: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.VolumeLow)

    val VolumeMute: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.VolumeMute)

    val SleepTimer: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.SleepTimer)

    val Sync: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Sync)

    // endregion

    // region Navigation and common actions

    val Back: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Back)

    val More: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.More)

    val MoreVert: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.MoreVert)

    val ChevronRight: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.ChevronRight)

    val Close: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Close)

    val Add: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Add)

    val Check: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Check)

    val Search: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Search)

    val ArrowUpward: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.ArrowUpward)

    val ArrowDownward: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.ArrowDownward)

    val UnfoldMore: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.UnfoldMore)

    val Refresh: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Refresh)

    val RestartAlt: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.RestartAlt)

    val Help: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Help)

    val Error: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Error)

    val Settings: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Settings)

    val Link: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Link)

    val Globe: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Globe)

    val GlobeFilled: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.GlobeFilled)

    val Cloud: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Cloud)

    val CloudOutline: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.CloudOutline)

    // endregion

    // region Files and editor

    val Folder: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Folder)

    val FolderOutline: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.FolderOutline)

    val FolderOpen: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.FolderOpen)

    val FolderOff: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.FolderOff)

    val CreateNewFolder: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.CreateNewFolder)

    val Star: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Star)

    val GridView: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.GridView)

    val ViewList: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.ViewList)

    val Visibility: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Visibility)

    val VisibilityOff: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.VisibilityOff)

    val Delete: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Delete)

    val Save: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Save)

    val ContentCopy: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.ContentCopy)

    val Edit: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Edit)

    // endregion

    // region Audio/video parameters

    val Subtitles: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Subtitles)

    val SubtitlesOutline: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.SubtitlesOutline)

    val Danmaku: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Danmaku)

    val PlaylistPlay: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.PlaylistPlay)

    val Subscriptions: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Subscriptions)

    val SubscriptionsOutline: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.SubscriptionsOutline)

    val Headphones: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Headphones)

    val AudioTrack: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.AudioTrack)

    val GraphicEq: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.GraphicEq)

    val Tune: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Tune)

    val Speed: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Speed)

    val AutoAwesome: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.AutoAwesome)

    val ColorTone: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.ColorTone)

    val Info: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Info)

    val Monitoring: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Monitoring)

    val VideoLibrary: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.VideoLibrary)

    val Movie: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Movie)

    val FitScreen: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.FitScreen)

    val ScreenRotation: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.ScreenRotation)

    val Flip: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Flip)

    val Share: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Share)

    val OpenInNew: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.OpenInNew)

    val Download: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Download)

    val DriveFileMove: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.DriveFileMove)

    val FileSave: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.FileSave)

    val LightModeOutline: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.LightModeOutline)

    val SleepTimerOutline: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.SleepTimerOutline)

    val Home: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Home)

    val Radar: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.Radar)

    val DesktopWindows: ImageVector
        @Composable get() = ImageVector.vectorResource(Res.DesktopWindows)

    // endregion

    internal val allDrawableNames: List<String> = listOf(
        "ic_play",
        "ic_pause",
        "ic_replay",
        "ic_history",
        "ic_skip_next",
        "ic_fast_rewind",
        "ic_fast_forward",
        "ic_repeat",
        "ic_repeat_one",
        "ic_fullscreen_enter",
        "ic_fullscreen_exit",
        "ic_lock",
        "ic_lock_open",
        "ic_screenshot",
        "ic_pip",
        "ic_cast",
        "ic_brightness",
        "ic_volume_high",
        "ic_volume_low",
        "ic_volume_mute",
        "ic_sleep_timer",
        "ic_sync",
        "ic_back",
        "ic_more",
        "ic_more_vert",
        "ic_chevron_right",
        "ic_close",
        "ic_add",
        "ic_check",
        "ic_search",
        "ic_arrow_upward",
        "ic_arrow_downward",
        "ic_unfold_more",
        "ic_refresh",
        "ic_restart_alt",
        "ic_help",
        "ic_error",
        "ic_settings",
        "ic_folder",
        "ic_folder_open",
        "ic_folder_off",
        "ic_create_new_folder",
        "ic_star",
        "ic_visibility",
        "ic_visibility_off",
        "ic_delete",
        "ic_save",
        "ic_content_copy",
        "ic_edit",
        "ic_subtitles",
        "ic_subtitles_outline",
        "ic_danmaku",
        "ic_playlist_play",
        "ic_headphones",
        "ic_audio_track",
        "ic_graphic_eq",
        "ic_tune",
        "ic_speed",
        "ic_auto_awesome",
        "ic_color_tone",
        "ic_info",
        "ic_monitoring",
        "ic_video_library",
        "ic_movie",
        "ic_fit_screen",
        "ic_screen_rotation",
        "ic_flip",
        "ic_link",
        "ic_globe",
        "ic_globe_filled",
        "ic_cloud",
        "ic_cloud_outline",
        "ic_folder_outline",
        "ic_subscriptions",
        "ic_subscriptions_outline",
        "ic_grid_view",
        "ic_view_list",
        "ic_share",
        "ic_open_in_new",
        "ic_download",
        "ic_drive_file_move",
        "ic_file_save",
        "ic_light_mode_outline",
        "ic_sleep_timer_outline",
        "ic_home",
        "ic_radar",
        "ic_desktop_windows",
    )

    internal val allDrawableIds: List<Int> = listOf(
        Res.Play,
        Res.Pause,
        Res.Replay,
        Res.History,
        Res.SkipNext,
        Res.FastRewind,
        Res.FastForward,
        Res.Repeat,
        Res.RepeatOne,
        Res.FullscreenEnter,
        Res.FullscreenExit,
        Res.Lock,
        Res.LockOpen,
        Res.Screenshot,
        Res.Pip,
        Res.Cast,
        Res.Brightness,
        Res.VolumeHigh,
        Res.VolumeLow,
        Res.VolumeMute,
        Res.SleepTimer,
        Res.Sync,
        Res.Back,
        Res.More,
        Res.MoreVert,
        Res.ChevronRight,
        Res.Close,
        Res.Add,
        Res.Check,
        Res.Search,
        Res.ArrowUpward,
        Res.ArrowDownward,
        Res.UnfoldMore,
        Res.Refresh,
        Res.RestartAlt,
        Res.Help,
        Res.Error,
        Res.Settings,
        Res.Folder,
        Res.FolderOpen,
        Res.FolderOff,
        Res.CreateNewFolder,
        Res.Star,
        Res.Visibility,
        Res.VisibilityOff,
        Res.Delete,
        Res.Save,
        Res.ContentCopy,
        Res.Edit,
        Res.Subtitles,
        Res.SubtitlesOutline,
        Res.Danmaku,
        Res.PlaylistPlay,
        Res.Headphones,
        Res.AudioTrack,
        Res.GraphicEq,
        Res.Tune,
        Res.Speed,
        Res.AutoAwesome,
        Res.ColorTone,
        Res.Info,
        Res.Monitoring,
        Res.VideoLibrary,
        Res.Movie,
        Res.FitScreen,
        Res.ScreenRotation,
        Res.Flip,
        Res.Link,
        Res.Globe,
        Res.GlobeFilled,
        Res.Cloud,
        Res.CloudOutline,
        Res.FolderOutline,
        Res.Subscriptions,
        Res.SubscriptionsOutline,
        Res.GridView,
        Res.ViewList,
        Res.Share,
        Res.OpenInNew,
        Res.Download,
        Res.DriveFileMove,
        Res.FileSave,
        Res.LightModeOutline,
        Res.SleepTimerOutline,
        Res.Home,
        Res.Radar,
        Res.DesktopWindows,
    )
}


