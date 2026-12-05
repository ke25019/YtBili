package com.ytstyle.bili.data.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.ytstyle.bili.data.update.UpdateChannel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

private val Context.settingsDataStore by preferencesDataStore(name = "ytbili_settings")

/** How the app decides between the light and dark palettes. */
enum class ThemeMode(val id: String, val label: String) {
    /** Follow the system setting. */
    System("system", "跟随系统"),

    /** Always light — this is the default. */
    Light("light", "浅色"),

    /** Always dark. */
    Dark("dark", "深色");

    companion object {
        fun fromId(id: String?): ThemeMode =
            entries.firstOrNull { it.id == id } ?: Light
    }
}

/**
 * When the player is allowed to start on its own.
 *
 * This replaced a plain on/off switch: "autoplay" is really a question about
 * the *link*, and the answer people actually want is usually "yes at home, no
 * on mobile data".
 */
enum class AutoplayMode(val id: String, val label: String, val detail: String) {
    Always(
        "always",
        "Wi-Fi/移动网络下自动播放",
        "任何网络下进入播放页都直接开始",
    ),
    WifiOnly(
        "wifi",
        "仅 Wi-Fi 下自动播放",
        "移动网络下进入播放页不会自动开始，避免消耗流量",
    ),
    Never(
        "never",
        "关闭自动播放",
        "任何网络下都需要手动点播放",
    );

    companion object {
        /** Defaults to [Always], matching the behaviour before this option existed. */
        fun fromId(id: String?): AutoplayMode = entries.firstOrNull { it.id == id } ?: Always
    }
}

/**
 * Preferred audio track.
 *
 * `id` is Bilibili's own audio id; [Auto] means "take the highest bitrate the
 * video offers", which is what the player did before this preference existed.
 */
enum class AudioPreference(val id: Int, val label: String) {
    Auto(0, "自动（最高音质）"),
    K192(30280, "192K"),
    K132(30232, "132K"),
    K64(30216, "64K");

    companion object {
        fun fromId(id: Int?): AudioPreference = entries.firstOrNull { it.id == id } ?: Auto
    }
}

/**
 * How the experimental external-cache feature reaches another client's files.
 *
 * `Auto` prefers Shizuku when it is installed and authorised, and falls back to
 * the copy import otherwise. The copy mode is what earlier versions shipped: it
 * reads `Android/data` directly on Android 10 and below, and elsewhere needs the
 * files copied into a public folder first.
 */
enum class ExternalCacheMode(val id: String, val label: String) {
    Auto("auto", "自动（优先 Shizuku）"),
    Shizuku("shizuku", "Shizuku 直读"),
    Copy("copy", "复制导入"),
    ;

    companion object {
        fun fromId(id: String?): ExternalCacheMode = entries.firstOrNull { it.id == id } ?: Auto
    }
}

/** Danmaku on/off defaults to on, but is remembered across sessions. */
@Singleton
class SettingsStore @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private object Keys {
        val THEME = stringPreferencesKey("theme_mode")
        val DANMAKU_ENABLED = booleanPreferencesKey("danmaku_enabled")

        /**
         * Read-only, kept so an install that predates [AutoplayMode] does not
         * silently reset the user's choice.
         *
         * It deliberately keeps its own key name: `Preferences.Key` compares by
         * name alone, so reading a Boolean that was stored under a key later
         * re-declared as a String would throw a `ClassCastException` rather
         * than return null.
         */
        val AUTOPLAY_LEGACY = booleanPreferencesKey("autoplay")
        val AUTOPLAY_MODE = stringPreferencesKey("autoplay_mode")

        // Danmaku appearance.
        val DANMAKU_SCALE = stringPreferencesKey("danmaku_scale")
        val DANMAKU_OPACITY = stringPreferencesKey("danmaku_opacity")
        val DANMAKU_AREA = stringPreferencesKey("danmaku_area")
        val DANMAKU_SPEED = stringPreferencesKey("danmaku_speed")
        val DANMAKU_TYPES = stringPreferencesKey("danmaku_types")

