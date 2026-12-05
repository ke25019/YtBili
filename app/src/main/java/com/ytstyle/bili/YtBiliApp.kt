package com.ytstyle.bili

import android.app.Application
import com.ytstyle.bili.data.download.CacheCleaner
import com.ytstyle.bili.data.log.AppLog
import com.ytstyle.bili.data.repo.BiliRepository
import com.ytstyle.bili.data.session.SessionStore
import com.ytstyle.bili.data.settings.SettingsStore
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class YtBiliApp : Application() {

    @Inject
    lateinit var session: SessionStore

    @Inject
    lateinit var repository: BiliRepository

    @Inject
    lateinit var settings: SettingsStore

    @Inject
    lateinit var cacheCleaner: CacheCleaner

    override fun onCreate() {
        super.onCreate()
        // First, so everything after it — including a crash — lands in the file.
        AppLog.init(this)
        AppLog.installCrashHandler()

        // The OkHttp interceptor reads the cached cookies synchronously, so the
        // persisted session must be in memory before the first request fires.
        // buvid is then fetched once so early requests carry a fingerprint.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            session.prime()
            repository.ensureBuvid()
        }

        // 自动清理缓存: once per launch, off the main thread, and never in the
        // way of the first frame. Only the *temp* directories are touched —
        // downloaded videos are content, and an unattended job must not delete
        // them. A failure is logged rather than shown.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching {
                if (settings.cacheAutoClean.first()) {
                    val days = settings.cacheKeepDays.first()
                    val (deleted, failed) = cacheCleaner.purgeTempOlderThan(days)
                    if (deleted > 0 || failed > 0) {
                        AppLog.i("cache", "auto clean temp: deleted=$deleted failed=$failed days=$days")
                    }
                }
            }
        }
    }
}
