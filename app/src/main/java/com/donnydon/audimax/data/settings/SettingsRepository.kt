package com.donnydon.audimax.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

enum class ThemeMode { SYSTEM, LIGHT, DARK }

enum class LibrarySort { RECENTLY_PLAYED, TITLE, AUTHOR, DATE_ADDED, LENGTH }

data class AppSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = false,
    val skipBackSec: Int = 10,
    val skipForwardSec: Int = 30,
    val defaultSpeed: Float = 1f,
    val skipSilence: Boolean = false,
    val volumeBoost: Boolean = false,
    /** Step back a little when resuming, further after longer breaks. */
    val autoRewind: Boolean = true,
    /** Headset next/previous change chapter instead of skipping. */
    val headsetChapters: Boolean = false,
    val sleepMinutes: Int = 30,
    /** Shaking the phone restarts the sleep timer, also shortly after it stopped playback. */
    val sleepShake: Boolean = true,
    /** How far to step back when the sleep timer stops playback. */
    val sleepRewindSec: Int = 30,
    /** Start the sleep timer by itself when listening at night. */
    val autoSleep: Boolean = false,
    /** Minutes after midnight. */
    val autoSleepFrom: Int = 22 * 60,
    val autoSleepTo: Int = 5 * 60,
    val libraryGrid: Boolean = true,
    val librarySort: LibrarySort = LibrarySort.RECENTLY_PLAYED,
    val widgetOpacity: Int = 100,
    val lastBookId: Long = -1,
    val askedNotificationPermission: Boolean = false,
    /** The library offered to bring over places from another app; from then on only Settings does. */
    val offeredPlaces: Boolean = false,
    /** False until the stored settings have been read. */
    val loaded: Boolean = false,
)

class SettingsRepository(private val context: Context, scope: CoroutineScope) {
    private object Keys {
        val theme = stringPreferencesKey("theme")
        val dynamic = booleanPreferencesKey("dynamic_color")
        val skipBack = intPreferencesKey("skip_back")
        val skipForward = intPreferencesKey("skip_forward")
        val speed = floatPreferencesKey("default_speed")
        val skipSilence = booleanPreferencesKey("skip_silence")
        val boost = booleanPreferencesKey("volume_boost")
        val autoRewind = booleanPreferencesKey("auto_rewind")
        val headsetChapters = booleanPreferencesKey("headset_chapters")
        val sleepMinutes = intPreferencesKey("sleep_minutes")
        val sleepShake = booleanPreferencesKey("sleep_shake")
        val sleepRewind = intPreferencesKey("sleep_rewind")
        val autoSleep = booleanPreferencesKey("auto_sleep")
        val autoSleepFrom = intPreferencesKey("auto_sleep_from")
        val autoSleepTo = intPreferencesKey("auto_sleep_to")
        val grid = booleanPreferencesKey("library_grid")
        val sort = stringPreferencesKey("library_sort")
        val widgetOpacity = intPreferencesKey("widget_opacity")
        val lastBook = longPreferencesKey("last_book")
        val askedNotif = booleanPreferencesKey("asked_notif")
        val offeredPlaces = booleanPreferencesKey("offered_places")
    }

    val settings: StateFlow<AppSettings> = context.dataStore.data
        .map { p ->
            val d = AppSettings()
            AppSettings(
                themeMode = p[Keys.theme].toEnum(d.themeMode),
                dynamicColor = p[Keys.dynamic] ?: d.dynamicColor,
                skipBackSec = p[Keys.skipBack] ?: d.skipBackSec,
                skipForwardSec = p[Keys.skipForward] ?: d.skipForwardSec,
                defaultSpeed = p[Keys.speed] ?: d.defaultSpeed,
                skipSilence = p[Keys.skipSilence] ?: d.skipSilence,
                volumeBoost = p[Keys.boost] ?: d.volumeBoost,
                autoRewind = p[Keys.autoRewind] ?: d.autoRewind,
                headsetChapters = p[Keys.headsetChapters] ?: d.headsetChapters,
                sleepMinutes = p[Keys.sleepMinutes] ?: d.sleepMinutes,
                sleepShake = p[Keys.sleepShake] ?: d.sleepShake,
                sleepRewindSec = p[Keys.sleepRewind] ?: d.sleepRewindSec,
                autoSleep = p[Keys.autoSleep] ?: d.autoSleep,
                autoSleepFrom = p[Keys.autoSleepFrom] ?: d.autoSleepFrom,
                autoSleepTo = p[Keys.autoSleepTo] ?: d.autoSleepTo,
                libraryGrid = p[Keys.grid] ?: d.libraryGrid,
                librarySort = p[Keys.sort].toEnum(d.librarySort),
                widgetOpacity = p[Keys.widgetOpacity] ?: d.widgetOpacity,
                lastBookId = p[Keys.lastBook] ?: d.lastBookId,
                askedNotificationPermission = p[Keys.askedNotif] ?: d.askedNotificationPermission,
                offeredPlaces = p[Keys.offeredPlaces] ?: d.offeredPlaces,
                loaded = true,
            )
        }
        .stateIn(scope, SharingStarted.Eagerly, AppSettings())

    private inline fun <reified T : Enum<T>> String?.toEnum(default: T): T =
        enumValues<T>().firstOrNull { it.name == this } ?: default

    /** Settings once they have been read from disk (never the placeholder defaults). */
    suspend fun current(): AppSettings = settings.first { it.loaded }

    private suspend fun edit(block: (MutablePreferences) -> Unit) {
        context.dataStore.edit { block(it) }
    }

    suspend fun setThemeMode(v: ThemeMode) = edit { it[Keys.theme] = v.name }
    suspend fun setDynamicColor(v: Boolean) = edit { it[Keys.dynamic] = v }
    suspend fun setSkipBack(v: Int) = edit { it[Keys.skipBack] = v }
    suspend fun setSkipForward(v: Int) = edit { it[Keys.skipForward] = v }
    suspend fun setDefaultSpeed(v: Float) = edit { it[Keys.speed] = v }
    suspend fun setSkipSilence(v: Boolean) = edit { it[Keys.skipSilence] = v }
    suspend fun setVolumeBoost(v: Boolean) = edit { it[Keys.boost] = v }
    suspend fun setAutoRewind(v: Boolean) = edit { it[Keys.autoRewind] = v }
    suspend fun setHeadsetChapters(v: Boolean) = edit { it[Keys.headsetChapters] = v }
    suspend fun setSleepMinutes(v: Int) = edit { it[Keys.sleepMinutes] = v }
    suspend fun setSleepShake(v: Boolean) = edit { it[Keys.sleepShake] = v }
    suspend fun setSleepRewind(v: Int) = edit { it[Keys.sleepRewind] = v }
    suspend fun setAutoSleep(v: Boolean) = edit { it[Keys.autoSleep] = v }
    suspend fun setAutoSleepHours(from: Int, to: Int) = edit {
        it[Keys.autoSleepFrom] = from
        it[Keys.autoSleepTo] = to
    }
    suspend fun setLibraryGrid(v: Boolean) = edit { it[Keys.grid] = v }
    suspend fun setLibrarySort(v: LibrarySort) = edit { it[Keys.sort] = v.name }
    suspend fun setWidgetOpacity(v: Int) = edit { it[Keys.widgetOpacity] = v }
    suspend fun setLastBookId(v: Long) = edit { it[Keys.lastBook] = v }
    suspend fun setAskedNotificationPermission() = edit { it[Keys.askedNotif] = true }
    suspend fun setOfferedPlaces() = edit { it[Keys.offeredPlaces] = true }
}
