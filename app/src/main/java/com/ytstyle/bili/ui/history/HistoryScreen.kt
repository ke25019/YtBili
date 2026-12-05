package com.ytstyle.bili.ui.history

import com.ytstyle.bili.ui.theme.AppTheme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ytstyle.bili.ui.components.VideoRow
import com.ytstyle.bili.ui.theme.YtColors
import kotlinx.coroutines.delay

@Composable
fun HistoryScreen(
    onVideoClick: (String) -> Unit,
    onBack: () -> Unit,
    viewModel: HistoryViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    // The tap that opens this screen must not also open a video. Navigation is
    // committed on the same frame the destination is first composed, and the
    // finger's release could otherwise land on the row underneath it — which is
    // exactly "首次点进观看记录后直接退出，再点一次就直接进了视频". The rows stay
    // inert for a beat, the same guard the 私信 @ list uses.
    var interactive by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(350)
        interactive = true
    }

    Column(modifier = Modifier.fillMaxSize().background(AppTheme.colors.background)) {
        SimpleTopBar(title = "观看记录", onBack = onBack)

        when {
            state.isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = YtColors.Red)
            }

            state.items.isEmpty() -> Box(
                Modifier.fillMaxSize().padding(32.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = state.error ?: "暂无观看记录",
                    color = AppTheme.colors.onBackgroundSecondary,
                )
            }

            else -> LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
                // Keyed and navigated on `playableBvid`: the id is nested under
                // `history` on this endpoint, so the top-level field is blank and
                // every row used to key to its own title instead.
                items(state.items, key = { it.playableBvid.ifEmpty { it.title } }) { item ->
                    VideoRow(
                        title = item.title,
                        thumbnailUrl = item.cover,
                        uploaderName = item.author_name,
                        // 0 while the count is still being fetched; VideoRow
                        // hides the line rather than printing "0播放".
                        viewCount = state.viewCounts[item.playableBvid] ?: 0,
                        durationSeconds = item.duration,
                        onClick = {
                            val bvid = item.playableBvid
                            if (interactive && bvid.isNotEmpty()) onVideoClick(bvid)
                        },
                    )
                }
            }
        }
    }
}

/** Shared header for the simple pushed screens. */
@Composable
fun SimpleTopBar(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(AppTheme.colors.background)
            .statusBarsPadding()
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                contentDescription = "返回",
                tint = AppTheme.colors.onBackground,
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = AppTheme.colors.onBackground,
        )
    }
}
