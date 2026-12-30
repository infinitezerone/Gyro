package dev.gyro.core.data.repository

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.model.BrowserSessionSnapshot
import dev.gyro.core.model.BrowserTabSnapshot
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * Persists open browser tabs and active tab selection across process restarts.
 */
interface BrowserSessionStore {

    suspend fun loadSession(): BrowserSessionSnapshot?

    suspend fun saveSession(snapshot: BrowserSessionSnapshot)

    suspend fun clearSession()
}

@Singleton
class DefaultBrowserSessionStore(
    private val sessionFile: File,
    private val ioDispatcher: CoroutineDispatcher,
) : BrowserSessionStore {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        @Dispatcher(GyroDispatchers.IO) ioDispatcher: CoroutineDispatcher,
    ) : this(File(context.filesDir, SESSION_FILE_NAME), ioDispatcher)

    private val sessionMutex = Mutex()

    override suspend fun loadSession(): BrowserSessionSnapshot? = withContext(ioDispatcher) {
        sessionMutex.withLock {
            if (!sessionFile.isFile) return@withLock null
            runCatching {
                val raw = sessionFile.readText(Charsets.UTF_8)
                decodeSession(raw)
            }.getOrNull()
        }
    }

    override suspend fun saveSession(snapshot: BrowserSessionSnapshot) = withContext(ioDispatcher) {
        sessionMutex.withLock {
            if (snapshot.tabs.isEmpty()) {
                clearSessionLocked()
                return@withLock
            }
            val parent = sessionFile.parentFile
            if (parent != null && !parent.exists()) {
                parent.mkdirs()
            }
            val tempFile = File(parent ?: sessionFile.absoluteFile.parentFile, "${sessionFile.name}.tmp")
            val encoded = encodeSession(snapshot)
            runCatching {
                tempFile.writeText(encoded, Charsets.UTF_8)
                if (!tempFile.renameTo(sessionFile)) {
                    sessionFile.writeText(encoded, Charsets.UTF_8)
                    tempFile.delete()
                }
            }.onFailure {
                tempFile.delete()
            }
            Unit
        }
    }

    override suspend fun clearSession() = withContext(ioDispatcher) {
        sessionMutex.withLock {
            clearSessionLocked()
        }
    }

    private fun clearSessionLocked() {
        val tempFile = File(sessionFile.parentFile, "${sessionFile.name}.tmp")
        tempFile.delete()
        sessionFile.delete()
    }

    private fun encodeSession(snapshot: BrowserSessionSnapshot): String {
        val root = buildJsonObject {
            snapshot.activeTabId?.let { put(KEY_ACTIVE_TAB_ID, it) }
            put(
                KEY_TABS,
                buildJsonArray {
                    for (tab in snapshot.tabs) {
                        add(
                            buildJsonObject {
                                put(KEY_ID, tab.id)
                                put(KEY_URL, tab.url)
                                put(KEY_TITLE, tab.title)
                                put(KEY_DESKTOP_MODE, tab.isDesktopMode)
                                put(KEY_UA_PRESET, tab.userAgentPreset)
                                put(KEY_CUSTOM_UA, tab.customUserAgent)
                            },
                        )
                    }
                },
            )
        }
        return root.toString()
    }

    private fun decodeSession(raw: String): BrowserSessionSnapshot? {
        if (raw.isBlank()) return null
        val root = Json.parseToJsonElement(raw) as? JsonObject ?: return null
        val tabsArray = root[KEY_TABS] as? JsonArray ?: return null
        val tabs = buildList {
            for (element in tabsArray) {
                val obj = element as? JsonObject ?: continue
                val id = (obj[KEY_ID] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: continue
                val url = (obj[KEY_URL] as? JsonPrimitive)?.contentOrNull ?: ""
                val title = (obj[KEY_TITLE] as? JsonPrimitive)?.contentOrNull ?: ""
                val isDesktopMode = (obj[KEY_DESKTOP_MODE] as? JsonPrimitive)?.booleanOrNull ?: false
                val preset = (obj[KEY_UA_PRESET] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                    ?: DEFAULT_UA_PRESET
                val customUa = (obj[KEY_CUSTOM_UA] as? JsonPrimitive)?.contentOrNull ?: ""
                add(
                    BrowserTabSnapshot(
                        id = id,
                        url = url,
                        title = title,
                        isDesktopMode = isDesktopMode,
                        userAgentPreset = preset,
                        customUserAgent = customUa,
                    ),
                )
            }
        }
        if (tabs.isEmpty()) return null
        val rawActiveId = (root[KEY_ACTIVE_TAB_ID] as? JsonPrimitive)?.contentOrNull
        val activeTabId = rawActiveId?.takeIf { candidate -> tabs.any { it.id == candidate } }
            ?: tabs.first().id
        return BrowserSessionSnapshot(tabs = tabs, activeTabId = activeTabId)
    }

    private companion object {
        const val SESSION_FILE_NAME = "browser_session.json"
        const val KEY_ACTIVE_TAB_ID = "activeTabId"
        const val KEY_TABS = "tabs"
        const val KEY_ID = "id"
        const val KEY_URL = "url"
        const val KEY_TITLE = "title"
        const val KEY_DESKTOP_MODE = "isDesktopMode"
        const val KEY_UA_PRESET = "userAgentPreset"
        const val KEY_CUSTOM_UA = "customUserAgent"
        const val DEFAULT_UA_PRESET = "DEFAULT"
    }
}
