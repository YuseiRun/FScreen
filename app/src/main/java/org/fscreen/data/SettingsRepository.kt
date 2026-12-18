package org.fscreen.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "fscreen_settings")

enum class CaptureMode { ENTIRE_SCREEN, SINGLE_APP }

enum class AudioSource { APP_AUDIO, MICROPHONE, OFF }

enum class StreamQuality(val label: String, val maxLongEdge: Int?) {
    AUTO("Auto", null),
    P144("144p", 256),
    P360("360p", 640),
    P480("480p", 854),
    P720("720p", 1280),
    P1080("1080p", 1920),
}

enum class StreamFrameRate(val label: String, val fps: Int?) {
    AUTO("Auto", null),
    FPS15("15 fps", 15),
    FPS24("24 fps", 24),
    FPS30("30 fps", 30),
    FPS60("60 fps", 60),
}

data class AppSettings(
    val favorites: List<Receiver> = emptyList(),
    val recent: Receiver? = null,
    val captureMode: CaptureMode = CaptureMode.ENTIRE_SCREEN,
    val audioSource: AudioSource = AudioSource.APP_AUDIO,
    val quality: StreamQuality = StreamQuality.AUTO,
    val frameRate: StreamFrameRate = StreamFrameRate.AUTO,
    val catchUp: Boolean = false,
)

class SettingsRepository(private val context: Context) {
    private object Keys {
        val FAVORITES = stringPreferencesKey("favorites")
        val RECENT = stringPreferencesKey("recent")
        val CAPTURE_MODE = stringPreferencesKey("capture_mode")
        val AUDIO_SOURCE = stringPreferencesKey("audio_source")
        val QUALITY = stringPreferencesKey("quality")
        val FRAME_RATE = stringPreferencesKey("frame_rate")
        val CATCH_UP = booleanPreferencesKey("catch_up")
    }

    val settings: Flow<AppSettings> = context.dataStore.data.map { prefs ->
        AppSettings(
            favorites = Receiver.decodeList(prefs[Keys.FAVORITES]),
            recent = prefs[Keys.RECENT]?.let { raw ->
                Receiver.decodeList("[$raw]").firstOrNull()
            },
            captureMode = prefs[Keys.CAPTURE_MODE]
                ?.let { runCatching { CaptureMode.valueOf(it) }.getOrNull() }
                ?: CaptureMode.ENTIRE_SCREEN,
            audioSource = prefs[Keys.AUDIO_SOURCE]
                ?.let { runCatching { AudioSource.valueOf(it) }.getOrNull() }
                ?: AudioSource.APP_AUDIO,
            quality = prefs[Keys.QUALITY]
                ?.let { runCatching { StreamQuality.valueOf(it) }.getOrNull() }
                ?: StreamQuality.AUTO,
            frameRate = prefs[Keys.FRAME_RATE]
                ?.let { runCatching { StreamFrameRate.valueOf(it) }.getOrNull() }
                ?: StreamFrameRate.AUTO,
            catchUp = prefs[Keys.CATCH_UP] ?: false,
        )
    }

    suspend fun snapshot(): AppSettings = settings.first()

    suspend fun toggleFavorite(receiver: Receiver) {
        context.dataStore.edit { prefs ->
            val current = Receiver.decodeList(prefs[Keys.FAVORITES])
            val without = current.filterNot { it.id == receiver.id }
            val updated = if (without.size == current.size) current + receiver else without
            prefs[Keys.FAVORITES] = Receiver.encodeList(updated)
        }
    }

    /** Refresh a favorite's address/name/protocol after a successful connection. */
    suspend fun refreshFavorite(receiver: Receiver) {
        context.dataStore.edit { prefs ->
            val current = Receiver.decodeList(prefs[Keys.FAVORITES])
            val index = current.indexOfFirst { it.id == receiver.id }
            if (index >= 0) {
                val updated = current.toMutableList()
                updated[index] = receiver.copy(customName = current[index].customName)
                prefs[Keys.FAVORITES] = Receiver.encodeList(updated)
            }
        }
    }

    /** Sets (or clears, with null/blank) the user-chosen name of a favorite. */
    suspend fun renameFavorite(id: String, customName: String?) {
        val name = customName?.trim()?.takeIf { it.isNotEmpty() }
        context.dataStore.edit { prefs ->
            val favorites = Receiver.decodeList(prefs[Keys.FAVORITES]).map {
                if (it.id == id) it.copy(customName = name) else it
            }
            prefs[Keys.FAVORITES] = Receiver.encodeList(favorites)
            prefs[Keys.RECENT]?.let { raw ->
                val recent = Receiver.decodeList("[$raw]").firstOrNull()
                if (recent != null && recent.id == id) {
                    prefs[Keys.RECENT] = recent.copy(customName = name).toJson().toString()
                }
            }
        }
    }

    suspend fun rememberRecent(receiver: Receiver) {
        context.dataStore.edit { prefs ->
            val existing = prefs[Keys.RECENT]?.let { raw ->
                Receiver.decodeList("[$raw]").firstOrNull()
            }
            val customName = receiver.customName
                ?: existing?.takeIf { it.id == receiver.id }?.customName
            prefs[Keys.RECENT] = receiver.copy(customName = customName).toJson().toString()
        }
    }

    suspend fun setCaptureMode(mode: CaptureMode) {
        context.dataStore.edit { it[Keys.CAPTURE_MODE] = mode.name }
    }

    suspend fun setAudioSource(source: AudioSource) {
        context.dataStore.edit { it[Keys.AUDIO_SOURCE] = source.name }
    }

    suspend fun setQuality(quality: StreamQuality) {
        context.dataStore.edit { it[Keys.QUALITY] = quality.name }
    }

    suspend fun setFrameRate(frameRate: StreamFrameRate) {
        context.dataStore.edit { it[Keys.FRAME_RATE] = frameRate.name }
    }

    suspend fun setCatchUp(enabled: Boolean) {
        context.dataStore.edit { it[Keys.CATCH_UP] = enabled }
    }
}
