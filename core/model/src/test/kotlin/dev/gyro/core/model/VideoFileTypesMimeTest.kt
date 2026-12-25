package dev.gyro.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoFileTypesMimeTest {

    @Test
    fun videoMimeTypeForFileNameOrNull_mapsKnownVideoContainersCaseInsensitively() {
        assertEquals("video/mp4", VideoFileTypes.videoMimeTypeForFileNameOrNull("clip.MP4"))
        assertEquals("video/mp4", VideoFileTypes.videoMimeTypeForFileNameOrNull("clip.m4v"))
        assertEquals("video/x-matroska", VideoFileTypes.videoMimeTypeForFileNameOrNull("movie.mkv"))
        assertEquals("video/webm", VideoFileTypes.videoMimeTypeForFileNameOrNull("sample.webm"))
        assertEquals("video/mp2t", VideoFileTypes.videoMimeTypeForFileNameOrNull("stream.ts"))
        assertEquals("video/mp2t", VideoFileTypes.videoMimeTypeForFileNameOrNull("stream.m2ts"))
        assertEquals("video/mp2t", VideoFileTypes.videoMimeTypeForFileNameOrNull("stream.mts"))
        assertEquals("video/quicktime", VideoFileTypes.videoMimeTypeForFileNameOrNull("video.mov"))
        assertEquals("video/x-msvideo", VideoFileTypes.videoMimeTypeForFileNameOrNull("legacy.avi"))
        assertEquals("video/x-flv", VideoFileTypes.videoMimeTypeForFileNameOrNull("flash.flv"))
        assertEquals("video/3gpp", VideoFileTypes.videoMimeTypeForFileNameOrNull("phone.3gp"))
        assertEquals("video/x-ms-wmv", VideoFileTypes.videoMimeTypeForFileNameOrNull("win.wmv"))
        assertNull(VideoFileTypes.videoMimeTypeForFileNameOrNull("playlist.m3u8"))
        assertNull(VideoFileTypes.videoMimeTypeForFileNameOrNull("notes.txt"))
        assertNull(VideoFileTypes.videoMimeTypeForFileNameOrNull("no_extension"))
    }
}
