package io.github.wordbar.overlay

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Bundle
import io.github.wordbar.R
import io.github.wordbar.WordBarApplication
import io.github.wordbar.model.PlaybackSnapshot

internal data class ListeningNotification(val paused: Boolean) {
    val title: String get() = "随身听"
    val status: String get() = if (paused) "已暂停" else "播放中"
}

internal fun PlaybackSnapshot.listeningNotification(mode: OverlayDisplayMode = OverlayDisplayMode.BAR) =
    ListeningNotification(isPaused || mode == OverlayDisplayMode.EDGE_DOCKED)

/** 系统媒体按键转发给现有队列，避免锁屏控制和应用内播放各自维护进度。 */
internal class ListeningSession(
    private val context: Context,
    private val command: (String) -> Unit,
    private val pending: (String, Int) -> PendingIntent,
) {
    private val session = MediaSession(context, "WordBar").apply {
        setCallback(object : MediaSession.Callback() {
            override fun onPlay() = command(OverlayWordService.ACTION_PLAY)
            override fun onPause() = command(OverlayWordService.ACTION_PAUSE)
            override fun onSkipToNext() = command(OverlayWordService.ACTION_NEXT_WORD)
            override fun onSkipToPrevious() = command(OverlayWordService.ACTION_PREVIOUS)
            override fun onStop() = command(OverlayWordService.ACTION_STOP)
            override fun onCustomAction(action: String, extras: Bundle?) {
                if (action == OverlayWordService.ACTION_STOP) onStop()
            }
        })
    }

    fun notification(content: ListeningNotification, open: PendingIntent): Notification {
        val paused = content.paused
        session.setSessionActivity(open)
        session.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, content.title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, content.status)
            .build())
        val state = if (paused) PlaybackState.STATE_PAUSED else PlaybackState.STATE_PLAYING
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or PlaybackState.ACTION_SKIP_TO_NEXT or
                PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_STOP)
            .addCustomAction(OverlayWordService.ACTION_STOP, "停止播放", android.R.drawable.ic_menu_close_clear_cancel)
            .setState(state, PlaybackState.PLAYBACK_POSITION_UNKNOWN, if (paused) 0f else 1f)
            .build())
        session.isActive = true
        fun action(icon: Int, name: String, key: String, id: Int) =
            Notification.Action.Builder(android.graphics.drawable.Icon.createWithResource(context, icon),
                name, pending(key, id)).build()
        return Notification.Builder(context, WordBarApplication.CHANNEL_OVERLAY)
            .setSmallIcon(R.drawable.ic_stat_wordbar)
            .setContentTitle(content.title)
            .setContentText(content.status)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .addAction(action(android.R.drawable.ic_media_previous, "上一个", OverlayWordService.ACTION_PREVIOUS, 15))
            .addAction(if (paused) action(android.R.drawable.ic_media_play, "继续", OverlayWordService.ACTION_PLAY, 16)
                else action(android.R.drawable.ic_media_pause, "暂停", OverlayWordService.ACTION_PAUSE, 17))
            .addAction(action(android.R.drawable.ic_media_next, "下一个", OverlayWordService.ACTION_NEXT_WORD, 13))
            .addAction(action(android.R.drawable.ic_menu_close_clear_cancel, "停止播放", OverlayWordService.ACTION_STOP, 18))
            .build()
    }

    fun release() {
        session.isActive = false
        session.setCallback(null)
        session.release()
    }
}
