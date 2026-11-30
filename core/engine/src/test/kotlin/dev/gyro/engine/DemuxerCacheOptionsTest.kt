package dev.gyro.engine

import android.content.Context
import android.content.ContextWrapper
import dev.gyro.core.testing.fakes.FakeMpvNativeBridge
import dev.gyro.engine.api.media.MediaItem
import dev.gyro.engine.media.MediaResourceResolver
import dev.gyro.engine.media.NativeFileDescriptor
import dev.gyro.engine.media.ResolvedMediaSource
import kotlinx.coroutines.Dispatchers
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DemuxerCacheOptionsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `cache sizing travels with loadfile instead of global writes`() {
        val filesDir = tempFolder.newFolder("cache_options")
        val context = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = filesDir
        }
        val bridge = FakeMpvNativeBridge()
        val engine = GyroPlayerEngine(context = context, bridge = bridge)
        try {
            engine.warmUp()
            engine.attachSurface(Any())
            engine.load("file:///tmp/movie.mp4")

            val loadfile = bridge.findCommands("loadfile").single()
            val mergedOptions = loadfile.lastOrNull().orEmpty()
            assertTrue(
                "expected demuxer cache options in '$mergedOptions'",
                mergedOptions.contains("demuxer-max-bytes=") &&
                    mergedOptions.contains("demuxer-max-back-bytes=") &&
                    mergedOptions.contains("demuxer-readahead-secs="),
            )

            // Global property writes would also hit the previous file's demuxer; the per-load value
            // must only exist in this loadfile's option list (pre-init defaults stay untouched).
            assertFalse(bridge.properties.containsKey("demuxer-max-bytes"))
        } finally {
            engine.release()
        }
    }

    @Test
    fun `content loads carry cache options too`() {
        val filesDir = tempFolder.newFolder("content_cache_options")
        val context = object : ContextWrapper(null) {
            override fun getApplicationContext(): Context = this
            override fun getFilesDir(): File = filesDir
        }
        val bridge = FakeMpvNativeBridge()
        val resolver = object : MediaResourceResolver {
            override suspend fun resolve(item: MediaItem): ResolvedMediaSource =
                ResolvedMediaSource(item.target, NativeFileDescriptor { 88 })
        }
        val engine = GyroPlayerEngine(
            context = context,
            bridge = bridge,
            ioDispatcher = Dispatchers.Unconfined,
            defaultDispatcher = Dispatchers.Unconfined,
            resolver = resolver,
        )
        try {
            engine.warmUp()
            engine.attachSurface(Any())
            engine.load("content://media/external/video/88")

            val mergedOptions = bridge.findCommands("loadfile").single().lastOrNull().orEmpty()
            assertTrue(
                "expected demuxer cache options on content:// load, got '$mergedOptions'",
                mergedOptions.contains("demuxer-max-bytes="),
            )
        } finally {
            engine.release()
        }
    }
}
