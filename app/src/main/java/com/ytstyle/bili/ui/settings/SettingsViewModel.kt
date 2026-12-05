package com.ytstyle.bili.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ytstyle.bili.data.download.CacheCleaner
import com.ytstyle.bili.data.download.ExternalCache
import com.ytstyle.bili.data.download.ExternalCacheSync
import com.ytstyle.bili.data.download.ExternalScan
import com.ytstyle.bili.data.extcache.ShizukuShell
import com.ytstyle.bili.data.extcache.ShizukuState
import com.ytstyle.bili.data.repo.BiliRepository
import com.ytstyle.bili.data.repo.Result
import com.ytstyle.bili.data.settings.ExternalCacheMode
import com.ytstyle.bili.data.session.AccountStore
import com.ytstyle.bili.data.session.SavedAccount
import com.ytstyle.bili.data.session.SessionStore
import com.ytstyle.bili.data.settings.AudioPreference
import com.ytstyle.bili.data.settings.AutoplayMode
import com.ytstyle.bili.data.settings.SettingsStore
import com.ytstyle.bili.data.settings.ThemeMode
import com.ytstyle.bili.data.update.UpdateChannel
import com.ytstyle.bili.ui.player.DanmakuMode
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Outcome of the experimental "read another client's cache" scan.
 *
 * Shown in 实验性功能 rather than kept silent: when nothing is imported, the
 * report says which directory was blank or blocked, which is the difference
 * between "the feature is broken" and "the system will not show that folder".
 */
