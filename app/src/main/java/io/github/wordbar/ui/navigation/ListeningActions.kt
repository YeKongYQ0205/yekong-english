package io.github.wordbar.ui.navigation

import android.content.Context
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.wordbar.engine.SessionStartResult
import io.github.wordbar.engine.WordPlaybackCoordinator
import io.github.wordbar.model.StudySessionMode
import io.github.wordbar.model.WordEntry
import io.github.wordbar.overlay.OverlayWordService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 首页和词库列表共用启动入口，启动期间忽略重复请求。 */
internal class ListeningActions(
    private val context: Context,
    private val coordinator: WordPlaybackCoordinator,
    private val scope: CoroutineScope,
    private val openPlayer: () -> Unit,
) {
    private var starting = false
    var preparingStudy by mutableStateOf<StudySessionMode?>(null)
        private set

    fun study(mode: StudySessionMode) {
        val current = coordinator.snapshot.value
        if (current.isOverlayRunning && current.playlistTitle == null && current.sessionMode == mode) {
            openPlayer()
            return
        }
        start(mode) {
            when (coordinator.prepareSession(mode)) {
                SessionStartResult.EMPTY_UNLEARNED -> "本词书已学完，可点击回顾"
                SessionStartResult.EMPTY_LEARNED -> "暂无已学单词"
                SessionStartResult.STARTED -> null
            }
        }
    }

    fun listen(title: String, words: List<WordEntry>) = start {
        if (coordinator.preparePlaylist(title, words)) null else "当前列表暂无可播放的单词"
    }

    private fun start(mode: StudySessionMode? = null, prepare: suspend () -> String?) {
        if (starting) return
        starting = true
        scope.launch {
            try {
                preparingStudy = mode
                // 记录启动前的展示轮次，判断本次请求是否切换了播放内容。
                val previous = coordinator.snapshot.value
                val error = prepare()
                val current = coordinator.snapshot.value
                when {
                    error != null -> Toast.makeText(context, error, Toast.LENGTH_SHORT).show()
                    current.isOverlayRunning -> {
                        // 再次打开同一列表时，保留用户主动暂停的状态。
                        if (previous.revision != current.revision) coordinator.setPaused(false)
                        openPlayer()
                    }
                    OverlayWordService.startSafely(context) -> openPlayer()
                    else -> {
                        Toast.makeText(context, "暂时无法开始随身听，请检查后台运行权限", Toast.LENGTH_LONG).show()
                        if (current.playlistTitle != null && coordinator.snapshot.value == current) {
                            coordinator.setOverlayRunning(false)
                            coordinator.restoreBookAfterPlaylistStops()
                        }
                    }
                }
            } finally {
                preparingStudy = null
                starting = false
            }
        }
    }
}
