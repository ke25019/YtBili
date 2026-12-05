package com.ytstyle.bili.ui.player

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import com.ytstyle.bili.data.danmaku.DanmakuItem
import kotlin.math.max

/** Danmaku modes Bilibili uses. */
object DanmakuMode {
    const val SCROLL = 1
    const val BOTTOM = 4
    const val TOP = 5
}

/**
 * User-configurable danmaku appearance, mirroring Bilibili's own danmaku
 * settings sheet.
 */
data class DanmakuConfig(
    val enabled: Boolean = true,
    /** Font scale, 0.5x – 1.5x. */
    val scale: Float = 1f,
    /** Overall opacity, 0.3 – 1.0. */
    val opacity: Float = 1f,
    /** Fraction of the player height that may hold danmaku, 0.25 – 1.0. */
    val area: Float = 1f,
    /** Seconds for a comment to cross the screen; larger is slower. */
    val traverseSeconds: Float = 8f,
    /** Modes to render; empty means all. */
    val types: Set<Int> = setOf(DanmakuMode.SCROLL, DanmakuMode.BOTTOM, DanmakuMode.TOP),
    /** Speed multiplier from long-press fast-forward. */
    val speedMultiplier: Float = 1f,
    /** 彩色: off hides every danmaku whose colour is not white. */
    val showColor: Boolean = true,
    /** 高级: off hides modes 7/8/9 (positioned/scripted comments). */
    val showAdvanced: Boolean = true,
    /**
     * Blocked words, like Bilibili's own 屏蔽词 list.
     *
     * A word wrapped in slashes (`/ab+c/`) is a case-insensitive regular
     * expression; anything else is a case-insensitive substring. An invalid
     * expression is ignored instead of silencing every comment.
     */
    val blockedWords: List<String> = emptyList(),
)

/** True for the modes Bilibili classifies as 高级弹幕. */
internal fun isAdvancedMode(mode: Int): Boolean = mode == 7 || mode == 8 || mode == 9

/**
 * How long a 固定弹幕 stays on screen.
 *
 * Fixed comments do not travel, so their lifetime is not derived from the
 * scrolling speed; the official client holds them for roughly four seconds.
 */
internal const val FIXED_DANMAKU_DURATION_MS = 4_200L

/** Rows a fixed-danmaku stack may use before it starts sharing the lowest one. */
private const val MAX_FIXED_ROWS = 24

/**
 * Applies the type/colour/keyword filters once, before anything is measured or
 * bucketed. Filtering inside the draw loop would re-run the keyword match for
 * every visible comment on every frame.
 */
private fun visibleDanmaku(items: List<DanmakuItem>, config: DanmakuConfig): List<DanmakuItem> {
    val rules = config.blockedWords.mapNotNull(::compileWordRule)
    return items.filter { item ->
        if (item.mode !in config.types) return@filter false
        if (!config.showColor && (item.color and 0xFFFFFF) != 0xFFFFFF) return@filter false
        if (!config.showAdvanced && isAdvancedMode(item.mode)) return@filter false
        rules.none { it.containsMatchIn(item.text) }
    }
}

private fun compileWordRule(raw: String): Regex? {
    val word = raw.trim()
    if (word.isEmpty()) return null
    val pattern = if (word.length > 2 && word.startsWith("/") && word.endsWith("/")) {
        word.substring(1, word.length - 1)
    } else {
        Regex.escape(word)
    }
    return runCatching { Regex(pattern, RegexOption.IGNORE_CASE) }.getOrNull()
}

/**
 * Renders danmaku over the video surface.
 *
 * Scrolling comments are assigned to "lanes": a comment takes the first lane
 * whose previous occupant will have cleared the right edge before this one
 * arrives. That is the same collision rule the official client uses.
 *
 * 固定弹幕 (top/bottom) get the same treatment through [assignFixedRows]. They
 * used to be drawn at one hard-coded y each, so every top comment sat on the
 * very first row and piled up on top of the previous one regardless of the
 * configured display area.
 *
 * Three things exist specifically to keep the frame rate up, because the naive
 * version dropped frames badly:
 *
 *  1. **Text is measured once and cached.** Measuring every visible comment on
 *     every frame was the single biggest cost.
 *  2. **Comments are bucketed by second**, so a frame walks ~13 buckets instead
 *     of filtering the whole list.
 *  3. **The outline is a text shadow**, not eight offset stroke passes.
 *
 * Tapping a comment copies its text. The gesture handling is hand-rolled
 * rather than [androidx.compose.foundation.gestures.detectTapGestures] because
 * that helper consumes every press it sees, which would stop a tap on empty
 * picture from toggling the player chrome.
 *
 * [videoAspectRatio] is the width/height of the video itself; danmaku are
 * clipped to the letterboxed video rectangle so they never appear over the
 * black bars outside the picture.
 */
