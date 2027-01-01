package org.ntust.app.tigerduck.inbox

import android.content.Context

/** The notifications page's list over [context]'s preferences, telling nobody its news. */
internal fun quietInbox(context: Context) = InboxStore(
    context.getSharedPreferences("inbox", Context.MODE_PRIVATE),
    object : InboxNotices {
        override fun tell(news: List<InboxItem>) = Unit
        override fun cancel() = Unit
    },
)
