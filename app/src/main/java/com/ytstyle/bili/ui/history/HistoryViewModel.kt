package com.ytstyle.bili.ui.history

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.ytstyle.bili.data.net.HistoryItem
import com.ytstyle.bili.data.repo.BiliRepository
import com.ytstyle.bili.data.repo.Result
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class HistoryUiState(
    val items: List<HistoryItem> = emptyList(),
    /**
     * Play counts by bvid.
     *
     * `x/web-interface/history/cursor` carries no `stat` block at all, so the
     * rows have nothing to show until the numbers are fetched separately — this
     * is why 观看记录 had a blank where every other list shows 播放量.
     */
    val viewCounts: Map<String, Long> = emptyMap(),
    val isLoading: Boolean = true,
    val error: String? = null,
)

@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val repository: BiliRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(HistoryUiState())
    val state: StateFlow<HistoryUiState> = _state.asStateFlow()

    init {
        load()
    }

    private fun load() {
        viewModelScope.launch {
            when (val result = repository.history()) {
                is Result.Ok -> {
                    // History includes non-video entries (articles, live rooms);
                    // only archive rows carry a bvid we can open in the player.
                    //
                    // `playableBvid`, not `bvid`: this payload keeps the id under
                    // `history.bvid`, so filtering on the top-level field dropped
                    // every single row and the screen always looked empty.
                    val items = result.value.list.filter { row -> row.playableBvid.isNotEmpty() }
                    _state.update { it.copy(isLoading = false, items = items) }
                    loadViewCounts(items)
                }
                is Result.Err -> _state.update {
                    it.copy(isLoading = false, error = result.message)
                }
            }
        }
    }

    /**
     * Fills in 播放量 for the loaded rows.
     *
     * The only endpoint that reports it per video is `x/web-interface/view`,
     * which returns the whole archive, so the calls are made in small batches
     * (three at a time) and every failure is ignored: a missing count must never
     * turn into an error banner over a list that is already usable.
     */
    private suspend fun loadViewCounts(items: List<HistoryItem>) {
        val bvids = items.map { it.playableBvid }.distinct().take(MAX_VIEW_COUNT_FETCH)
        bvids.chunked(3).forEach { batch ->
            val counts = batch.mapNotNull { bvid ->
                val detail = repository.viewDetail(bvid)
                (detail as? Result.Ok)?.value?.stat?.view?.takeIf { it > 0 }?.let { bvid to it }
            }
            if (counts.isNotEmpty()) {
                _state.update { it.copy(viewCounts = it.viewCounts + counts) }
            }
        }
    }

    private companion object {
        /**
         * How many rows get a play count. One request per video, so this is the
         * point where the extra traffic stops being worth it; the list opens
         * with 30 rows.
         */
        const val MAX_VIEW_COUNT_FETCH = 20
    }
}
