package org.ntust.app.tigerduck.mail

import org.ntust.app.tigerduck.mail.model.MailFlags
import org.ntust.app.tigerduck.mail.model.MailSummary
import org.ntust.app.tigerduck.shared.account.SignIn

/**
 * A flag of a mail that the phone marks at once and queues for the server (#840, #860): read or
 * unread, and flagged or not. Thunderbird for Android queues a change of any flag the same way, as
 * one pending set-flag command (`queueSetFlag` in MessagingController.kt).
 */
enum class MarkFlag {
    SEEN,
    FLAGGED;

    /** This flag of [flags]. */
    fun of(flags: MailFlags): Boolean = when (this) {
        SEEN -> flags.seen
        FLAGGED -> flags.flagged
    }

    /** [flags] with this flag [on]. */
    fun set(flags: MailFlags, on: Boolean): MailFlags = when (this) {
        SEEN -> flags.copy(seen = on)
        FLAGGED -> flags.copy(flagged = on)
    }

    /** [summary] with this flag [on]. */
    fun set(summary: MailSummary, on: Boolean): MailSummary = summary.copy(flags = set(summary.flags, on))

    /** What the lists are told of [uid] of [folder] once this flag is [on] for [signIn]'s student. */
    fun change(folder: String, uid: Long, on: Boolean, signIn: SignIn): MailChange = when (this) {
        SEEN -> MailChange.Seen(folder, uid, on, signIn)
        FLAGGED -> MailChange.Flagged(folder, uid, on, signIn)
    }
}

/**
 * What the marks made on the phone say of one mail: each flag marked, with what it was marked as;
 * a flag not marked is null, and keeps what the server says.
 */
data class FlagMarks(val seen: Boolean? = null, val flagged: Boolean? = null) {
    /** Whether [flag] is marked. */
    fun has(flag: MarkFlag): Boolean = when (flag) {
        MarkFlag.SEEN -> seen != null
        MarkFlag.FLAGGED -> flagged != null
    }

    /** These with [flag] marked [on] in place of what it was. */
    fun with(flag: MarkFlag, on: Boolean): FlagMarks = when (flag) {
        MarkFlag.SEEN -> copy(seen = on)
        MarkFlag.FLAGGED -> copy(flagged = on)
    }

    /** [flags] with every flag marked here as it was marked. */
    fun applyTo(flags: MailFlags): MailFlags = flags.copy(seen = seen ?: flags.seen, flagged = flagged ?: flags.flagged)

    /** [summary] as [applyTo] leaves its flags; the same instance where nothing changes. */
    fun applyTo(summary: MailSummary): MailSummary = applyTo(summary.flags).let { if (it == summary.flags) summary else summary.copy(flags = it) }
}
