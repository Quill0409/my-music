package jp.quill0409.mymusic
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import org.json.JSONArray

class PlaybackService : MediaSessionService() {
    private var player: ExoPlayer? = null
    private var session: MediaSession? = null
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            player?.let { p ->
                sendBroadcast(Intent(ACTION_PROGRESS).setPackage(packageName).apply {
                    putExtra("position", p.currentPosition)
                    putExtra("duration", if (p.duration > 0) p.duration else 0L)
                    putExtra("playing", p.isPlaying)
                    putExtra("index", p.currentMediaItemIndex)
                })
            }
            handler.postDelayed(this, 500)
        }
    }
    override fun onCreate() {
        super.onCreate()
        val exo = ExoPlayer.Builder(this).build()
        player = exo
        session = MediaSession.Builder(this, exo).build()
        handler.post(tick)
    }
    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_SET_QUEUE -> {
                val queuePath = intent.getStringExtra(EXTRA_QUEUE_FILE)
                val queueText = if (queuePath != null) java.io.File(queuePath).readText(Charsets.UTF_8) else intent.getStringExtra(EXTRA_QUEUE_JSON).orEmpty()
                val q = JSONArray(queueText)
                val index = intent.getIntExtra(EXTRA_START_INDEX, 0)
                val items = (0 until q.length()).map { n ->
                    val row = q.getJSONObject(n)
                    MediaItem.Builder().setUri(row.getString("uri")).setMediaMetadata(
                        MediaMetadata.Builder().setTitle(row.optString("name","Unknown"))
                            .setArtist(row.optString("artist","")).setAlbumTitle(row.optString("album","")).build()
                    ).build()
                }
                player?.apply {
                    setMediaItems(items, index.coerceIn(0,(items.size-1).coerceAtLeast(0)), 0L)
                    prepare()
                    if (items.isNotEmpty()) play()
                }
            }
            ACTION_TOGGLE -> player?.let { if (it.isPlaying) it.pause() else it.play() }
            ACTION_SEEK -> player?.seekTo(intent.getLongExtra("position",0L))
            ACTION_VOLUME -> player?.volume = intent.getFloatExtra("volume",1f).coerceIn(0f,1f)
        }
        return super.onStartCommand(intent, flags, startId)
    }
    override fun onDestroy() {
        handler.removeCallbacks(tick)
        session?.release(); player?.release()
        session = null; player = null
        super.onDestroy()
    }
    companion object {
        const val ACTION_SET_QUEUE = "jp.quill0409.mymusic.SET_QUEUE"
        const val ACTION_TOGGLE = "jp.quill0409.mymusic.TOGGLE"
        const val ACTION_SEEK = "jp.quill0409.mymusic.SEEK"
        const val ACTION_VOLUME = "jp.quill0409.mymusic.VOLUME"
        const val ACTION_PROGRESS = "jp.quill0409.mymusic.PROGRESS"
        const val EXTRA_QUEUE_JSON = "queue_json"
        const val EXTRA_QUEUE_FILE = "queue_file"
        const val EXTRA_START_INDEX = "start_index"
    }
}
