package io.github.wordbar.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wordbar.di.AppContainer
import io.github.wordbar.model.PlaybackSnapshot
import io.github.wordbar.overlay.OverlayWordService
import io.github.wordbar.ui.components.PlayPauseIcon
import io.github.wordbar.ui.player.positionLabel
import io.github.wordbar.ui.player.wordArrival
import kotlinx.coroutines.launch

@Composable
internal fun MiniPlayer(container: AppContainer, onOpen: () -> Unit) {
    val coordinator = container.coordinator
    // 迷你条直接观察完整播放器的会话，收起和展开时共用同一个播放位置。
    val state by coordinator.snapshot.collectAsState()
    AnimatedVisibility(
        visible = state.isOverlayRunning,
        enter = expandVertically(tween(230), expandFrom = Alignment.Bottom) + fadeIn(tween(160)),
        exit = shrinkVertically(tween(180), shrinkTowards = Alignment.Bottom) + fadeOut(tween(120)),
    ) {
        MiniPlayerContent(container, state, onOpen)
    }
}

@Composable
private fun MiniPlayerContent(container: AppContainer, state: PlaybackSnapshot, onOpen: () -> Unit) {
    val coordinator = container.coordinator
    val settings by coordinator.settings.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surfaceContainer) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier.weight(1f).clipToBounds()
                    .clickable(enabled = state.isOverlayRunning, onClickLabel = "打开随身听", onClick = onOpen)
                    .padding(horizontal = 20.dp, vertical = 9.dp),
            ) {
                Text(
                    state.currentWord?.word ?: "随身听", modifier = Modifier.wordArrival(state, settings),
                    fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, color = colors.onSurface,
                )
                Text(
                    "${state.playlistTitle ?: state.dictName} · ${state.positionLabel}",
                    fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = colors.onSurfaceVariant,
                )
            }
            IconButton(onClick = coordinator::togglePaused, enabled = state.isOverlayRunning) {
                PlayPauseIcon(state.isPaused, if (state.isPaused) "继续播放" else "暂停播放",
                    Modifier.size(24.dp), colors.primary)
            }
            IconButton(onClick = { scope.launch { coordinator.nextWord(allowAutoSpeak = false) } },
                enabled = state.isOverlayRunning) {
                Icon(Icons.Rounded.SkipNext, "下一词")
            }
            IconButton(onClick = { OverlayWordService.stop(context) }, enabled = state.isOverlayRunning) {
                Icon(Icons.Rounded.Stop, "停止随身听", tint = colors.onSurfaceVariant)
            }
        }
    }
}
