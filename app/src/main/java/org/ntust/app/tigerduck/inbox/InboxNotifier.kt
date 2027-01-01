package org.ntust.app.tigerduck.inbox

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import org.ntust.app.tigerduck.MainActivityHost
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.StartRoute
import org.ntust.app.tigerduck.data.preferences.AppLanguageManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.notification.NotificationChannelRegistrar
import org.ntust.app.tigerduck.notification.NotificationChannels
import org.ntust.app.tigerduck.notification.NotificationGroup
import org.ntust.app.tigerduck.notification.brandedNotification
import javax.inject.Inject
import javax.inject.Singleton

/** Tells the student of news on the page; a test's own in [InboxStore]'s tests. */
interface InboxNotices {
    fun tell(news: List<InboxItem>)

    fun cancel()
}

/** One notification for each refresh that found something, as the iPhone's `InboxNotifier`. A grade is never named. */
@Singleton
class InboxNotifier @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val prefs: AppPreferences,
    private val switch: InboxSwitch,
    private val channels: NotificationChannelRegistrar,
) : InboxNotices {
    private val manager get() = NotificationManagerCompat.from(context)

    /** While the page is on the screen it shows its news itself. */
    @Volatile
    var isPageShown = false

    /** Whether a notification could tell anything: switched on, and allowed by the phone. */
    val canTell: Boolean
        get() = switch.isOn.value && manager.areNotificationsEnabled() &&
            (Build.VERSION.SDK_INT < 33 ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)

    @SuppressLint("MissingPermission")
    override fun tell(news: List<InboxItem>) {
        if (isPageShown || !canTell) return
        channels.ensureRegistered()
        val text = AppLanguageManager.localizedContext(context, prefs.appLanguage)
        val notice = InboxNotice.of(news, text::getString)
        val title = notice.title ?: text.getString(R.string.inbox_title)
        val builder = context.brandedNotification(NotificationChannels.COURSE_NEWS)
            .setContentTitle(title)
            .setContentText(notice.lines.joinToString(" · "))
            .setAutoCancel(true)
            .setGroup(NotificationGroup.OTHER.key)
            .setContentIntent(tap(notice.item))
        if (notice.lines.size > 1) {
            builder.setStyle(NotificationCompat.InboxStyle().also { style -> notice.lines.forEach(style::addLine) })
        }
        manager.notify(TAG, ID, builder.build())
        NotificationGroup.OTHER.postSummary(context, contentIntent = tap(null))
    }

    override fun cancel() = NotificationGroup.OTHER.cancel(context, ID, TAG)

    private fun tap(item: String?): PendingIntent = PendingIntent.getActivity(
        context,
        if (item == null) ID else ID + 1,
        Intent(context, MainActivityHost::class.java)
            .putExtra(StartRoute.EXTRA, InboxRoutes.opening(item))
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private companion object {
        const val TAG = "inbox"
        const val ID = 7001
    }
}

/** What the notification of a refresh's news says. */
internal data class InboxNotice(
    /** Null for the page's own title, over several items. */
    val title: String?,
    val lines: List<String>,
    /** The item a tap opens; null for the page alone. */
    val item: String?,
) {
    companion object {
        fun of(news: List<InboxItem>, text: (Int) -> String): InboxNotice {
            val only = news.singleOrNull()
                ?: return InboxNotice(null, news.sortedByDescending { it.atMs }.map { it.title }, item = null)
            return InboxNotice(only.title, listOf(only.subtitle(only.course?.name, text)), only.key)
        }
    }
}

/** The kind and the course, by [courseName], the name the class table shows; not the grade. */
internal fun InboxItem.subtitle(courseName: String?, text: (Int) -> String): String =
    listOfNotNull(content.nameRes?.let(text), courseName?.takeIf { it.isNotEmpty() }).joinToString(" · ")

/** What the page calls the kind; null for news of a pen pal, whose title says it. */
internal val InboxContent.nameRes: Int?
    get() = when (this) {
        is InboxContent.Announcement -> R.string.inbox_kind_announcement
        is InboxContent.NewAssignment -> R.string.inbox_kind_assignment
        is InboxContent.Graded -> R.string.inbox_kind_graded
        is InboxContent.TermGrade -> R.string.inbox_kind_term_grade
        is InboxContent.PenPalRequest, is InboxContent.PenPalPaired -> null
    }

/** The notifications page's routes. */
object InboxRoutes {
    const val ARG_ITEM = "item"
    const val PAGE = "notifications?$ARG_ITEM={$ARG_ITEM}"

    /** The page, opening [item], an item's key, over it. */
    fun opening(item: String? = null): String = if (item == null) "notifications" else "notifications?$ARG_ITEM=${java.net.URLEncoder.encode(item, "UTF-8").replace("+", "%20")}"
}
