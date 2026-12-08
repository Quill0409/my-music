package jp.quill0409.mymusic

import android.content.Intent
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService

class PlaybackService : MediaSessionService() {
    private var player: ExoPlayer? = null
    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        val exo = ExoPlayer.Builder(this).build()
        player = exo
        mediaSession = MediaSession.Builder(this, exo).build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = mediaSession

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_SET_QUEUE) {
            val uris = intent.getStringArrayListExtra(EXTRA_URIS).orEmpty()
            val titles = intent.getStringArrayListExtra(EXTRA_TITLES).orEmpty()
            val items = uris.mapIndexed { index, value ->
                MediaItem.Builder()
                    .setUri(Uri.parse(value))
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(titles.getOrNull(index) ?: Uri.parse(value).lastPathSegment ?: "Unknown")
                            .build()
                    )
                    .build()
            }
            player?.apply {
                setMediaItems(items)
                prepare()
                if (items.isNotEmpty()) play()
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onDestroy() {
        mediaSession?.release()
        player?.release()
        mediaSession = null
        player = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_SET_QUEUE = "jp.quill0409.mymusic.SET_QUEUE"
        const val EXTRA_URIS = "uris"
        const val EXTRA_TITLES = "titles"
    }
}