@Composable
fun DanmakuOverlay(
    items: List<DanmakuItem>,
    positionMs: () -> Long,
    isPlaying: Boolean,
    videoAspectRatio: Float?,
    config: DanmakuConfig,
    modifier: Modifier = Modifier,
) {
    if (!config.enabled || items.isEmpty() || config.types.isEmpty()) return

    val context = LocalContext.current

    // Type/colour/keyword filtering happens once per config or list change, not
    // once per comment per frame.
    val visibleItems = remember(
        items,
        config.types,
        config.showColor,
        config.showAdvanced,
        config.blockedWords,
    ) {
        visibleDanmaku(items, config)
    }
    if (visibleItems.isEmpty()) return

    val textMeasurer = rememberTextMeasurer()

    // One state write per frame is what re-runs the draw block.
    var frameNanos by remember { mutableLongStateOf(0L) }
    LaunchedEffect(isPlaying) {
        while (isPlaying) {
            withFrameNanos { frameNanos = it }
        }
    }

    val buckets = remember(visibleItems) { bucketBySecond(visibleItems) }
    val layouts = remember(visibleItems) { HashMap<DanmakuItem, TextLayoutResult>(visibleItems.size) }
    val styleCache = remember(visibleItems) { HashMap<Int, TextStyle>(8) }
    val fixedRows = remember(visibleItems) { assignFixedRows(visibleItems) }

    // Rectangles drawn on the last frame, for hit testing. A plain map: it is
    // only read when a finger goes down, so it does not need to be observable.
    val hitAreas = remember { ArrayList<Pair<Rect, String>>(64) }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val hit = hitAreas.lastOrNull { it.first.contains(down.position) }
                    if (hit == null) {
                        // Nothing under the finger: leave the event alone so the
                        // surface keeps its show/hide-chrome tap.
                        return@awaitEachGesture
                    }
                    val up = waitForUpOrCancellation()
                    if (up != null) {
                        up.consume()
                        copyDanmaku(context, hit.second)
                    }
                }
            },
    ) {
        @Suppress("UNUSED_EXPRESSION") frameNanos

        val now = positionMs()
        val videoRect = fittedVideoRect(size, videoAspectRatio)
        if (videoRect.width <= 0f || videoRect.height <= 0f) return@Canvas

        hitAreas.clear()

        // `area` shrinks the region comments may occupy, keeping the bottom of
        // the picture clear.
        val usableHeight = videoRect.height * config.area.coerceIn(0.25f, 1f)
        val laneHeight = dp(28)
        val laneCount = max(1, (usableHeight / laneHeight).toInt())
        val laneFreeAt = LongArray(laneCount)

        val traverse = (config.traverseSeconds / max(config.speedMultiplier, 0.25f))
            .coerceIn(2f, 20f) * 1000f

        val firstSecond = ((now - traverse.toLong()) / 1000L).toInt()
        val lastSecond = ((now + 300L) / 1000L).toInt()

        for (second in firstSecond..lastSecond) {
            val bucket = buckets[second] ?: continue
            for (item in bucket) {
                // Mode filter: Bilibili lets each type be switched off.
                if (item.mode !in config.types) continue

                val layout = layoutFor(item, layouts, textMeasurer, styleCache, config)
                when (item.mode) {
                    DanmakuMode.BOTTOM -> {
                        val row = fixedRows[item] ?: continue
                        if (row >= laneCount) continue
                        drawFixed(
                            layout = layout,
                            rect = videoRect,
                            y = videoRect.top + usableHeight - (row + 1) * laneHeight,
                            hits = hitAreas,
                            text = item.text,
                        )
                    }

                    DanmakuMode.TOP -> {
                        val row = fixedRows[item] ?: continue
                        if (row >= laneCount) continue
                        drawFixed(
                            layout = layout,
                            rect = videoRect,
                            y = videoRect.top + row * laneHeight,
                            hits = hitAreas,
                            text = item.text,
                        )
                    }

                    else -> drawScrolling(
                        item = item,
                        layout = layout,
                        now = now,
                        rect = videoRect,
                        laneHeight = laneHeight,
                        laneFreeAt = laneFreeAt,
                        traverse = traverse,
                        hits = hitAreas,
                    )
                }
            }
        }
    }
}

/**
 * Places every 固定弹幕 on its own row.
 *
 * They do not move horizontally, so two comments of the same mode may share a
 * row only if the older one has already left. Rows are assigned in time order:
 * the first row whose previous occupant is gone wins, and a comment that arrives
 * while every row is busy reuses the row that frees up first — the same
 * "best effort" stacking the official client does. Top and bottom comments are
 * counted separately, since they occupy opposite edges of the picture.
 */
internal fun assignFixedRows(items: List<DanmakuItem>): Map<DanmakuItem, Int> {
    val result = HashMap<DanmakuItem, Int>()
    val rowFreeAt = mapOf(
        DanmakuMode.TOP to HashMap<Int, Long>(),
        DanmakuMode.BOTTOM to HashMap<Int, Long>(),
    )
    val ordered = items.filter { it.mode == DanmakuMode.TOP || it.mode == DanmakuMode.BOTTOM }
        .sortedBy { it.timeMs }
    for (item in ordered) {
        val rows = rowFreeAt[item.mode] ?: continue
        val startsAt = item.timeMs
        val free = (0 until MAX_FIXED_ROWS).firstOrNull { (rows[it] ?: Long.MIN_VALUE) <= startsAt }
        val row = if (free != null) {
            free
        } else {
            // Every row is occupied: take the one that clears first so the new
            // comment lands as low in the stack as possible.
            rows.minByOrNull { it.value }?.key ?: 0
        }
        rows[row] = startsAt + FIXED_DANMAKU_DURATION_MS
        result[item] = row
    }
    return result
}

