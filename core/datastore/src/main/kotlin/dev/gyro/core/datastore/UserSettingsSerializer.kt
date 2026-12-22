package dev.gyro.core.datastore

import androidx.datastore.core.CorruptionException
import androidx.datastore.core.okio.OkioSerializer
import dev.gyro.core.model.UserSettings
import kotlinx.serialization.json.Json
import okio.BufferedSink
import okio.BufferedSource

object UserSettingsSerializer : OkioSerializer<UserSettings> {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        encodeDefaults = true
        isLenient = true
        allowSpecialFloatingPointValues = true
    }

    override val defaultValue: UserSettings = UserSettings()

    override suspend fun readFrom(source: BufferedSource): UserSettings {
        val text = source.readUtf8()
        if (text.isBlank()) return defaultValue
        return try {
            json.decodeFromString(UserSettings.serializer(), text)
        } catch (exception: IllegalArgumentException) {
            throw CorruptionException("Cannot read user settings.", exception)
        }
    }

    override suspend fun writeTo(t: UserSettings, sink: BufferedSink) {
        sink.writeUtf8(json.encodeToString(UserSettings.serializer(), t))
    }
}
