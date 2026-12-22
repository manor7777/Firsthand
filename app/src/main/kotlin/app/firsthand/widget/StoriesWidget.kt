package app.firsthand.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.View
import android.widget.RemoteViews
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.firsthand.MainActivity
import app.firsthand.R
import app.firsthand.data.Favorites
import app.firsthand.data.Prefs
import app.firsthand.ui.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import app.firsthand.data.Story
import app.firsthand.notify.Alerts
import app.firsthand.notify.HeadlessForYou
import java.io.File

/**
 * Home screen widget: the top stories of For you. The app updates it whenever For you changes; when the app isn't running,
 * Android's hourly widget update fetches them in the background. Tapping a story opens it in the reader.
 */
class StoriesWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try { render(context, manager, ids, load(context), Prefs(context).accent.first()) } catch (_: Exception) {} finally { pending.finish() }
        }
        // Fetch fresh stories in the background (the app may not have run for a while). Only when what is shown is over half an
        // hour old: WorkManager finishing a job can itself prompt another widget update, which would otherwise loop.
        val f = file(context)
        if (System.currentTimeMillis() - f.lastModified() < 30 * 60_000L) return
        // Stamp it now, so a fetch that fails doesn't get retried on every update either.
        runCatching { if (!f.exists()) f.writeText(Favorites.encode(emptyList())); f.setLastModified(System.currentTimeMillis()) }
        val req = OneTimeWorkRequestBuilder<WidgetWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, req)
    }

    companion object {
        const val COUNT = 5
        private const val WORK = "widget-refresh"
        private val rows = intArrayOf(R.id.widget_story_1, R.id.widget_story_2, R.id.widget_story_3, R.id.widget_story_4, R.id.widget_story_5)

        private fun file(ctx: Context) = File(ctx.filesDir, "widget.json")

        /** The stories last shown (stored with the favourites' format, which keeps whole stories). */
        fun load(ctx: Context): List<Story> = runCatching { Favorites.decode(file(ctx).readText()) }.getOrDefault(emptyList())

        /** Stores [stories] and redraws every placed widget. Cheap when no widget is placed. */
        suspend fun publish(ctx: Context, stories: List<Story>) {
            val manager = AppWidgetManager.getInstance(ctx) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(ctx, StoriesWidget::class.java))
            if (ids.isEmpty()) return
            val list = stories.take(COUNT)
            runCatching { file(ctx).writeText(Favorites.encode(list)) }
            render(ctx, manager, ids, list, Prefs(ctx).accent.first())
        }

        /** Redraws every placed widget in a newly chosen accent. */
        fun restyle(ctx: Context, accent: String) {
            val manager = AppWidgetManager.getInstance(ctx) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(ctx, StoriesWidget::class.java))
            if (ids.isNotEmpty()) render(ctx, manager, ids, load(ctx), accent)
        }

        /** The app's colours for the phone's light and dark modes (the widget follows the phone, not the app's own theme setting). */
        private fun colour(ctx: Context, views: RemoteViews, accent: String) {
            fun seed(dark: Boolean) = (if (accent == "dynamic") null else runCatching { Color.parseColor(accent) }.getOrNull())
                ?: ctx.getColor(if (dark) android.R.color.system_accent1_200 else android.R.color.system_accent1_600)
            val day = Palette(seed(false), dark = false)
            val night = Palette(seed(true), dark = true)
            views.setColorStateList(R.id.widget_root, "setBackgroundTintList", ColorStateList.valueOf(day.panel), ColorStateList.valueOf(night.panel))
            views.setColorInt(R.id.widget_header, "setTextColor", day.accent, night.accent)
            (rows + R.id.widget_empty).forEach { views.setColorInt(it, "setTextColor", day.text, night.text) }
        }

        private fun render(ctx: Context, manager: AppWidgetManager, ids: IntArray, stories: List<Story>, accent: String) {
            val views = RemoteViews(ctx.packageName, R.layout.widget_stories)
            colour(ctx, views, accent)
            val openApp = PendingIntent.getActivity(
                ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            views.setOnClickPendingIntent(R.id.widget_header, openApp)
            views.setViewVisibility(R.id.widget_empty, if (stories.isEmpty()) View.VISIBLE else View.GONE)
            views.setOnClickPendingIntent(R.id.widget_empty, openApp)
            rows.forEachIndexed { i, id ->
                val s = stories.getOrNull(i)
                if (s == null) { views.setViewVisibility(id, View.GONE); return@forEachIndexed }
                views.setViewVisibility(id, View.VISIBLE)
                views.setTextViewText(id, "${s.title}\n${s.sourceName}")
                // As a link, so a story from any source opens (the reader when it can, else the browser).
                val open = Alerts.intentFor(ctx, s).setAction(Intent.ACTION_VIEW)
                views.setOnClickPendingIntent(id, PendingIntent.getActivity(ctx, 100 + i, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }
            manager.updateAppWidget(ids, views)
        }
    }
}

class WidgetWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val stories = runCatching { HeadlessForYou.stories(applicationContext, StoriesWidget.COUNT) }.getOrDefault(emptyList())
        if (stories.isNotEmpty()) StoriesWidget.publish(applicationContext, stories)
        return Result.success()
    }
}
