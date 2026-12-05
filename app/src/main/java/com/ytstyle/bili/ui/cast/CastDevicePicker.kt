package com.ytstyle.bili.ui.cast

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ytstyle.bili.data.cast.CastTargetStore
import com.ytstyle.bili.ui.theme.AppTheme
import com.ytstyle.bili.ui.theme.YtColors

/**
 * 连接投屏设备, from the home header.
 *
 * This is the "connect once" half of casting: it only remembers which renderer
 * to use ([CastTargetStore]). Opening a video afterwards sends it there
 * automatically, and the player's own cast sheet keeps working unchanged for
 * one-off switches. Before this, the header's cast icon raised a "尚未实现"
 * notice — it was written before DLNA support existed and never updated.
 */
@Composable
fun CastDevicePicker(
    onDismiss: () -> Unit,
    viewModel: CastViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        if (state.devices.isEmpty() && !state.isDiscovering) viewModel.discover()
    }

    val connected = CastTargetStore.renderer

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = AppTheme.colors.surfaceElevated,
        title = {
            Text(
                text = "投屏",
                style = MaterialTheme.typography.titleMedium,
                color = AppTheme.colors.onBackground,
            )
        },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                if (connected != null) {
                    Text(
                        text = "已连接：${connected.name.ifBlank { "电视" }}。" +
                            "之后打开视频会自动投屏到这个设备。",
                        style = MaterialTheme.typography.bodySmall,
                        color = AppTheme.colors.onBackgroundSecondary,
                    )
                    Spacer(Modifier.height(8.dp))
                } else {
                    Text(
                        text = "选择一台设备后，播放任意视频都会自动投屏。",
                        style = MaterialTheme.typography.bodySmall,
                        color = AppTheme.colors.onBackgroundSecondary,
                    )
                    Spacer(Modifier.height(8.dp))
                }

                when {
                    state.devices.isNotEmpty() -> state.devices.forEach { renderer ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    CastTargetStore.connect(renderer)
                                    onDismiss()
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(modifier = Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Filled.Cast,
                                    contentDescription = null,
                                    tint = if (renderer == connected) {
                                        YtColors.Red
                                    } else {
                                        AppTheme.colors.onBackgroundSecondary
                                    },
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = renderer.name.ifBlank { "未命名设备" },
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (renderer == connected) {
                                    YtColors.Red
                                } else {
                                    AppTheme.colors.onBackground
                                },
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }

                    state.isDiscovering -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            color = YtColors.Red,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "正在搜索同一 Wi-Fi 下的设备…",
                            style = MaterialTheme.typography.bodySmall,
                            color = AppTheme.colors.onBackgroundSecondary,
                        )
                    }

                    else -> Text(
                        text = state.error ?: "没有找到可投屏的设备",
                        style = MaterialTheme.typography.bodySmall,
                        color = AppTheme.colors.onBackgroundSecondary,
                    )
                }
            }
        },
        confirmButton = {
            if (connected != null) {
                TextButton(
                    onClick = {
                        CastTargetStore.disconnect()
                        onDismiss()
                    },
                ) {
                    Text(text = "断开投屏", color = YtColors.Red)
                }
            } else {
                TextButton(onClick = { viewModel.discover() }) {
                    Text(text = "重新搜索", color = YtColors.Red)
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(text = "关闭", color = AppTheme.colors.onBackgroundSecondary)
            }
        },
    )
}
