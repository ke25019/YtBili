package com.ytstyle.bili.ui.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ytstyle.bili.ui.components.CompactSlider
import com.ytstyle.bili.ui.theme.AppTheme
import com.ytstyle.bili.ui.theme.YtColors
import kotlin.math.roundToInt

/**
 * 弹幕设置, shared by the player and the settings page.
 *
 * One component rather than two: the same four sliders and the same mode filter
 * used to exist only under 设置 → 弹幕设置, while the player had no way to reach
 * them at all — which is exactly what "在播放器里新增弹幕设置" asks for. Both
 * callers therefore read and write the same stored values, and a change made
 * mid-playback takes effect immediately.
 *
 * The bounds are the ones the store documents: 显示区域 25–100 % of the picture,
 * 不透明度 30–100 %, 字体大小 50–150 %, 弹幕速度 4–14 s to cross the screen.
 *
 * [onDark] switches the palette for the landscape panel, which floats over the
 * video on a translucent dark card.
 */
@Composable
fun DanmakuSettingsPanel(
    scale: Float,
    opacity: Float,
    area: Float,
    speed: Float,
    types: Set<Int>,
    onScale: (Float) -> Unit,
    onOpacity: (Float) -> Unit,
    onArea: (Float) -> Unit,
    onSpeed: (Float) -> Unit,
    onToggleType: (Int) -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
    onDark: Boolean = false,
    showColor: Boolean = true,
    showAdvanced: Boolean = true,
    keywords: String = "",
    syncedWords: List<String> = emptyList(),
    syncEnabled: Boolean = true,
    syncing: Boolean = false,
    syncMessage: String? = null,
    onToggleColor: () -> Unit = {},
    onToggleAdvanced: () -> Unit = {},
    onKeywords: (String) -> Unit = {},
    onToggleSync: () -> Unit = {},
    onSync: () -> Unit = {},
    /** Pushes words typed here to the account (the account's copy is kept). */
    onUpload: () -> Unit = {},
    /** Removes one word; a cloud word is removed from Bilibili as well. */
    onDeleteWord: (String) -> Unit = {},
) {
    val labelColor = if (onDark) Color.White else AppTheme.colors.onBackground
    val valueColor = if (onDark) Color(0xCCFFFFFF) else AppTheme.colors.onBackgroundSecondary
    val dividerColor = if (onDark) Color(0x33FFFFFF) else AppTheme.colors.divider

    Column(modifier = modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "弹幕设置",
                color = labelColor,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = "重置弹幕设置",
                color = if (onDark) Color(0xCCFFFFFF) else YtColors.Red,
                fontSize = 12.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onReset)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }

        Spacer(Modifier.height(8.dp))

        SettingSlider(
            label = "显示区域",
            valueText = "${(area * 100).roundToInt()}%",
            value = area,
            range = 0.25f..1f,
            onValueChange = onArea,
            labelColor = labelColor,
            valueColor = valueColor,
        )
        SettingSlider(
            label = "不透明度",
            valueText = "${(opacity * 100).roundToInt()}%",
            value = opacity,
            range = 0.3f..1f,
            onValueChange = onOpacity,
            labelColor = labelColor,
            valueColor = valueColor,
        )
        SettingSlider(
            label = "字体大小",
            valueText = "${(scale * 100).roundToInt()}%",
            value = scale,
            range = 0.5f..1.5f,
            onValueChange = onScale,
            labelColor = labelColor,
            valueColor = valueColor,
        )
        SettingSlider(
            label = "弹幕速度",
            // Larger traverse time is a slower comment, which is how the
            // official wording reads.
            valueText = when {
                speed <= 6f -> "快"
                speed >= 11f -> "慢"
                else -> "适中"
            },
            value = speed,
            range = 4f..14f,
            onValueChange = onSpeed,
            labelColor = labelColor,
            valueColor = valueColor,
        )

        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(dividerColor))
        Spacer(Modifier.height(10.dp))

        Text(
            text = "按弹幕类型屏蔽",
            color = labelColor,
            fontSize = 13.sp,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TypeChip(
                label = "固定",
                selected = DanmakuMode.TOP in types,
                onDark = onDark,
                onClick = { onToggleType(DanmakuMode.TOP) },
            )
            TypeChip(
                label = "滚动",
                selected = DanmakuMode.SCROLL in types,
                onDark = onDark,
                onClick = { onToggleType(DanmakuMode.SCROLL) },
            )
            TypeChip(
                label = "底端",
                selected = DanmakuMode.BOTTOM in types,
                onDark = onDark,
                onClick = { onToggleType(DanmakuMode.BOTTOM) },
            )
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TypeChip(
                label = "彩色",
                selected = showColor,
                onDark = onDark,
                onClick = onToggleColor,
            )
            TypeChip(
                label = "高级",
                selected = showAdvanced,
                onDark = onDark,
                onClick = onToggleAdvanced,
            )
        }

        Spacer(Modifier.height(12.dp))
        Box(Modifier.fillMaxWidth().height(0.5.dp).background(dividerColor))
        Spacer(Modifier.height(10.dp))

        // 屏蔽词: one list, two sources.
        //
        // The local list and the account's list used to be two panes with
        // different rules (one editable, one read-only), which made "which list
        // is this word in?" the user's problem. They are merged here: every word
        // is one row, cloud rows carry a 云端 tag, and 删除 removes it from
        // Bilibili as well as from this device.
        //
        // 添加 is an explicit button rather than the old 400 ms debounce: typing
        // a word and closing the sheet lost it.
        Text(text = "弹幕屏蔽词", color = labelColor, fontSize = 13.sp)
        Spacer(Modifier.height(6.dp))
        val localWords = remember(keywords) {
            keywords.lines().map { it.trim() }.filter { it.isNotEmpty() }
        }
        val cloudWords = remember(syncedWords) { syncedWords.map { it.trim() }.filter { it.isNotEmpty() } }
        val allWords = remember(localWords, cloudWords) {
            (localWords + cloudWords.filterNot { it in localWords }).distinct()
        }
        var draft by remember { mutableStateOf("") }
        fun addDraft() {
            val word = draft.trim()
            if (word.isEmpty()) return
            if (word !in localWords) onKeywords((localWords + word).joinToString("\n"))
            draft = ""
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (onDark) Color(0x22FFFFFF) else AppTheme.colors.chipBackground)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                if (draft.isEmpty()) {
                    Text(
                        text = "输入要屏蔽的词，/…/ 表示正则",
                        color = if (onDark) Color(0x66FFFFFF) else AppTheme.colors.onBackgroundSecondary,
                        fontSize = 12.sp,
                    )
                }
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    textStyle = TextStyle(
                        color = if (onDark) Color.White else AppTheme.colors.onBackground,
                        fontSize = 12.sp,
                    ),
                    cursorBrush = SolidColor(YtColors.Red),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { addDraft() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = "添加",
                color = if (draft.isBlank()) {
                    if (onDark) Color(0x55FFFFFF) else AppTheme.colors.onBackgroundSecondary
                } else {
                    YtColors.Red
                },
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = draft.isNotBlank()) { addDraft() }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
        Spacer(Modifier.height(6.dp))
        if (allWords.isEmpty()) {
            Text(
                text = "还没有屏蔽词",
                color = if (onDark) Color(0x66FFFFFF) else AppTheme.colors.onBackgroundSecondary,
                fontSize = 11.sp,
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 180.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (onDark) Color(0x22FFFFFF) else AppTheme.colors.chipBackground)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                allWords.forEach { word ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (word in cloudWords) {
                            Text(
                                text = "云端",
                                color = if (onDark) Color(0x88FFFFFF) else AppTheme.colors.onBackgroundSecondary,
                                fontSize = 9.sp,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(if (onDark) Color(0x33FFFFFF) else AppTheme.colors.chipBackground)
                                    .padding(horizontal = 4.dp, vertical = 1.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            text = word,
                            color = if (onDark) Color(0xCCFFFFFF) else AppTheme.colors.onBackground,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f).padding(vertical = 4.dp),
                        )
                        Text(
                            text = "删除",
                            color = if (onDark) Color(0xAAFFFFFF) else AppTheme.colors.onBackgroundSecondary,
                            fontSize = 11.sp,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { onDeleteWord(word) }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "从B站同步",
                color = if (syncing) {
                    if (onDark) Color(0x66FFFFFF) else AppTheme.colors.onBackgroundSecondary
                } else {
                    if (onDark) Color(0xCCFFFFFF) else YtColors.Red
                },
                fontSize = 12.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = !syncing, onClick = onSync)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            )
            Text(
                text = "上传到B站",
                color = if (syncing || localWords.isEmpty()) {
                    if (onDark) Color(0x66FFFFFF) else AppTheme.colors.onBackgroundSecondary
                } else {
                    if (onDark) Color(0xCCFFFFFF) else YtColors.Red
                },
                fontSize = 12.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = !syncing && localWords.isNotEmpty(), onClick = onUpload)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            )
            Spacer(Modifier.weight(1f))
            if (syncing) {
                CircularProgressIndicator(
                    color = YtColors.Red,
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp,
                )
            } else {
                // Off means "ignore the account's list but keep it stored",
                // which is what signing out should not destroy.
                Switch(
                    checked = syncEnabled,
                    onCheckedChange = { onToggleSync() },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = YtColors.Red,
                        uncheckedThumbColor = Color.White,
                        uncheckedTrackColor = labelColor.copy(alpha = 0.25f),
                    ),
                )
            }
        }
        syncMessage?.let { message ->
            Text(
                text = message,
                color = if (onDark) Color(0xCCFFFFFF) else AppTheme.colors.onBackgroundSecondary,
                fontSize = 11.sp,
            )
        }    }
}

@Composable
private fun SettingSlider(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    labelColor: Color,
    valueColor: Color,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text = label, color = labelColor, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text(text = valueText, color = valueColor, fontSize = 12.sp)
        }
        CompactSlider(
            value = value.coerceIn(range.start, range.endInclusive),
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = YtColors.Red,
                activeTrackColor = YtColors.Red,
                inactiveTrackColor = labelColor.copy(alpha = 0.25f),
            ),
        )
    }
}

@Composable
private fun TypeChip(
    label: String,
    selected: Boolean,
    onDark: Boolean,
    onClick: () -> Unit,
) {
    val background = when {
        selected -> YtColors.Red
        onDark -> Color(0x33FFFFFF)
        else -> AppTheme.colors.chipBackground
    }
    val content = when {
        selected -> Color.White
        onDark -> Color.White
        else -> AppTheme.colors.onBackground
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(background)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            color = content,
            fontSize = 13.sp,
            style = MaterialTheme.typography.labelMedium,
        )
    }
}
