package jp.quill0409.mymusic
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.ScrollView
import android.widget.TextView
import android.content.*
import android.net.Uri
import android.os.Bundle
import android.webkit.*
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var web: WebView
    private val scanExecutor = Executors.newSingleThreadExecutor()
    private val prefs by lazy { getSharedPreferences("music_folder", MODE_PRIVATE) }
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (i?.action != PlaybackService.ACTION_PROGRESS) return
            val p = i.getLongExtra("position", 0L) / 1000.0
            val d = i.getLongExtra("duration", 0L) / 1000.0
            val playing = i.getBooleanExtra("playing", false)
            val index = i.getIntExtra("index", -1)
            web.evaluateJavascript("window.onNativePlaybackUpdate && window.onNativePlaybackUpdate($p,$d,$playing,$index)", null)
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        installCrashRecorder()
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(3,9,22)
        window.navigationBarColor = android.graphics.Color.rgb(3,9,22)
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            settings.allowContentAccess = true
            webViewClient = WebViewClient()
            webChromeClient = WebChromeClient()
            addJavascriptInterface(Bridge(), "AndroidMusic")
        }
        setContentView(web)
        web.loadUrl("file:///android_asset/index.html")
        showPreviousCrash()
    }

    // 予期しないアプリ例外を端末内に記録。音楽ライブラリ等の保存データには触れない。
    private fun installCrashRecorder() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                val log = buildString {
                    append("MY MUSIC crash report\\n")
                    append("Thread: ").append(thread.name).append("\\n")
                    append("Time: ").append(java.util.Date()).append("\\n\\n")
                    append(android.util.Log.getStackTraceString(error))
                }
                filesDir.resolve("my_music_crash.txt").writeText(log, Charsets.UTF_8)
            } catch (_: Exception) {}
            if (previous != null) previous.uncaughtException(thread, error)
            else {
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlin.system.exitProcess(10)
            }
        }
    }

    private fun showPreviousCrash() {
        val file = filesDir.resolve("my_music_crash.txt")
        if (!file.exists()) return
        val report = try { file.readText(Charsets.UTF_8) } catch (_: Exception) { return }
        if (report.isBlank()) return
        val view = TextView(this).apply {
            text = report.take(6000)
            textSize = 12f
            setTextIsSelectable(true)
            setPadding(32, 24, 32, 24)
        }
        val scroll = ScrollView(this).apply { addView(view) }
        AlertDialog.Builder(this)
            .setTitle("前回の強制終了エラー")
            .setMessage("原因を調べるため、この内容をコピーして送ってください。")
            .setView(scroll)
            .setPositiveButton("エラーをコピー") { _, _ ->
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("MY MUSIC crash report", report))
                file.delete()
            }
            .setNegativeButton("あとで", null)
            .show()
    }
    override fun onDestroy() {
        scanExecutor.shutdownNow()
        super.onDestroy()
    }
    override fun onStart() {
        super.onStart()
        registerReceiver(receiver, IntentFilter(PlaybackService.ACTION_PROGRESS), RECEIVER_NOT_EXPORTED)
    }
    override fun onStop() {
        try { unregisterReceiver(receiver) } catch (_: Exception) {}
        super.onStop()
    }
    private fun chooseFolder() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(i, 41)
    }
    @Deprecated("Legacy result API for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 42 && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            try {
                val json = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                    ?: throw IllegalStateException("ファイルを読み込めません")
                web.evaluateJavascript(
                    "window.importMyMusicBackup && window.importMyMusicBackup(JSON.parse(" + JSONObject.quote(json) + "))", null
                )
            } catch (e: Exception) {
                web.evaluateJavascript("window.onNativeFolderError && window.onNativeFolderError(" + JSONObject.quote("移行データを読み込めません: " + (e.message ?: "不明なエラー")) + ")", null)
            }
            return
        }
        if (requestCode != 41 || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        try {
            contentResolver.takePersistableUriPermission(uri, flags)
            prefs.edit().putString("tree_uri", uri.toString()).apply()
            sendTracks(uri)
        } catch (e: Exception) {
            web.evaluateJavascript("window.onNativeFolderError && window.onNativeFolderError("+JSONObject.quote("許可保存エラー: "+e.message)+")", null)
        }
    }
    private fun scan(uri: Uri, progress: (String) -> Unit): JSONArray {
        val out = JSONArray()
        val root = DocumentFile.fromTreeUri(this, uri) ?: return out
        val files = mutableListOf<Pair<DocumentFile,String>>()
        val rootItems = try { root.listFiles().toList() } catch (e: Exception) {
            throw IllegalStateException("フォルダ一覧を取得できません: ${e.message}")
        }
        var directoryCount = 0
        var visitedCount = 0
        fun walk(dir: DocumentFile, prefix: String) {
            val children = try { dir.listFiles().toList() } catch (e: Exception) {
                throw IllegalStateException("「${prefix.ifBlank { "Music" }}」を開けません: ${e.message}")
            }
            children.forEach { f ->
                visitedCount++
                if (visitedCount % 50 == 0) progress("フォルダ内を確認中… ${visitedCount}項目")
                val name = f.name ?: "(名前なし)"
                if (f.isDirectory) {
                    directoryCount++
                    walk(f, "$prefix$name/")
                } else if (name.matches(Regex("(?i).+\\.(mp3|m4a|aac|wav|flac|ogg)$"))) {
                    files.add(f to "$prefix$name")
                }
            }
        }
        rootItems.forEach { f ->
            val name = f.name ?: "(名前なし)"
            visitedCount++
            if (f.isDirectory) {
                directoryCount++
                walk(f, "$name/")
            } else if (name.matches(Regex("(?i).+\\.(mp3|m4a|aac|wav|flac|ogg)$"))) {
                files.add(f to name)
            }
        }
        progress("${files.size}曲を検出。曲情報を読み込み中…")
        if (files.isEmpty()) {
            val sample = rootItems.take(8).joinToString(" / ") { "${it.name ?: "?"} [dir=${it.isDirectory}, mime=${it.type ?: "?"}]" }
            throw IllegalStateException("音楽ファイル0曲。選択フォルダ直下=${rootItems.size}件、確認項目=${visitedCount}件、フォルダ=${directoryCount}件。中身: ${sample.ifBlank { "一覧が空です" }}")
        }
        files.sortedBy { it.second.lowercase() }.forEachIndexed { n, pair ->
            if (n % 10 == 0) progress("曲情報を確認中… ${n + 1}/${files.size}曲")
            val f = pair.first
            val path = pair.second
            val dirs = path.split("/").dropLast(1).filter { it.isNotBlank() }
            val fileName = f.name ?: "Unknown.mp3"
            val title = fileName.substringBeforeLast('.', fileName)
            var taggedTitle = title
            // アーティスト／アルバムはMP3タグではなく、保存フォルダ名を使う。
            // 例: アーティスト/アルバム/曲.mp3
            val taggedArtist = dirs.firstOrNull() ?: "アーティスト不明"
            val taggedAlbum = if (dirs.size >= 2) dirs.last() else "アルバム不明"
            val retriever = android.media.MediaMetadataRetriever()
            try {
                retriever.setDataSource(this, f.uri)
                taggedTitle = retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_TITLE) ?: taggedTitle
            } catch (_: Exception) {
            } finally {
                try { retriever.release() } catch (_: Exception) {}
            }
            out.put(org.json.JSONObject().apply {
                put("id", "$path#$n"); put("path", path); put("name", taggedTitle); put("fileName", title)
                put("artist", taggedArtist); put("album", taggedAlbum)
                put("size", f.length()); put("lastModified", f.lastModified()); put("uri", f.uri.toString())
            })
        }
        return out
    }
    private fun collect(dir: DocumentFile, prefix: String, out: MutableList<Pair<DocumentFile,String>>) {
        dir.listFiles().forEach { f ->
            val name = f.name ?: return@forEach
            if (f.isDirectory) collect(f, "$prefix$name/", out)
            else if (name.matches(Regex("(?i).+\\.(mp3|m4a|aac|wav|flac|ogg)$"))) out.add(f to "$prefix$name")
        }
    }
    private fun deliverTracks(rows: JSONArray) {
        if (isFinishing) return
        web.evaluateJavascript("window.onNativeTracksStart && window.onNativeTracksStart(${rows.length()})", null)
        val chunkSize = 80
        var start = 0
        while (start < rows.length()) {
            val chunk = JSONArray()
            for (i in start until minOf(start + chunkSize, rows.length())) chunk.put(rows.getJSONObject(i))
            val json = chunk.toString()
            web.evaluateJavascript(
                "window.onNativeTracksChunk && window.onNativeTracksChunk(JSON.parse(" + JSONObject.quote(json) + "))", null
            )
            start += chunkSize
        }
        web.evaluateJavascript("window.onNativeTracksComplete && window.onNativeTracksComplete()", null)
    }
    private fun sendTracks(uri: Uri) {
        web.evaluateJavascript("window.onNativeScanStarted && window.onNativeScanStarted()", null)
        scanExecutor.execute {
            try {
                val rows = scan(uri) { message ->
                    runOnUiThread {
                        if (!isFinishing) web.evaluateJavascript(
                            "document.getElementById('folderStatus').textContent=" + JSONObject.quote(message), null
                        )
                    }
                }
                // 最後に正常取得した一覧を端末内へ保存。次回起動時は再スキャンしない。
                filesDir.resolve("native_tracks.json").writeText(rows.toString(), Charsets.UTF_8)
                runOnUiThread { deliverTracks(rows) }
            } catch (e: Exception) {
                runOnUiThread {
                    if (!isFinishing) web.evaluateJavascript(
                        "window.onNativeFolderError && window.onNativeFolderError(" + JSONObject.quote("読み込みエラー: " + (e.message ?: "不明なエラー")) + ")", null
                    )
                }
            }
        }
    }
    private fun restoreFolder() {
        val cached = filesDir.resolve("native_tracks.json")
        if (cached.exists()) {
            try {
                web.evaluateJavascript("window.onNativeScanStarted && window.onNativeScanStarted()", null)
                deliverTracks(JSONArray(cached.readText(Charsets.UTF_8)))
                return
            } catch (_: Exception) { /* 壊れたキャッシュならフォルダを再走査 */ }
        }
        val value = prefs.getString("tree_uri", null)
        if (value == null) web.evaluateJavascript("document.getElementById('folderStatus').textContent='最初に音楽フォルダを選択してください。'", null)
        else sendTracks(Uri.parse(value))
    }
    inner class Bridge {
        @JavascriptInterface fun chooseFolder() { runOnUiThread { this@MainActivity.chooseFolder() } }
        @JavascriptInterface fun requestTracks() { runOnUiThread { restoreFolder() } }
        @JavascriptInterface fun importBackup() {
            runOnUiThread {
                val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/json"
                }
                startActivityForResult(i, 42)
            }
        }
        @JavascriptInterface fun playQueue(json: String, index: Int) {
            // 大きな再生キューをIntent(Binder)へ載せず、アプリ内部ファイル経由で渡す。
            val queueFile = filesDir.resolve("play_queue.json")
            queueFile.writeText(json, Charsets.UTF_8)
            getSharedPreferences("music_folder", MODE_PRIVATE)
                .edit().putInt("widget_queue_index", index).apply()
            startForegroundService(Intent(this@MainActivity, PlaybackService::class.java).apply {
                action = PlaybackService.ACTION_SET_QUEUE
                putExtra(PlaybackService.EXTRA_QUEUE_FILE, queueFile.absolutePath)
                putExtra(PlaybackService.EXTRA_START_INDEX, index)
            })
        }
        @JavascriptInterface fun togglePlayback() {
            startService(Intent(this@MainActivity, PlaybackService::class.java).apply { action = PlaybackService.ACTION_TOGGLE })
        }
        @JavascriptInterface fun seekTo(seconds: Double) {
            startService(Intent(this@MainActivity, PlaybackService::class.java).apply {
                action = PlaybackService.ACTION_SEEK; putExtra("position", (seconds*1000).toLong())
            })
        }
        @JavascriptInterface fun setVolume(v: Float) {
            startService(Intent(this@MainActivity, PlaybackService::class.java).apply {
                action = PlaybackService.ACTION_VOLUME; putExtra("volume", v.coerceIn(0f,1f))
            })
        }
    }
}
