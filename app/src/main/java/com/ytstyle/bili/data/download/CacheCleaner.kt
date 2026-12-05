package com.ytstyle.bili.data.download

import android.content.Context
import com.ytstyle.bili.data.log.AppLog
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Deletes 离线缓存 — the app's own downloads, and nothing else.
 *
 * The auto-clean switch and the 立即清理 button share this code, so both report
 * the same counts and both leave the index consistent: a row is removed only
 * after its files are gone, and a file that cannot be deleted is counted rather
 * than silently skipped.
 */
@Singleton
class CacheCleaner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: DownloadStore,
    private val manager: DownloadManager,
) {

    /** Bytes currently taken by the download directory. */
    val sizeFlow: Flow<Long> = store.items.map { items ->
        items.sumOf { item ->
            listOf(item.videoPath, item.audioPath).sumOf { path ->
                runCatching { File(path).length() }.getOrDefault(0L)
            }
        }
    }

    /**
     * Removes every download, cancelling anything in flight first.
     *
     * @return deleted count and failed count.
     */
    suspend fun clearAll(): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val items = store.snapshot()
        var deleted = 0
        var failed = 0
        items.forEach { item ->
            val removed = runCatching { manager.remove(item.id) }
            if (removed.isSuccess) {
                deleted++
            } else {
                failed++
                AppLog.w("cache", "delete failed for ${item.id}")
            }
        }
        // The directory itself survives an index that somehow lost an entry:
        // sweeping it last guarantees "清理" really frees the space.
        runCatching { store.root().deleteRecursively() }
        deleted to failed
    }

    /**
     * Removes downloads created before [keepDays] ago.
     *
     * Used by the optional auto-clean on app start. The cutoff is on
     * `createdAt`, the moment the cache was made, which is what "保留最近 N 天"
     * means to a user — not the time they last watched it.
     */
    suspend fun purgeOlderThan(keepDays: Int): Pair<Int, Int> = withContext(Dispatchers.IO) {
        if (keepDays <= 0) return@withContext 0 to 0
        val cutoff = System.currentTimeMillis() - keepDays * 24L * 60L * 60L * 1000L
        val stale = store.snapshot().filter { it.createdAt in 1 until cutoff }
        var deleted = 0
        var failed = 0
        stale.forEach { item ->
            val removed = runCatching { manager.remove(item.id) }
            if (removed.isSuccess) deleted++ else failed++
        }
        deleted to failed
    }
}
