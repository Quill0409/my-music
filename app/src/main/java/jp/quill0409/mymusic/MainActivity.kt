package jp.quill0409.mymusic

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.documentfile.provider.DocumentFile

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("music_folder", MODE_PRIVATE) }
    private lateinit var status: TextView
    private lateinit var playButton: Button
    private var folderUri: Uri? = null
    private var tracks: List<DocumentFile> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = android.graphics.Color.rgb(5, 14, 35)
        window.navigationBarColor = android.graphics.Color.rgb(5, 14, 35)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
            setBackgroundColor(android.graphics.Color.rgb(5, 14, 35))
        }
        val title = TextView(this).apply {
            text = "MY MUSIC"
            textSize = 28f
            setTextColor(android.graphics.Color.WHITE)
        }
        status = TextView(this).apply {
            text = "音楽フォルダを選択してください"
            textSize = 15f
            setTextColor(android.graphics.Color.rgb(160, 205, 255))
            setPadding(0, 28, 0, 28)
        }
        val choose = Button(this).apply {
            text = "音楽フォルダを選択"
            setOnClickListener { chooseFolder() }
        }
        playButton = Button(this).apply {
            text = "全曲再生"
            isEnabled = false
            setOnClickListener { playAll() }
        }
        root.addView(title)
        root.addView(status)
        root.addView(choose)
        root.addView(playButton)
        setContentView(root)

        folderUri = prefs.getString(KEY_TREE_URI, null)?.let(Uri::parse)
        folderUri?.let { loadFolder(it) }
    }

    private fun chooseFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, REQUEST_FOLDER)
    }

    @Deprecated("Deprecated by Android, retained for broad device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_FOLDER || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        try {
            contentResolver.takePersistableUriPermission(uri, flags)
            prefs.edit().putString(KEY_TREE_URI, uri.toString()).apply()
            folderUri = uri
            loadFolder(uri)
        } catch (e: Exception) {
            status.text = "フォルダの許可を保存できませんでした: ${e.message}"
        }
    }

    private fun loadFolder(uri: Uri) {
        try {
            val root = DocumentFile.fromTreeUri(this, uri)
            if (root == null) {
                status.text = "フォルダを開けません。もう一度選択してください。"
                return
            }
            val found = mutableListOf<DocumentFile>()
            collect(root, found)
            tracks = found.sortedBy { it.uri.toString().lowercase() }
            status.text = "フォルダへの許可を保存しました\n音楽ファイル: ${tracks.size}曲"
            playButton.isEnabled = tracks.isNotEmpty()
        } catch (e: SecurityException) {
            status.text = "アクセス許可が失効しています。フォルダを再選択してください。"
        } catch (e: Exception) {
            status.text = "読み込みエラー: ${e.message}"
        }
    }

    private fun collect(dir: DocumentFile, output: MutableList<DocumentFile>) {
        dir.listFiles().forEach { file ->
            if (file.isDirectory) collect(file, output)
            else if (file.isFile && file.name.orEmpty().matches(Regex("(?i).+\\.(mp3|m4a|aac|wav|flac|ogg)$"))) output.add(file)
        }
    }

    private fun playAll() {
        val uris = ArrayList(tracks.map { it.uri.toString() })
        val titles = ArrayList(tracks.map { it.name ?: "Unknown" })
        val intent = Intent(this, PlaybackService::class.java).apply {
            action = PlaybackService.ACTION_SET_QUEUE
            putStringArrayListExtra(PlaybackService.EXTRA_URIS, uris)
            putStringArrayListExtra(PlaybackService.EXTRA_TITLES, titles)
        }
        startForegroundService(intent)
        status.text = "再生を開始しました。画面を消しても再生を続けます。"
    }

    companion object {
        private const val REQUEST_FOLDER = 41
        private const val KEY_TREE_URI = "tree_uri"
    }
}