/** Copies a comment and tells the user, the same way the official client does. */
private fun copyDanmaku(context: Context, text: String) {
    if (text.isBlank()) return
    runCatching {
        val manager = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        manager?.setPrimaryClip(ClipData.newPlainText("弹幕", text))
        Toast.makeText(context, "已复制弹幕", Toast.LENGTH_SHORT).show()
    }
}

/**
 * The rectangle the video actually occupies inside [container], assuming a
 * fit-centre resize. Danmaku are clipped to this so they never spill onto the
 * letterbox bars.
 */
internal fun fittedVideoRect(container: Size, aspectRatio: Float?): Rect {
    if (aspectRatio == null || aspectRatio <= 0f || container.width <= 0f || container.height <= 0f) {
        return Rect(0f, 0f, container.width, container.height)
    }
    val containerAspect = container.width / container.height
    return if (containerAspect > aspectRatio) {
        // Wider than the video: bars left and right.
        val width = container.height * aspectRatio
        val left = (container.width - width) / 2f
        Rect(left, 0f, left + width, container.height)
    } else {
        // Narrower than the video: bars above and below.
        val height = container.width / aspectRatio
        val top = (container.height - height) / 2f
        Rect(0f, top, container.width, top + height)
    }
}

/** Groups comments into one-second buckets keyed by their start second. */
private fun bucketBySecond(items: List<DanmakuItem>): Map<Int, List<DanmakuItem>> {
    val map = HashMap<Int, MutableList<DanmakuItem>>()
    items.forEach { item ->
        map.getOrPut((item.timeMs / 1000L).toInt()) { mutableListOf() }.add(item)
    }
    return map
}

/**
 * Returns the measured layout for [item], measuring on first use.
 *
 * The cache key includes the scale and opacity so that changing either setting
 * re-measures rather than reusing a stale layout.
 */
private fun layoutFor(
    item: DanmakuItem,
    cache: HashMap<DanmakuItem, TextLayoutResult>,
    measurer: TextMeasurer,
    styleCache: HashMap<Int, TextStyle>,
    config: DanmakuConfig,
): TextLayoutResult = cache.getOrPut(item) {
    val key = (item.fontSize shl 24) xor item.color xor
        (config.scale * 100f).toInt() xor (config.opacity * 100f).toInt()
    val style = styleCache.getOrPut(key) {
        TextStyle(
            fontSize = (item.fontSize * 0.62f * config.scale).sp,
            fontWeight = FontWeight.Medium,
            color = Color(item.color or 0xFF000000.toInt()).copy(alpha = config.opacity),
            // A single shadow replaces eight stroke passes.
            shadow = Shadow(
                color = Color.Black.copy(alpha = 0.85f * config.opacity),
                offset = Offset(0f, 0f),
                blurRadius = 3f,
            ),
        )
    }
    measurer.measure(text = item.text, style = style, maxLines = 1)
}

private fun DrawScope.drawScrolling(
    item: DanmakuItem,
    layout: TextLayoutResult,
    now: Long,
    rect: Rect,
    laneHeight: Float,
    laneFreeAt: LongArray,
    traverse: Float,
    hits: MutableList<Pair<Rect, String>>,
) {
    val textWidth = layout.size.width.toFloat()
    val elapsed = (now - item.timeMs).toFloat()
    if (elapsed < 0f || elapsed > traverse) return

    val progress = elapsed / traverse
    val x = rect.right - (rect.width + textWidth) * progress
    if (x > rect.right || x + textWidth < rect.left) return

    val lane = laneFreeAt.indexOfFirst { it <= item.timeMs }
    if (lane < 0) return
    laneFreeAt[lane] = item.timeMs + (textWidth / (rect.width + textWidth) * traverse).toLong()

    val top = rect.top + lane * laneHeight + laneHeight * 0.25f
    drawText(
        textLayoutResult = layout,
        topLeft = Offset(x, top),
    )
    hits += Rect(x, top, x + textWidth, top + layout.size.height) to item.text
}

private fun DrawScope.drawFixed(
    layout: TextLayoutResult,
    rect: Rect,
    y: Float,
    hits: MutableList<Pair<Rect, String>>,
    text: String,
) {
    val width = layout.size.width.toFloat()
    val x = rect.left + (rect.width - width) / 2f
    if (x < rect.left) return
    drawText(textLayoutResult = layout, topLeft = Offset(x, y))
    hits += Rect(x, y, x + width, y + layout.size.height) to text
}

/** Converts dp to pixels inside a draw scope. */
private fun DrawScope.dp(value: Int): Float = value * density
