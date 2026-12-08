package app.firsthand.notify

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.firsthand.MainActivity
import app.firsthand.R
import app.firsthand.data.Author
import app.firsthand.data.Blocking
import app.firsthand.data.BlockedPublishers
import app.firsthand.data.Categories
import app.firsthand.data.EverywhereHome
import app.firsthand.data.ForYouMix
import app.firsthand.data.Prefs
import app.firsthand.data.Repository
import app.firsthand.data.Story
import app.firsthand.data.StoryClusters
import kotlinx.coroutines.flow.first

/**
 * The daily digest: one quiet notification a day, at the hour you pick, listing the top stories from your follows (the same mix
 * as For you). Armed as an alarm that may fire while the phone is idle, like the alerts; each one arms the next day's.
 */
object Digest {
    private const val CHANNEL = "digest"
    private const val NOTIFICATION_ID = 7_001
    const val ACTION = "app.firsthand.DIGEST"
    const val COUNT = 5
    private const val WORK = "daily-digest"

    private fun alarmIntent(ctx: Context) = PendingIntent.getBroadcast(
        ctx, 2, Intent(ctx, AlertReceiver::class.java).setAction(ACTION), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Milliseconds until the next [hour]:00 (tomorrow's if it has passed today). */
    fun nextAt(hour: Int, now: java.util.Calendar = java.util.Calendar.getInstance()): Long {
        val at = (now.clone() as java.util.Calendar).apply {
            set(java.util.Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23)); set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
        }
        if (!at.after(now)) at.add(java.util.Calendar.DAY_OF_YEAR, 1)
        return at.timeInMillis
    }

    /** Arms (or cancels) the next digest. */
    fun schedule(ctx: Context, enabled: Boolean, hour: Int) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        if (!enabled) { am.cancel(alarmIntent(ctx)); return }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, nextAt(hour), alarmIntent(ctx))
    }

    /** Builds and posts the digest now, as expedited work (it needs the network). */
    fun runNow(ctx: Context) {
        val req = OneTimeWorkRequestBuilder<DigestWorker>()
            .setExpedited(androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(ctx).enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, req)
    }

    private fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Daily digest", NotificationManager.IMPORTANCE_DEFAULT))
    }

    /** One notification listing the stories; tapping it opens the app (on the first story when there is one). */
    fun post(ctx: Context, stories: List<Story>, test: Boolean = false) {
        if (!Alerts.canNotify(ctx)) return
        ensureChannel(ctx)
        val list = stories.take(COUNT)
        // As a link (ACTION_VIEW), so a story from any source opens: in the reader when the app can read it, else the browser.
        val intent = list.firstOrNull()?.let { Alerts.intentFor(ctx, it).setAction(Intent.ACTION_VIEW) }
            ?: Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val open = PendingIntent.getActivity(ctx, NOTIFICATION_ID, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val title = if (test) "Your daily digest (test)" else "Your daily digest"
        val text = if (list.isEmpty()) "Nothing new from your follows right now." else list.first().title
        val inbox = NotificationCompat.InboxStyle().setBigContentTitle(title)
        list.forEach { inbox.addLine("${it.sourceName} · ${it.title}") }
        val b = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title).setContentText(text)
            .setStyle(inbox).setNumber(list.size)
            .setContentIntent(open).setAutoCancel(true)
        runCatching { NotificationManagerCompat.from(ctx).notify(NOTIFICATION_ID, b.build()) }
    }
}

class DigestWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val ctx = applicationContext
        if (!Prefs(ctx).digestEnabled.first()) return Result.success()
        Digest.post(ctx, HeadlessForYou.stories(ctx, Digest.COUNT))
        return Result.success()
    }
}

/**
 * For you without the app open (digest and widget): the same round-robin across your follows, or across the Everywhere rows when
 * Everywhere is your home page, with blocked writers, publishers and keywords and swiped-away stories left out.
 */
object HeadlessForYou {
    suspend fun stories(ctx: Context, count: Int): List<Story> {
        val prefs = Prefs(ctx)
        val repo = Repository(ctx)
        val bbcOn = prefs.bbcEnabled.first()
        val ewOn = prefs.everywhereEnabled.first()
        val follows = prefs.categories.first().filter { (bbcOn || !Categories.isBbc(it)) && (ewOn || !Categories.isEverywhere(it)) }
        val lists: List<List<Story>> = if (ewOn && prefs.homeMode.first() == Prefs.HOME_EVERYWHERE) {
            EverywhereHome.queries(follows).take(5).map { repo.everywhereRow(it) }
        } else {
            follows.filterNot(Categories::isAnyAuthor).take(12).let { f -> repo.allCategories(f).let { m -> f.map { m[it].orEmpty() } } }
        }
        val rules = Blocking.parseAll(prefs.blockedTerms.first())
        val pubs = prefs.blockedPublishers.first().map(BlockedPublishers::key).toSet()
        val writers = prefs.blockedAuthors.first().map { Author.key(it) }.toSet()
        val gone = prefs.dismissedUrls.first().toSet()
        val mix = ForYouMix.mix(lists).filter { s ->
            s.url !in gone && rules.none { it.matches(s) } && !BlockedPublishers.hides(s, pubs) && s.authors.none { Author.key(it.name) in writers }
        }
        return StoryClusters.dedupe(mix, StoryClusters.alsoCovered(mix)).take(count)
    }
}