        // Danmaku filtering (v1.15+). 彩色/高级 are attributes rather than
        // modes, and the blocked words are a plain newline-separated list —
        // `/expr/` is read as a regular expression, everything else as a
        // case-insensitive substring, matching how Bilibili's own filter reads.
        val DANMAKU_SHOW_COLOR = booleanPreferencesKey("danmaku_show_color")
        val DANMAKU_SHOW_ADVANCED = booleanPreferencesKey("danmaku_show_advanced")
        val DANMAKU_KEYWORDS = stringPreferencesKey("danmaku_keywords")
        /** Words pulled from the signed-in account's own filter list. */
        val DANMAKU_SYNCED_KEYWORDS = stringPreferencesKey("danmaku_synced_keywords")
        val DANMAKU_SYNC_ENABLED = booleanPreferencesKey("danmaku_sync_enabled")

        // Experimental.
        val HOME_GRID = booleanPreferencesKey("home_grid")

        /**
         * Whether the home recommendation feed refreshes itself when the app is
         * opened. Off means "show the last snapshot until I pull to refresh".
         */
        val HOME_AUTO_REFRESH = booleanPreferencesKey("home_auto_refresh")

        /**
         * Read media cached by another Bilibili client.
         *
         * Off by default: on Android 11+ it needs the "all files access" special
         * permission, and it writes entries into this app's own download index.
         */
        val EXTERNAL_CACHE = booleanPreferencesKey("external_cache")

        /** How external-cache import reaches the files; see [ExternalCacheMode]. */
        val EXTERNAL_CACHE_MODE = stringPreferencesKey("external_cache_mode")

        /**
         * Experimental: show a space's 动态 as a two-column grid.
         *
         * The 动态 tab is a list by default; the grid is what a reader who
         * mostly scrolls 图文 wants, and it is opt-in because text-only posts
         * read worse in a grid.
         */
        val DYNAMIC_GRID = booleanPreferencesKey("dynamic_grid")

        /**
         * Experimental: ask for a quality the device's decoder list does not
         * advertise, and let the codec take the hit.
         */
        val FORCE_UNSUPPORTED_QUALITY =
            booleanPreferencesKey("force_unsupported_quality")

        /** Keep the screen awake while a video plays. */
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")

        /** Delete cached media older than [CACHE_KEEP_DAYS] when the app opens. */
        val CACHE_AUTO_CLEAN = booleanPreferencesKey("cache_auto_clean")

        /** Retention window for [CACHE_AUTO_CLEAN], in days. */
        val CACHE_KEEP_DAYS = stringPreferencesKey("cache_keep_days")

        // 音画设置: the quality the player asks for when it opens a video, and
        // the audio track it prefers. Stored as strings so a future tier can be
        // added without a migration.
        val DEFAULT_QUALITY = stringPreferencesKey("default_quality")
        val AUDIO_PREFERENCE = stringPreferencesKey("audio_preference")

        /** Prefer H.264 when a tier is offered in several codecs. */
        val PREFER_AVC = booleanPreferencesKey("prefer_avc")

        /** Cap the starting quality at the screen's short side. */
        val AUTO_QUALITY = booleanPreferencesKey("auto_quality")

