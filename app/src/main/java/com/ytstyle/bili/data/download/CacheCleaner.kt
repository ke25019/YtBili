package com.ytstyle.bili.data.download

import android.content.Context
import coil.imageLoader
import com.ytstyle.bili.data.log.AppLog
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Deletes the two kinds of bytes this app can free, and keeps them apart.
 *
 *  - **临时文件**: everything under `cacheDir` — Coil's image cache, downloaded
 *    thumbnails, WebView leftovers. Disposable by definition; Android may clear
 *    it itself. This is what 设置 → 关于 → 清理缓存 acts on.
 *  - **离线缓存**: the videos the user asked to download, under `filesDir/
 *    downloads`. Deleting those destroys content, so they are only removed from
 *    the cache list, one row at a time or with an explicit 清空 button.
 *
 * Mixing the two was the earlier mistake: the settings switch called "清理缓存"
 * silently deleted downloaded videos.
 */
@Singleton
class CacheCleaner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: DownloadStore,
    private val manager: DownloadManager,
) {

    // ---- 临时文件 ----

    /** Bytes currently held by the cache directories. */
    suspend fun tempSize(): Long = withContext(Dispatchers.IO) {
        listOfNotNull(context.cacheDir, context.externalCacheDir)
            .filter { it.exists() }
            .sumOf { dir -> dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
    }

    /**
     * Empties the cache directories.
     *
     * Coil's disk cache is cleared through its own API first: the files under
     * `cacheDir/image_cache` are also touched by the directory sweep, but letting
     * Coil close them avoids leaving its journal out of sync with the files.
     *
     * @return deleted file count and failed count.
     */
    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    suspend fun clearTemp(): Pair<Int, Int> = withContext(Dispatchers.IO) {
        runCatching { context.imageLoader.diskCache?.clear() }
            .onFailure { AppLog.w("cache", "image cache clear failed: ${it.javaClass.simpleName}") }
        var deleted = 0
        var failed = 0
        listOfNotNull(context.cacheDir, context.externalCacheDir).forEach { dir ->
            val children = dir.listFiles().orEmpty()
            children.forEach { child ->
                val ok = runCatching { child.deleteRecursively() }.getOrDefault(false)
                if (ok) {
                    deleted++
                } else {
                    failed++
                    AppLog.w("cache", "temp delete failed: ${child.name}")
                }
            }
            // The directory itself survives: Android hands it back to the app and
            // removing it makes the next cache write recreate it anyway.
            dir.mkdirs()
        }
        deleted to failed
    }

    /**
     * Deletes cache files last modified before [keepDays] ago.
     *
     * Used by 打开应用时自动清理. The age is taken from each file's own
     * `lastModified`, so a picture cached yesterday stays while last month's
     * leftovers go — the point is to stop the cache growing without bound, not to
     * wipe it on every launch.
     */
    suspend fun purgeTempOlderThan(keepDays: Int): Pair<Int, Int> = withContext(Dispatchers.IO) {
        if (keepDays <= 0) return@withContext 0 to 0
        val cutoff = System.currentTimeMillis() - keepDays * 24L * 60L * 60L * 1000L
        var deleted = 0
        var failed = 0
        listOfNotNull(context.cacheDir, context.externalCacheDir).forEach { dir ->
            if (!dir.exists()) return@forEach
            dir.walkTopDown()
                .filter { it.isFile && it.lastModified() in 1 until cutoff }
                .forEach { file ->
                    val ok = runCatching { file.delete() }.getOrDefault(false)
                    if (ok) deleted++ else failed++
                }
        }
        deleted to failed
    }

    // ---- 离线缓存视频 ----

    /** Bytes currently taken by downloaded videos. */
    suspend fun downloadsSize(): Long = withContext(Dispatchers.IO) {
        store.snapshot().sumOf { item ->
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
    suspend fun clearDownloads(): Pair<Int, Int> = withContext(Dispatchers.IO) {
        val items = store.snapshot()
        var deleted = 0
        var failed = 0
        items.forEach { item ->
            val removed = runCatching { manager.remove(item.id) }
            if (removed.isSuccess) {
                deleted++
            } else {
                failed++
                AppLog.w("cache", "download delete failed for ${item.id}")
            }
        }
        // The directory itself survives an index that somehow lost an entry:
        // sweeping it last guarantees the space is really freed.
        runCatching { store.root().deleteRecursively() }
        deleted to failed
    }
}
