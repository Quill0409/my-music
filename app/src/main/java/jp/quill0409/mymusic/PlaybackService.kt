package jp.quill0409.mymusic

import android.content.Intent
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.AudioAttributes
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

    private var widgetTick = 0
    private val tick = object : Runnable {
        override fun run() {
            player?.let { p ->
                widgetTick++
                if (widgetTick % 4 == 0) {
                    val metadata = p.currentMediaItem?.mediaMetadata
                    MusicWidgetProvider.updateAll(
                        this@PlaybackService,
                        metadata?.title?.toString().orEmpty(),
                        metadata?.artist?.toString().orEmpty(),
                        metadata?.albumTitle?.toString().orEmpty(),
                        p.isPlaying,
                        p.shuffleModeEnabled
                    )
                }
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

        // startForegroundService() の呼び出し直後に、キュー解析より先に必ず foreground 化する。
        val channelId = "my_music_playback"
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(channelId, "音楽再生", NotificationManager.IMPORTANCE_LOW)
            )
        }
        val notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("MY MUSIC")
            .setContentText("再生準備中")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                42,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(42, notification)
        }

        // 他の音声アプリが音声フォーカスを取得したら、ExoPlayer側で一時停止する。
        // Bluetooth/ヘッドセットのメディアキーはMediaSessionが受け付ける。
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()
        val exo = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttributes, true)
            .build()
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
            ACTION_TOGGLE -> player?.let { exo ->
                if (exo.currentMediaItem == null) {
                    restoreSavedQueueAndPlay()
                } else if (exo.isPlaying) {
                    exo.pause()
                } else {
                    exo.play()
                }
            }
            ACTION_PREVIOUS -> player?.seekToPreviousMediaItem()
            ACTION_NEXT -> player?.seekToNextMediaItem()
            ACTION_SHUFFLE -> player?.let {
                it.shuffleModeEnabled = !it.shuffleModeEnabled
                val metadata = it.currentMediaItem?.mediaMetadata
                MusicWidgetProvider.updateAll(
                    this, metadata?.title?.toString().orEmpty(),
                    metadata?.artist?.toString().orEmpty(),
                    metadata?.albumTitle?.toString().orEmpty(),
                    it.isPlaying, it.shuffleModeEnabled
                )
            }
            ACTION_SEEK -> player?.seekTo(intent.getLongExtra("position", 0L))
            ACTION_VOLUME -> player?.volume = intent.getFloatExtra("volume", 1f).coerceIn(0f, 1f)
        }
        return result
    }

    // アプリを起動していない状態でウィジェットの再生を押した場合、
    // 最後に保存したキューを復元してその曲から再生する。
    private fun restoreSavedQueueAndPlay() {
        val queueFile = filesDir.resolve("play_queue.json")
        if (!queueFile.exists()) return
        val startIndex = getSharedPreferences("music_folder", MODE_PRIVATE)
            .getInt("widget_queue_index", 0)
        queueExecutor.execute {
            try {
                val q = JSONArray(queueFile.readText(Charsets.UTF_8))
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
                    if (items.isEmpty()) return@post
                    exo.setMediaItems(items, startIndex.coerceIn(0, items.lastIndex), 0L)
                    exo.prepare()
                    exo.play()
                }
            } catch (e: Exception) {
                Log.e("MY_MUSIC", "保存済み再生キューの復元に失敗", e)
            }
        }
    }

    // アプリ画面をスワイプで閉じても、再生サービスとMediaSessionを維持する。
    // イヤホンの再生ボタンから一時停止位置の続きを再開できるようにする。
    override fun onTaskRemoved(rootIntent: Intent?) {
        // 再生サービスはMediaSessionが不要になるまで維持する。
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
        const val ACTION_PREVIOUS = "jp.quill0409.mymusic.PREVIOUS"
        const val ACTION_NEXT = "jp.quill0409.mymusic.NEXT"
        const val ACTION_SHUFFLE = "jp.quill0409.mymusic.SHUFFLE"
        const val ACTION_SEEK = "jp.quill0409.mymusic.SEEK"
        const val ACTION_VOLUME = "jp.quill0409.mymusic.VOLUME"
        const val ACTION_PROGRESS = "jp.quill0409.mymusic.PROGRESS"
        const val EXTRA_QUEUE_JSON = "queue_json"
        const val EXTRA_QUEUE_FILE = "queue_file"
        const val EXTRA_START_INDEX = "start_index"
    }
}
