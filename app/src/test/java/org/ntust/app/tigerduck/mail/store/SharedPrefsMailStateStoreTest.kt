package org.ntust.app.tigerduck.mail.store

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.mail.notify.MailMutePreset
import org.ntust.app.tigerduck.mail.notify.MailMuteRule
import org.ntust.app.tigerduck.mail.notify.MailMuteSettings
import org.ntust.app.tigerduck.mail.notify.MailQuietHours
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.ntust.app.tigerduck.util.JvmContext

class SharedPrefsMailStateStoreTest {

    private val context = JvmContext()

    /** Mute settings are the student's: a sign-in again keeps them, a sign-out takes them. */
    @Test
    fun `the mute settings outlive the process, stay for the same student and go at sign-out`() {
        val settings = MailMuteSettings(
            quietHours = MailQuietHours(enabled = true),
            presets = setOf(MailMutePreset.BULLETIN),
            rules = listOf(MailMuteRule("a", MailMuteRule.Field.SUBJECT, MailMuteRule.Operator.CONTAINS, "digest")),
        )
        SharedPrefsMailStateStore(context).muteSettings = settings
        assertEquals(settings, SharedPrefsMailStateStore(context).muteSettings)

        SharedPrefsMailStateStore(context).clearSignIn()
        assertEquals(settings, SharedPrefsMailStateStore(context).muteSettings)

        SharedPrefsMailStateStore(context).clear()
        assertEquals(MailMuteSettings(), SharedPrefsMailStateStore(context).muteSettings)
    }

    /** The read changes the server has yet to take are the student's, as the owned set is (#840). */
    @Test
    fun `the queued read changes outlive the process, stay for the same student and go at sign-out`() {
        val store = SharedPrefsMailStateStore(context)
        assertEquals(PendingSeenWrite.WRITTEN, store.updatePendingSeenIf(store.clears) { it + "a" + "b" })
        assertEquals(PendingSeenWrite.WRITTEN, store.updatePendingSeenIf(store.clears) { it - "a" })
        assertEquals(setOf("b"), SharedPrefsMailStateStore(context).pendingSeen())

        SharedPrefsMailStateStore(context).clearSignIn()
        assertEquals(setOf("b"), SharedPrefsMailStateStore(context).pendingSeen())

        val clears = store.clears
        store.clear()
        assertEquals(emptySet<String>(), SharedPrefsMailStateStore(context).pendingSeen())
        // A change read for the student before the clear lands in nobody's queue.
        assertEquals(PendingSeenWrite.CLEARED, store.updatePendingSeenIf(clears) { it + "c" })
        assertEquals(emptySet<String>(), store.pendingSeen())
    }

    /**
     * A commit that fails to reach the disk has changed the preferences in memory already, as
     * Android's do: the queue is put back as it was, and the write says it was not stored, so the
     * change is sent at once instead and nothing is kept that would go out later unasked.
     */
    @Test
    fun `a queue whose commit fails is put back as it was and says it was not stored`() {
        val failing = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                CommitFails(context.getSharedPreferences(name, mode))
        }
        val store = SharedPrefsMailStateStore(failing)

        assertEquals(PendingSeenWrite.NOT_STORED, store.updatePendingSeenIf(store.clears) { it + "a" })
        assertEquals(emptySet<String>(), store.pendingSeen())
    }

    /** A removal of what went out stays for the process, which the next write of the file stores. */
    @Test
    fun `a removal whose commit fails stays in memory`() {
        SharedPrefsMailStateStore(context).apply { updatePendingSeenIf(clears) { it + "a" + "b" } }
        val failing = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                CommitFails(context.getSharedPreferences(name, mode))
        }
        val store = SharedPrefsMailStateStore(failing)

        assertEquals(PendingSeenWrite.NOT_STORED, store.updatePendingSeenIf(store.clears, keepIfNotStored = true) { it - "a" })
        assertEquals(setOf("b"), store.pendingSeen())
    }

    /** Preferences whose every commit changes the memory, as Android's do first, and then fails. */
    private class CommitFails(private val prefs: SharedPreferences) : SharedPreferences by prefs {
        override fun edit(): SharedPreferences.Editor {
            val editor = prefs.edit()
            return object : SharedPreferences.Editor by editor {
                override fun commit(): Boolean {
                    editor.apply()
                    return false
                }
            }
        }
    }

    @Test
    fun `each folder's date outlives the process and goes with the rest at sign-out`() {
        SharedPrefsMailStateStore(context).apply {
            assertTrue(setFetchedAtIf("INBOX", 5_000L) { true })
            assertTrue(setFetchedAtIf("寄件備份匣", 7_000L) { true })
        }

        val reopened = SharedPrefsMailStateStore(context)
        assertEquals(5_000L, reopened.fetchedAt("INBOX"))
        assertEquals(7_000L, reopened.fetchedAt("寄件備份匣"))
        assertEquals(0L, reopened.fetchedAt("草稿匣"))

        reopened.clear()
        val cleared = SharedPrefsMailStateStore(context)
        assertEquals(0L, cleared.fetchedAt("INBOX"))
        assertEquals(0L, cleared.fetchedAt("寄件備份匣"))
    }

    /**
     * The builds before this one dated the inbox alone, under one key. An install upgraded from
     * one of them opens on the inbox's date rather than on "never synced".
     */
    @Test
    fun `the inbox's date is read from the key the one-folder builds wrote`() {
        context.getSharedPreferences("school_mail_state", Context.MODE_PRIVATE)
            .edit().putLong("inbox_fetched_at", 5_000L).commit()

        val store = SharedPrefsMailStateStore(context)
        assertEquals(5_000L, store.fetchedAt("INBOX"))
        // IMAP names the inbox INBOX in any case.
        assertEquals(5_000L, store.fetchedAt("Inbox"))
        assertEquals(0L, store.fetchedAt("寄件備份匣"))
    }

    @Test
    fun `a date refused by its check is not written`() {
        val store = SharedPrefsMailStateStore(context)
        assertFalse(store.setFetchedAtIf("INBOX", 5_000L) { false })
        assertEquals(0L, store.fetchedAt("INBOX"))
    }

    /**
     * The date's check and write share the store's lock, which the sign-out's clear takes too: a
     * clear that comes while a write is asking whether it may waits, then removes what it let
     * through. Without that, a date allowed just before the sign-out could land after the clear.
     */
    @Test
    fun `the sign-out's clear waits for a date that is asking whether to write`() {
        val store = SharedPrefsMailStateStore(context)
        val asking = CountDownLatch(1)
        val answer = CountDownLatch(1)
        val writing = thread {
            store.setFetchedAtIf("INBOX", 5_000L) {
                asking.countDown()
                answer.await(5, TimeUnit.SECONDS)
                true
            }
        }
        assertTrue(asking.await(5, TimeUnit.SECONDS))
        val clearing = thread { store.clear() }
        // Time for a clear that does not wait to run; one that waits for the lock cannot.
        Thread.sleep(200)
        answer.countDown()
        writing.join()
        clearing.join()

        assertEquals(0L, store.fetchedAt("INBOX"))
    }
}
