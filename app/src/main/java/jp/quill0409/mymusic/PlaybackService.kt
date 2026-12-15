package jp.quill0409.mymusic

import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import org.json.JSONArray
import java.io.File
import java.util.concurrent.Executors

class PlaybackService : MediaSessionService() {
    private var player: ExoPlayer? = null
    private var session: MediaSession? = null
    private val handler = Handler(Looper.getMainLooper())

    // 大きなキューのファイル読み込み・JSON解析はサービスのメインスレッドで行わない。
    private val queueExecutor = Executors.newSingleThreadExecutor()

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
        // MediaSessionService の起動処理を先に通し、重い処理は即座に別スレッドへ渡す。
        val result = super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            ACTION_SET_QUEUE -> {
                val queuePath = intent.getStringExtra(EXTRA_QUEUE_FILE)
                val queueText = intent.getStringExtra(EXTRA_QUEUE_JSON).orEmpty()
                val startIndex = intent.getIntExtra(EXTRA_START_INDEX, 0)

                queueExecutor.execute {
                    try {
                        val json = if (queuePath != null) {
                            File(queuePath).readText(Charsets.UTF_8)
                        } else {
                            queueText
                        }
                        val q = JSONArray(json)
                        val items = ArrayList<MediaItem>(q.length())
                        for (n in 0 until q.length()) {
                            val row = q.getJSONObject(n)
                            items.add(
                                MediaItem.Builder()
                                    .setUri(row.getString("uri"))
                                    .setMediaMetadata(
                                        MediaMetadata.Builder()
                                            .setTitle(row.optString("name", "Unknown"))
                                            .setArtist(row.optString("artist", ""))
                                            .setAlbumTitle(row.optString("album", ""))
                                            .build()
                                    )
                                    .build()
                            )
                        }

                        handler.post {
                            val exo = player ?: return@post
                            if (items.isEmpty()) {
                                exo.clearMediaItems()
                                return@post
                            }
                            exo.setMediaItems(
                                items,
                                startIndex.coerceIn(0, items.lastIndex),
                                0L
                            )
                            exo.prepare()
                            exo.play()
                        }
                    } catch (e: Exception) {
                        Log.e("MY_MUSIC", "再生キューの読み込みに失敗", e)
                    }
                }
            }
            ACTION_TOGGLE -> player?.let { if (it.isPlaying) it.pause() else it.play() }
            ACTION_SEEK -> player?.seekTo(intent.getLongExtra("position", 0L))
            ACTION_VOLUME -> player?.volume = intent.getFloatExtra("volume", 1f).coerceIn(0f, 1f)
        }
        return result
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        queueExecutor.shutdownNow()
        session?.release()
        player?.release()
        session = null
        player = null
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