data class ExternalCacheUiState(
    val scanning: Boolean = false,
    val scan: ExternalScan? = null,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settings: SettingsStore,
    private val session: SessionStore,
    private val accountStore: AccountStore,
    /** Named for the scanner, not the switch: `externalCache` below is the toggle. */
    private val externalCacheAccess: ExternalCache,
    private val externalSync: ExternalCacheSync,
    private val shizuku: ShizukuShell,
    /** Used only to pull the account's 弹幕屏蔽词 list. */
    private val repository: BiliRepository,
    /** Deletes 离线缓存, for both the 立即清理 button and the auto-clean. */
    private val cacheCleaner: CacheCleaner,
) : ViewModel() {

    /**
     * Values are read straight from DataStore rather than mirrored into a
     * MutableStateFlow, so the activity and this screen cannot drift apart.
     */
    val themeMode: StateFlow<ThemeMode> = settings.themeMode
        .stateIn(viewModelScope, SharingStarted.Eagerly, ThemeMode.Light)

    val danmakuEnabled: StateFlow<Boolean> = settings.danmakuEnabled
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** When the player may start on its own; a policy, not a plain switch. */
    val autoplayMode: StateFlow<AutoplayMode> = settings.autoplayMode
        .stateIn(viewModelScope, SharingStarted.Eagerly, AutoplayMode.Always)

    // ---- danmaku ----

    val danmakuScale: StateFlow<Float> = settings.danmakuScale
        .stateIn(viewModelScope, SharingStarted.Eagerly, 1f)

    val danmakuOpacity: StateFlow<Float> = settings.danmakuOpacity
        .stateIn(viewModelScope, SharingStarted.Eagerly, 1f)

    val danmakuArea: StateFlow<Float> = settings.danmakuArea
        .stateIn(viewModelScope, SharingStarted.Eagerly, 1f)

    val danmakuSpeed: StateFlow<Float> = settings.danmakuSpeed
        .stateIn(viewModelScope, SharingStarted.Eagerly, 8f)

    val danmakuTypes: StateFlow<Set<Int>> = settings.danmakuTypes
        .stateIn(viewModelScope, SharingStarted.Eagerly, setOf(1, 4, 5))

    val danmakuShowColor: StateFlow<Boolean> = settings.danmakuShowColor
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    val danmakuShowAdvanced: StateFlow<Boolean> = settings.danmakuShowAdvanced
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** Newline-separated words typed by the user. */
    val danmakuKeywords: StateFlow<String> = settings.danmakuKeywords
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    /** The account's filter list as last synced. */
    val danmakuSyncedKeywords: StateFlow<String> = settings.danmakuSyncedKeywords
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    val danmakuSyncEnabled: StateFlow<Boolean> = settings.danmakuSyncEnabled
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** Feedback for 同步B站屏蔽词, shown under the button. */
    private val _danmakuSyncMessage = MutableStateFlow<String?>(null)
    val danmakuSyncMessage: StateFlow<String?> = _danmakuSyncMessage.asStateFlow()

    private val _danmakuSyncing = MutableStateFlow(false)
    val danmakuSyncing: StateFlow<Boolean> = _danmakuSyncing.asStateFlow()

    // ---- 应用内更新 ----

    /** Whether the app checks for updates by itself at launch. */
    val autoUpdate: StateFlow<Boolean> = settings.autoUpdate
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /**
     * Which releases the updater may offer.
     *
     * The other update axis, the build type, is fixed by the installed package
     * and is therefore not a setting.
     */
    val updateChannel: StateFlow<UpdateChannel> = settings.updateChannel
        .stateIn(viewModelScope, SharingStarted.Eagerly, UpdateChannel.Stable)

    fun setUpdateChannel(channel: UpdateChannel) {
        viewModelScope.launch { settings.setUpdateChannel(channel) }
    }

    fun setAutoUpdate(enabled: Boolean) {
        viewModelScope.launch { settings.setAutoUpdate(enabled) }
    }

    // ---- home feed ----

    val homeGrid: StateFlow<Boolean> = settings.homeGrid
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Experimental: read another client's offline cache. */
    val externalCache: StateFlow<Boolean> = settings.externalCache
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** How that cache is read: Shizuku descriptors / copy / automatic. */
    val externalMode: StateFlow<ExternalCacheMode> = settings.externalCacheMode
        .stateIn(viewModelScope, SharingStarted.Eagerly, ExternalCacheMode.Auto)

    /** Shizuku install / authorisation / connection state for the panel. */
    val shizukuState: StateFlow<ShizukuState> = shizuku.state

    private val _externalScan = MutableStateFlow(ExternalCacheUiState())
    val externalScan: StateFlow<ExternalCacheUiState> = _externalScan.asStateFlow()

    fun setExternalCache(enabled: Boolean) {
        viewModelScope.launch {
            settings.setExternalCache(enabled)
            if (enabled) {
                scanExternalCache()
            } else {
                externalSync.drop()
                _externalScan.value = ExternalCacheUiState()
            }
        }
    }

    fun setExternalMode(mode: ExternalCacheMode) {
        viewModelScope.launch {
            settings.setExternalCacheMode(mode)
            shizuku.refresh()
            if (settings.externalCache.first()) scanExternalCache()
        }
    }

    /** Re-reads Shizuku availability; call when the settings page is shown. */
    fun refreshShizuku() = shizuku.refresh()

    fun requestShizukuPermission() = shizuku.requestPermission()

    /**
     * Runs one import now.
     *
     * Called when the switch is turned on and by the 重新检测 action, so the
     * result is visible on this page without having to open 离线缓存 first.
     */
    fun scanExternalCache() {
        if (_externalScan.value.scanning) return
        viewModelScope.launch {
            _externalScan.update { it.copy(scanning = true) }
            shizuku.refresh()
            val scan = runCatching { externalSync.sync() }.getOrNull()
            _externalScan.value = ExternalCacheUiState(scanning = false, scan = scan)
        }
    }

    /** Whether "all files access" is actually granted right now. */
    fun hasExternalAccess(): Boolean = externalCacheAccess.hasAccess()

    fun openExternalAccessSettings() = externalCacheAccess.openAccessSettings()

    /** Experimental: refresh the home feed when the app opens. */
    val homeAutoRefresh: StateFlow<Boolean> = settings.homeAutoRefresh
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    fun setHomeAutoRefresh(enabled: Boolean) {
        viewModelScope.launch { settings.setHomeAutoRefresh(enabled) }
    }

    // ---- 音画设置 ----

    /** Default playback quality (`qn`), 1080P unless changed. */
    val defaultQuality: StateFlow<Int> = settings.defaultQuality
        .stateIn(viewModelScope, SharingStarted.Eagerly, 80)

    val audioPreference: StateFlow<AudioPreference> = settings.audioPreference
        .stateIn(viewModelScope, SharingStarted.Eagerly, AudioPreference.Auto)

    /** Prefer H.264 when a quality tier offers several codecs. */
    val preferAvc: StateFlow<Boolean> = settings.preferAvc
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    fun setPreferAvc(enabled: Boolean) = launch { settings.setPreferAvc(enabled) }

    /** Cap the starting quality at the screen's short side. */
    val autoQualityByScreen: StateFlow<Boolean> = settings.autoQualityByScreen
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    fun setAutoQualityByScreen(enabled: Boolean) = launch { settings.setAutoQualityByScreen(enabled) }

    fun setDefaultQuality(qn: Int) = launch { settings.setDefaultQuality(qn) }

    fun setAudioPreference(preference: AudioPreference) =
        launch { settings.setAudioPreference(preference) }

    // ---- account ----

    val isLoggedIn: StateFlow<Boolean> = session.cookieFlow
        .map { it.isNotEmpty() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Displayed on the account page so the user can see which account is active. */
    val uname: StateFlow<String> = session.unameFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    /** Every account that has signed in here, newest first. */
    val savedAccounts: StateFlow<List<SavedAccount>> = accountStore.accounts
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** The active account's mid, so the list can mark it. */
    val activeMid: StateFlow<Long> = session.midFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0L)

    /**
     * Switches to a remembered account by restoring its cookie.
     *
     * No sign-in is involved: the cookie *is* the session, so writing it back
     * makes every subsequent request act as that account. Accounts whose cookie
     * Bilibili has since expired will simply fail their next call and get
     * dropped by `AccountViewModel`.
     */
    fun switchToAccount(mid: Long) {
        viewModelScope.launch {
            accountStore.cookieOf(mid)?.let { session.save(it) }
        }
    }

    /** Forgets an account, so it can no longer be switched to. */
    fun forgetAccount(mid: Long) {
        viewModelScope.launch {
            accountStore.forget(mid)
            // Forgetting the one in use also signs it out.
            if (mid == activeMid.value) session.clear()
        }
    }

    /** Signs out and keeps local preferences. */
    fun logout() { viewModelScope.launch { session.clear() } }

    fun setThemeMode(mode: ThemeMode) = launch { settings.setThemeMode(mode) }

    fun setDanmakuEnabled(enabled: Boolean) = launch { settings.setDanmakuEnabled(enabled) }

    fun setAutoplayMode(mode: AutoplayMode) = launch { settings.setAutoplayMode(mode) }

    fun setDanmakuScale(value: Float) = launch { settings.setDanmakuScale(value) }

    fun setDanmakuOpacity(value: Float) = launch { settings.setDanmakuOpacity(value) }

    fun setDanmakuArea(value: Float) = launch { settings.setDanmakuArea(value) }

    fun setDanmakuSpeed(value: Float) = launch { settings.setDanmakuSpeed(value) }

    fun toggleDanmakuType(mode: Int) {
        val current = danmakuTypes.value
        val next = if (mode in current) current - mode else current + mode
        // Refuse to end up with nothing selected; the toggle would be a trap.
        if (next.isEmpty()) return
        launch { settings.setDanmakuTypes(next) }
    }

    fun toggleDanmakuShowColor() = launch {
        settings.setDanmakuShowColor(!danmakuShowColor.value)
    }

    fun toggleDanmakuShowAdvanced() = launch {
        settings.setDanmakuShowAdvanced(!danmakuShowAdvanced.value)
    }

    fun setDanmakuKeywords(text: String) = launch { settings.setDanmakuKeywords(text) }

    fun setDanmakuSyncEnabled(enabled: Boolean) = launch {
        settings.setDanmakuSyncEnabled(enabled)
    }

    /**
     * Pulls the account's 弹幕屏蔽词 list and stores it separately from the local
     * list, so signing out or turning sync off never destroys words the user
     * typed here. The two are unioned by the player.
     */
    fun syncDanmakuFilter() {
        if (_danmakuSyncing.value) return
        viewModelScope.launch {
            _danmakuSyncing.value = true
            _danmakuSyncMessage.value = null
            when (val result = repository.danmakuFilterWords()) {
                is Result.Ok -> {
                    val words = result.value
                    settings.setDanmakuSyncedKeywords(words.joinToString("\n"))
                    _danmakuSyncMessage.value = if (words.isEmpty()) {
                        "B站账号里没有屏蔽词"
                    } else {
                        "已同步 ${words.size} 个屏蔽词"
                    }
                }

                is Result.Err -> _danmakuSyncMessage.value = result.message
            }
            _danmakuSyncing.value = false
        }
    }

    /** 重置弹幕设置: back to the documented defaults, in one pass. */
    fun resetDanmakuSettings() = launch {
        settings.setDanmakuScale(1f)
        settings.setDanmakuOpacity(1f)
        settings.setDanmakuArea(1f)
        settings.setDanmakuSpeed(8f)
        settings.setDanmakuTypes(
            setOf(DanmakuMode.SCROLL, DanmakuMode.BOTTOM, DanmakuMode.TOP),
        )
        settings.setDanmakuShowColor(true)
        settings.setDanmakuShowAdvanced(true)
        settings.setDanmakuKeywords("")
    }

    fun setHomeGrid(enabled: Boolean) = launch { settings.setHomeGrid(enabled) }

    // ---- 1.16 experiments and storage ----

    /** Experimental: two-column 动态 on a user's space. */
    val dynamicGrid: StateFlow<Boolean> = settings.dynamicGrid
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun setDynamicGrid(enabled: Boolean) = launch { settings.setDynamicGrid(enabled) }

    /** Experimental: play qualities above what the decoder list advertises. */
    val forceQuality: StateFlow<Boolean> = settings.forceUnsupportedQuality
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun setForceQuality(enabled: Boolean) = launch { settings.setForceUnsupportedQuality(enabled) }

    /** 播放时保持屏幕常亮. */
    val keepScreenOn: StateFlow<Boolean> = settings.keepScreenOn
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun setKeepScreenOn(enabled: Boolean) = launch { settings.setKeepScreenOn(enabled) }

    /** Delete downloads older than [cacheKeepDays] when the app starts. */
    val cacheAutoClean: StateFlow<Boolean> = settings.cacheAutoClean
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun setCacheAutoClean(enabled: Boolean) = launch { settings.setCacheAutoClean(enabled) }

    /** Retention window in days, 7 / 30 / 90 / 180. */
    val cacheKeepDays: StateFlow<Int> = settings.cacheKeepDays
        .stateIn(viewModelScope, SharingStarted.Eagerly, 30)

    fun setCacheKeepDays(days: Int) = launch { settings.setCacheKeepDays(days) }

    /** Result of 立即清理, shown under the button. */
    private val _cacheCleanMessage = MutableStateFlow<String?>(null)
    val cacheCleanMessage: StateFlow<String?> = _cacheCleanMessage.asStateFlow()

    /**
     * Deletes every finished download now.
     *
     * Runs on the same index the 我的缓存 list renders, so the rows disappear as
     * it goes; a failed delete is counted and reported instead of being swallowed.
     */
    fun clearAllDownloads() {
        _cacheCleanMessage.value = null
        viewModelScope.launch {
            val result = runCatching { cacheCleaner.clearAll() }.getOrNull()
            _cacheCleanMessage.value = when {
                result == null -> "清理失败"
                result.second > 0 -> "已清理 ${result.first} 个缓存，${result.second} 个删除失败"
                result.first == 0 -> "没有可清理的缓存"
                else -> "已清理 ${result.first} 个缓存"
            }
        }
    }

    /** Total bytes currently taken by downloads, for the line above the button. */
    val cacheSize: StateFlow<Long> = cacheCleaner.sizeFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, 0L)

    /**
     * Signs out.
     *
     * @param keepLocalData when true only the session is dropped — preferences
     *   and the device fingerprint survive, which is what "switch account but
     *   keep my settings" means. When false everything local is wiped.
     */
    fun switchAccount(keepLocalData: Boolean) {
        viewModelScope.launch {
            session.clear()
            if (!keepLocalData) settings.clear()
        }
    }

    private fun launch(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }
}
