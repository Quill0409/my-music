package jp.quill0409.mymusic

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

class MusicWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { updateOne(context, manager, it, "未再生", "", "", false, false) }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = intent.action ?: return
        if (action !in ACTIONS) return
        val serviceAction = when (action) {
            ACTION_TOGGLE -> PlaybackService.ACTION_TOGGLE
            ACTION_PREVIOUS -> PlaybackService.ACTION_PREVIOUS
            ACTION_NEXT -> PlaybackService.ACTION_NEXT
            ACTION_SHUFFLE -> PlaybackService.ACTION_SHUFFLE
            else -> return
        }
        val serviceIntent = Intent(context, PlaybackService::class.java).setAction(serviceAction)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            context.startForegroundService(serviceIntent)
        } else {
            context.startService(serviceIntent)
        }
    }

    companion object {
        const val ACTION_TOGGLE = "jp.quill0409.mymusic.widget.TOGGLE"
        const val ACTION_PREVIOUS = "jp.quill0409.mymusic.widget.PREVIOUS"
        const val ACTION_NEXT = "jp.quill0409.mymusic.widget.NEXT"
        const val ACTION_SHUFFLE = "jp.quill0409.mymusic.widget.SHUFFLE"
        private val ACTIONS = setOf(ACTION_TOGGLE, ACTION_PREVIOUS, ACTION_NEXT, ACTION_SHUFFLE)
        private const val PREFS = "music_widget_settings"

        fun updateAll(context: Context, title: String, artist: String, album: String, playing: Boolean, shuffle: Boolean) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, MusicWidgetProvider::class.java))
            ids.forEach { updateOne(context, manager, it, title, artist, album, playing, shuffle) }
        }

        fun updateOne(context: Context, manager: AppWidgetManager, id: Int,
                      title: String, artist: String, album: String, playing: Boolean, shuffle: Boolean) {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val light = prefs.getBoolean("light_$id", false)
            val views = RemoteViews(context.packageName, R.layout.music_widget)
            views.setInt(R.id.widgetRoot, "setBackgroundResource",
                if (light) R.drawable.widget_background_light else R.drawable.widget_background_dark)
            val fg = if (light) android.graphics.Color.rgb(20, 23, 30) else android.graphics.Color.WHITE
            val secondary = if (light) android.graphics.Color.rgb(90, 96, 106) else android.graphics.Color.rgb(185, 195, 210)
            views.setTextColor(R.id.widgetArtist, secondary)
            views.setTextColor(R.id.widgetAlbum, secondary)
            views.setTextColor(R.id.widgetTitle, fg)
            views.setTextColor(R.id.widgetPrevious, fg)
            views.setTextColor(R.id.widgetPlay, fg)
            views.setTextColor(R.id.widgetNext, fg)
            views.setTextColor(R.id.widgetShuffle, if (shuffle) android.graphics.Color.rgb(55, 135, 245) else fg)
            val buttonRipple = if (light) R.drawable.widget_button_ripple_light else R.drawable.widget_button_ripple_dark
            listOf(R.id.widgetPrevious, R.id.widgetPlay, R.id.widgetNext, R.id.widgetShuffle).forEach { viewId ->
                views.setInt(viewId, "setBackgroundResource", buttonRipple)
            }
            views.setTextViewText(R.id.widgetArtist, artist.ifBlank { "MY MUSIC" })
            views.setTextViewText(R.id.widgetAlbum, album)
            views.setTextViewText(R.id.widgetTitle, title.ifBlank { "曲を選択してください" })
            views.setTextViewText(R.id.widgetPlay, if (playing) "Ⅱ" else "▶")
            views.setTextViewText(R.id.widgetShuffle, "⤨")
            bind(context, views, id, R.id.widgetPrevious, ACTION_PREVIOUS, 1)
            bind(context, views, id, R.id.widgetPlay, ACTION_TOGGLE, 2)
            bind(context, views, id, R.id.widgetNext, ACTION_NEXT, 3)
            bind(context, views, id, R.id.widgetShuffle, ACTION_SHUFFLE, 4)
            // 曲情報・余白部分のタップでアプリを開く。
            val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (launch != null) {
                val openApp = PendingIntent.getActivity(
                    context, id * 10 + 9, launch,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                views.setOnClickPendingIntent(R.id.widgetRoot, openApp)
            }
            manager.updateAppWidget(id, views)
        }

        private fun bind(context: Context, views: RemoteViews, id: Int, viewId: Int, action: String, slot: Int) {
            val intent = Intent(context, MusicWidgetProvider::class.java).setAction(action)
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            val pending = PendingIntent.getBroadcast(
                context, id * 10 + slot, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(viewId, pending)
        }
    }
}
