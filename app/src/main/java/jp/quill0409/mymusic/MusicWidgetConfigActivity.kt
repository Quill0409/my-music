package jp.quill0409.mymusic

import android.app.Activity
import android.app.AlertDialog
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle

class MusicWidgetConfigActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("MY MUSIC ウィジェット")
            .setItems(arrayOf("黒ベース", "白ベース")) { _, which ->
                getSharedPreferences("music_widget_settings", MODE_PRIVATE)
                    .edit().putBoolean("light_$id", which == 1).apply()
                MusicWidgetProvider.updateOne(this, AppWidgetManager.getInstance(this), id,
                    "未再生", "", "", false, false)
                setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
                finish()
            }
            .setOnCancelListener {
                setResult(RESULT_CANCELED)
                finish()
            }
            .show()
    }
}