        // 应用内更新: whether to check on launch, and which channel to follow.
        val AUTO_UPDATE = booleanPreferencesKey("auto_update")
        val UPDATE_CHANNEL = stringPreferencesKey("update_channel")
    }

    /**
     * Defaults to [ThemeMode.Light] rather than the system value: the app
     * historically shipped dark, and the requested default is now light.
     */
    val themeMode: Flow<ThemeMode> =
        context.settingsDataStore.data.map { ThemeMode.fromId(it[Keys.THEME]) }

    val danmakuEnabled: Flow<Boolean> =
        context.settingsDataStore.data.map { it[Keys.DANMAKU_ENABLED] ?: true }

    /**
     * Autoplay policy, migrating the old on/off flag on read: a stored `true`
     * becomes [AutoplayMode.Always], a stored `false` becomes
     * [AutoplayMode.Never], and an untouched install gets the default.
     */
    val autoplayMode: Flow<AutoplayMode> =
        context.settingsDataStore.data.map { prefs ->
            prefs[Keys.AUTOPLAY_MODE]?.let { AutoplayMode.fromId(it) }
                ?: when (prefs[Keys.AUTOPLAY_LEGACY]) {
                    true -> AutoplayMode.Always
                    false -> AutoplayMode.Never
                    null -> AutoplayMode.Always
                }
        }

    /** Danmaku font scale, 0.5x – 1.5x. */
    val danmakuScale: Flow<Float> =
        context.settingsDataStore.data.map { (it[Keys.DANMAKU_SCALE] ?: "1.0").toFloatOrNull() ?: 1f }

    /** Danmaku opacity, 0.3 – 1.0. */
    val danmakuOpacity: Flow<Float> =
        context.settingsDataStore.data.map { (it[Keys.DANMAKU_OPACITY] ?: "1.0").toFloatOrNull() ?: 1f }

    /** Fraction of the player height danmaku may occupy, 0.25 – 1.0. */
    val danmakuArea: Flow<Float> =
        context.settingsDataStore.data.map { (it[Keys.DANMAKU_AREA] ?: "1.0").toFloatOrNull() ?: 1f }

    /** Danmaku scroll duration in seconds; larger is slower. */
    val danmakuSpeed: Flow<Float> =
        context.settingsDataStore.data.map { (it[Keys.DANMAKU_SPEED] ?: "8").toFloatOrNull() ?: 8f }

    /**
     * Which danmaku modes to show, as a set of mode numbers
     * (1 = scrolling, 4 = bottom, 5 = top).
     */
    val danmakuTypes: Flow<Set<Int>> =
        context.settingsDataStore.data.map { prefs ->
            (prefs[Keys.DANMAKU_TYPES] ?: "1,4,5")
                .split(',')
                .mapNotNull { it.trim().toIntOrNull() }
                .toSet()
        }

    /** Whether coloured (non-white) danmaku are drawn. */
    val danmakuShowColor: Flow<Boolean> =
        context.settingsDataStore.data.map { it[Keys.DANMAKU_SHOW_COLOR] ?: true }

    /** Whether 高级弹幕 (modes 7/8/9) are drawn. */
    val danmakuShowAdvanced: Flow<Boolean> =
        context.settingsDataStore.data.map { it[Keys.DANMAKU_SHOW_ADVANCED] ?: true }

    /** Newline-separated blocked words; `/…/` is a regular expression. */
    val danmakuKeywords: Flow<String> =
        context.settingsDataStore.data.map { it[Keys.DANMAKU_KEYWORDS] ?: "" }

    /** The account's own filter list, stored after a successful sync. */
    val danmakuSyncedKeywords: Flow<String> =
        context.settingsDataStore.data.map { it[Keys.DANMAKU_SYNCED_KEYWORDS] ?: "" }

    /** Whether the synced list is applied on top of the local one. */
    val danmakuSyncEnabled: Flow<Boolean> =
        context.settingsDataStore.data.map { it[Keys.DANMAKU_SYNC_ENABLED] ?: true }

    suspend fun setDanmakuShowColor(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.DANMAKU_SHOW_COLOR] = enabled }
    }

    suspend fun setDanmakuShowAdvanced(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.DANMAKU_SHOW_ADVANCED] = enabled }
    }

    suspend fun setDanmakuKeywords(text: String) {
        context.settingsDataStore.edit { it[Keys.DANMAKU_KEYWORDS] = text }
    }

    suspend fun setDanmakuSyncedKeywords(text: String) {
        context.settingsDataStore.edit { it[Keys.DANMAKU_SYNCED_KEYWORDS] = text }
    }

    suspend fun setDanmakuSyncEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.DANMAKU_SYNC_ENABLED] = enabled }
    }

    /** Experimental: two-column home feed. */
    val homeGrid: Flow<Boolean> =
        context.settingsDataStore.data.map { it[Keys.HOME_GRID] ?: false }

    /** Experimental: list media cached by another Bilibili client. */
    val externalCache: Flow<Boolean> =
        context.settingsDataStore.data.map { it[Keys.EXTERNAL_CACHE] ?: false }

    suspend fun setExternalCache(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.EXTERNAL_CACHE] = enabled }
    }

    /** Which reader the external-cache feature uses. */
    val externalCacheMode: Flow<ExternalCacheMode> =
        context.settingsDataStore.data.map { ExternalCacheMode.fromId(it[Keys.EXTERNAL_CACHE_MODE]) }

    suspend fun setExternalCacheMode(mode: ExternalCacheMode) {
        context.settingsDataStore.edit { it[Keys.EXTERNAL_CACHE_MODE] = mode.id }
    }

    /** Experimental: two-column 动态 list on a user's space. */
    val dynamicGrid: Flow<Boolean> =
        context.settingsDataStore.data.map { it[Keys.DYNAMIC_GRID] ?: false }

    suspend fun setDynamicGrid(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.DYNAMIC_GRID] = enabled }
    }

    /** Experimental: play qualities above what the device reports as supported. */
    val forceUnsupportedQuality: Flow<Boolean> =
        context.settingsDataStore.data.map { it[Keys.FORCE_UNSUPPORTED_QUALITY] ?: false }

    suspend fun setForceUnsupportedQuality(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.FORCE_UNSUPPORTED_QUALITY] = enabled }
    }

    /** Hold the screen awake while a video plays. Off by default, like the OEM setting. */
    val keepScreenOn: Flow<Boolean> =
        context.settingsDataStore.data.map { it[Keys.KEEP_SCREEN_ON] ?: false }

    suspend fun setKeepScreenOn(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.KEEP_SCREEN_ON] = enabled }
    }

    /** Delete downloaded media older than [keepDays] on app start. */
    val cacheAutoClean: Flow<Boolean> =
        context.settingsDataStore.data.map { it[Keys.CACHE_AUTO_CLEAN] ?: false }

    suspend fun setCacheAutoClean(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.CACHE_AUTO_CLEAN] = enabled }
    }

    /** Retention window; 30 days when unset. */
    val cacheKeepDays: Flow<Int> =
        context.settingsDataStore.data.map { (it[Keys.CACHE_KEEP_DAYS] ?: "30").toIntOrNull() ?: 30 }

    suspend fun setCacheKeepDays(days: Int) {
        context.settingsDataStore.edit { it[Keys.CACHE_KEEP_DAYS] = days.coerceIn(1, 365).toString() }
    }

    /**
     * Prefer H.264 over HEVC/AV1 when one tier offers several codecs.
     *
     * On by default: HEVC hardware decoders are the usual reason "this video
     * will not play but switching quality fixes it".
     */
    val preferAvc: Flow<Boolean> =
        context.settingsDataStore.data.map { it[Keys.PREFER_AVC] ?: true }

    suspend fun setPreferAvc(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.PREFER_AVC] = enabled }
    }

    /**
     * Cap the *starting* quality at the screen's short side, the way Bilibili's
     * own "自动" quality does. A manual quality choice is never capped.
     */
    val autoQualityByScreen: Flow<Boolean> =
        context.settingsDataStore.data.map { it[Keys.AUTO_QUALITY] ?: true }

    suspend fun setAutoQualityByScreen(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.AUTO_QUALITY] = enabled }
    }

    /** Experimental: refresh the home feed when the app opens (default on). */
    val homeAutoRefresh: Flow<Boolean> =
        context.settingsDataStore.data.map { it[Keys.HOME_AUTO_REFRESH] ?: true }

    suspend fun setHomeAutoRefresh(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.HOME_AUTO_REFRESH] = enabled }
    }

    /** Default `qn` for playback; 80 is Bilibili's 1080P. */
    val defaultQuality: Flow<Int> =
        context.settingsDataStore.data.map { prefs ->
            val qn = (prefs[Keys.DEFAULT_QUALITY] ?: "80").toIntOrNull() ?: 80
            // 116 (1080P 60帧) and 74 (720P 60帧) are no longer offered as a
            // default tier: they only exist on some videos. A profile that
            // still stores one falls back to the nearest regular tier instead
            // of showing "nothing selected".
            when (qn) {
                116 -> 112
                74 -> 64
                else -> qn
            }
        }

    /** Preferred audio track id; 0 means "highest available". */
    val audioPreference: Flow<AudioPreference> =
        context.settingsDataStore.data.map {
            AudioPreference.fromId(it[Keys.AUDIO_PREFERENCE]?.toIntOrNull())
        }

    suspend fun setDefaultQuality(qn: Int) {
        context.settingsDataStore.edit { it[Keys.DEFAULT_QUALITY] = qn.toString() }
    }

    suspend fun setAudioPreference(preference: AudioPreference) {
        context.settingsDataStore.edit { it[Keys.AUDIO_PREFERENCE] = preference.id.toString() }
    }

    suspend fun setDanmakuScale(value: Float) {
        context.settingsDataStore.edit { it[Keys.DANMAKU_SCALE] = value.toString() }
    }

    suspend fun setDanmakuOpacity(value: Float) {
        context.settingsDataStore.edit { it[Keys.DANMAKU_OPACITY] = value.toString() }
    }

    suspend fun setDanmakuArea(value: Float) {
        context.settingsDataStore.edit { it[Keys.DANMAKU_AREA] = value.toString() }
    }

    suspend fun setDanmakuSpeed(value: Float) {
        context.settingsDataStore.edit { it[Keys.DANMAKU_SPEED] = value.toString() }
    }

    suspend fun setDanmakuTypes(modes: Set<Int>) {
        context.settingsDataStore.edit { it[Keys.DANMAKU_TYPES] = modes.sorted().joinToString(",") }
    }

    suspend fun setHomeGrid(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.HOME_GRID] = enabled }
    }

    /** Wipes every preference. Used when switching accounts without keeping data. */
    suspend fun clear() {
        context.settingsDataStore.edit { it.clear() }
    }

    suspend fun currentThemeMode(): ThemeMode = themeMode.first()

    suspend fun setThemeMode(mode: ThemeMode) {
        context.settingsDataStore.edit { it[Keys.THEME] = mode.id }
    }

    suspend fun setDanmakuEnabled(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.DANMAKU_ENABLED] = enabled }
    }

    suspend fun setAutoplayMode(mode: AutoplayMode) {
        context.settingsDataStore.edit { it[Keys.AUTOPLAY_MODE] = mode.id }
    }

    /** Whether the app checks for updates on its own at launch. */
    val autoUpdate: Flow<Boolean> =
        context.settingsDataStore.data.map { it[Keys.AUTO_UPDATE] ?: true }

    suspend fun setAutoUpdate(enabled: Boolean) {
        context.settingsDataStore.edit { it[Keys.AUTO_UPDATE] = enabled }
    }

    /**
     * Which release channel the updater follows. Defaults to [UpdateChannel.Stable].
     *
     * A separate axis from the build type: switching this changes which releases
     * are offered, never which package is installed or how it is signed.
     */
    val updateChannel: Flow<UpdateChannel> =
        context.settingsDataStore.data.map { UpdateChannel.fromId(it[Keys.UPDATE_CHANNEL]) }

    suspend fun setUpdateChannel(channel: UpdateChannel) {
        context.settingsDataStore.edit { it[Keys.UPDATE_CHANNEL] = channel.id }
    }
}
