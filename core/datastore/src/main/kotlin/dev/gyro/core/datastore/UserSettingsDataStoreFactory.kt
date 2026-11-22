package dev.gyro.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStoreFile
import dev.gyro.core.model.UserSettings
import java.io.File
import kotlinx.coroutines.CoroutineScope

object UserSettingsDataStoreFactory {
    private const val DATASTORE_FILE = "user_settings.json"

    init {
        // In local JVM unit tests running on Windows host, android.os.Build.VERSION.SDK_INT is 0
        // (default stub from android.jar). DataStore's File.atomicMoveTo checks SDK_INT >= 26
        // to use Files.move(REPLACE_EXISTING); when 0, it falls back to File.renameTo which fails
        // on Windows if the target exists. Ensure SDK_INT reflects minSdk (>= 29) on JVM.
        try {
            if (android.os.Build.VERSION.SDK_INT == 0) {
                val field = android.os.Build.VERSION::class.java.getField("SDK_INT")
                val unsafeField = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply {
                    isAccessible = true
                }
                val unsafe = unsafeField.get(null)
                val putInt = unsafe.javaClass.getMethod("putInt", Any::class.java, Long::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                val staticFieldBase = unsafe.javaClass.getMethod("staticFieldBase", java.lang.reflect.Field::class.java)
                val staticFieldOffset = unsafe.javaClass.getMethod("staticFieldOffset", java.lang.reflect.Field::class.java)

                val base = staticFieldBase.invoke(unsafe, field)
                val offset = staticFieldOffset.invoke(unsafe, field) as Long
                putInt.invoke(unsafe, base, offset, 34)
            }
        } catch (_: Throwable) {
        }
    }

    fun create(
        context: Context,
        scope: CoroutineScope,
    ): DataStore<UserSettings> =
        createForFile(context.dataStoreFile(DATASTORE_FILE), scope)

    fun createForFile(
        file: File,
        scope: CoroutineScope,
    ): DataStore<UserSettings> =
        DataStoreFactory.create(
            serializer = UserSettingsSerializer,
            // A corrupt file must not block startup: resetting to defaults loses preferences, while
            // throwing here would crash every launch (the repository only catches IOException).
            corruptionHandler = ReplaceFileCorruptionHandler { UserSettings() },
            scope = scope,
            produceFile = { file },
        )

    fun createInMemory(
        initialSettings: UserSettings = UserSettings(),
        scope: CoroutineScope,
    ): DataStore<UserSettings> {
        val tempFile = File.createTempFile("settings_test", ".json").apply {
            deleteOnExit()
            outputStream().use {
                kotlinx.coroutines.runBlocking {
                    UserSettingsSerializer.writeTo(initialSettings, it)
                }
            }
        }
        return createForFile(tempFile, scope)
    }
}
