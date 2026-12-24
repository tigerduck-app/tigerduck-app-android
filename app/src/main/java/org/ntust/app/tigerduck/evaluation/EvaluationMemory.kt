package org.ntust.app.tigerduck.evaluation

import android.content.Context
import android.content.SharedPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.ntust.app.tigerduck.auth.session.AccountScoped
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What the school's course evaluation list last showed, for the red dot on its card and tab. As
 * the iPhone's `CourseEvaluationCheck`.
 */
data class EvaluationCheck(val outcome: Outcome, val readStartedAtMs: Long) {
    sealed interface Outcome {
        data class Pending(val count: Int) : Outcome
        data object AllDone : Outcome
        data object NoList : Outcome
    }

    /** Whether courses are left on a list read lately: a dot no check renews goes out after three days. */
    fun showsDot(nowMs: Long): Boolean = dotTimeLeftMs(nowMs) != null

    /** How much longer [showsDot] holds, or null when it does not, as under a clock set back past the read. */
    internal fun dotTimeLeftMs(nowMs: Long): Long? {
        val age = nowMs - readStartedAtMs
        return (PENDING_DOT_LIFETIME_MS - age).takeIf { outcome is Outcome.Pending && age in 0 until PENDING_DOT_LIFETIME_MS }
    }

    /**
     * Whether the result still stands at [nowMs], so an automatic check waits: every course done
     * for three days, no list for one. Courses left are read again each time, and so is a result
     * the clock was set back past.
     */
    fun isFresh(nowMs: Long): Boolean {
        val lifetime = when (outcome) {
            is Outcome.AllDone -> ALL_DONE_LIFETIME_MS
            is Outcome.NoList -> NO_LIST_LIFETIME_MS
            is Outcome.Pending -> return false
        }
        return nowMs - readStartedAtMs in 0 until lifetime
    }

    companion object {
        const val PENDING_DOT_LIFETIME_MS = 3 * 24 * 60 * 60 * 1000L
        const val ALL_DONE_LIFETIME_MS = 3 * 24 * 60 * 60 * 1000L
        const val NO_LIST_LIFETIME_MS = 24 * 60 * 60 * 1000L

        /**
         * Every course done counts only on a list that has courses; an empty one, as between terms,
         * says nothing about the next. A withdrawn course is no course left.
         */
        fun of(list: EvaluationList?, readStartedAtMs: Long): EvaluationCheck {
            val left = list?.courses?.count { it.isPending } ?: 0
            val outcome = when {
                list == null || list.courses.isEmpty() -> Outcome.NoList
                left > 0 -> Outcome.Pending(left)
                else -> Outcome.AllDone
            }
            return EvaluationCheck(outcome, readStartedAtMs)
        }
    }
}

/**
 * The school account's course evaluation state on this phone (`course_evaluations`): the last
 * check of the list ([check]), when one was last attempted, and the courses whose post has no known
 * outcome ([unsure]), each held from one tap until the list shows it done. Every write takes the
 * sign-in it was read for, and is dropped once that has ended; the school's sign-out clears it all
 * ([forgetAccount], one of `SchoolStores.atOnce`).
 */
@Singleton
class EvaluationMemory internal constructor(private val prefs: SharedPreferences) : AccountScoped {
    @Inject constructor(@ApplicationContext context: Context) :
        this(context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE))

    private val lock = Any()
    /** When the school called the stored password wrong, while it still does ([forgetPending]). */
    private var passwordRefusedAtMs: Long? = null

    private val _check = MutableStateFlow(readCheck())
    private val _unsure = MutableStateFlow(readUnsure())

    val check: StateFlow<EvaluationCheck?> = _check.asStateFlow()

    /** Courses posted with no known outcome. */
    val unsure: StateFlow<Set<String>> = _unsure.asStateFlow()

    val checkAttemptedAtMs: Long? get() = prefs.getLong(KEY_ATTEMPTED_AT, 0L).takeIf { it > 0L }

    fun noteAttempt(atMs: Long, signIn: SignIn) {
        signIn.ifCurrent { prefs.edit().putLong(KEY_ATTEMPTED_AT, atMs).apply() }
    }

    /**
     * Keeps [list]'s result, read from [readStartedAtMs]; one whose read began before the stored
     * one's is dropped, so a check that started before a post cannot bring back a course the post
     * finished, unless the stored one is ahead of the clock. So is one with courses left that began
     * before the refusal of the stored password that still holds ([forgetPending]).
     */
    fun record(list: EvaluationList?, readStartedAtMs: Long, signIn: SignIn, nowMs: Long = System.currentTimeMillis()) {
        signIn.ifCurrent {
            synchronized(lock) {
                val stored = _check.value
                if (stored != null && stored.readStartedAtMs > readStartedAtMs && stored.readStartedAtMs <= nowMs) return@ifCurrent
                val check = EvaluationCheck.of(list, readStartedAtMs)
                val refusedAt = passwordRefusedAtMs
                if (check.outcome is EvaluationCheck.Outcome.Pending && refusedAt != null && refusedAt in (readStartedAtMs + 1)..nowMs) {
                    return@ifCurrent
                }
                val (kind, count) = when (val outcome = check.outcome) {
                    is EvaluationCheck.Outcome.Pending -> OUTCOME_PENDING to outcome.count
                    is EvaluationCheck.Outcome.AllDone -> OUTCOME_ALL_DONE to 0
                    is EvaluationCheck.Outcome.NoList -> OUTCOME_NO_LIST to 0
                }
                prefs.edit()
                    .putString(KEY_OUTCOME, kind)
                    .putInt(KEY_PENDING, count)
                    .putLong(KEY_READ_STARTED_AT, readStartedAtMs)
                    .apply()
                _check.value = check
            }
        }
    }

    /**
     * Marks [courseNo] unsure, right before its post, and answers where the mark stands: on disk
     * (`commit`), so a process killed while the post is out still holds the course at its next
     * start, and one tap never posts it again; refused by the disk, as with storage full; or not
     * written, as the sign-in ended. The post goes only on [Mark.ON_DISK]. Only a mark that reached
     * disk is ever held, so a course held already counts.
     */
    fun markUnsure(courseNo: String, signIn: SignIn): Mark = signIn.ifCurrent {
        synchronized(lock) {
            val held = _unsure.value
            if (courseNo in held) return@synchronized Mark.ON_DISK
            val next = held + courseNo
            val onDisk = prefs.edit().putStringSet(KEY_UNSURE, next).commit()
            // Android's own copy took the mark before the file write failed, and the next write of
            // any key would carry it to disk: it goes back to what is held.
            if (!onDisk) prefs.edit().putStringSet(KEY_UNSURE, held).apply() else _unsure.value = next
            if (onDisk) Mark.ON_DISK else Mark.REFUSED
        }
    } ?: Mark.SIGNED_OUT

    /** Where a mark [markUnsure] was asked for stands. */
    enum class Mark {
        /** On disk, now or from before: the post may go. */
        ON_DISK,

        /** The disk refused it, as with storage full: nothing goes, and the student is told why. */
        REFUSED,

        /** The sign-in ended: nothing goes, and the page went with the account. */
        SIGNED_OUT,
    }

    /**
     * Lets go of [courseNo]'s mark. Written later (`apply`): a clear that never reaches disk leaves
     * the course held at the next start, the safe side, as no post ever goes for a held course by
     * itself.
     */
    fun clearUnsure(courseNo: String, signIn: SignIn) = editUnsure(signIn) { it - courseNo }

    /**
     * Lets go of the courses [list] shows done. A course the list leaves out stays held: a list read
     * between terms may omit it, and its post may still have been saved.
     */
    fun settleUnsure(list: EvaluationList, signIn: SignIn) {
        val done = list.courses.filter { it.isDone }.map { it.courseNo }.toSet()
        editUnsure(signIn) { it - done }
    }

    /** A change that only lets go of courses: any write lost keeps them held. */
    private fun editUnsure(signIn: SignIn, change: (Set<String>) -> Set<String>) {
        signIn.ifCurrent {
            synchronized(lock) {
                val next = change(_unsure.value)
                if (next == _unsure.value) return@ifCurrent
                prefs.edit().putStringSet(KEY_UNSURE, next).apply()
                _unsure.value = next
            }
        }
    }

    /**
     * Drops a result with courses left whose read began before [refusedAtMs], when the school called
     * the stored password wrong: no check runs until it takes one again, so nothing else would clear
     * its dot. One read since stands. Held until the school takes a password again (null), so that a
     * read under way as it was refused brings no dot back once it ends ([record]).
     */
    fun forgetPending(refusedAtMs: Long?, signIn: SignIn) {
        if (refusedAtMs == null) {
            synchronized(lock) { passwordRefusedAtMs = null }
            return
        }
        signIn.ifCurrent {
            synchronized(lock) {
                passwordRefusedAtMs = refusedAtMs
                val stored = _check.value ?: return@ifCurrent
                if (stored.outcome !is EvaluationCheck.Outcome.Pending || stored.readStartedAtMs >= refusedAtMs) return@ifCurrent
                prefs.edit().remove(KEY_OUTCOME).remove(KEY_PENDING).remove(KEY_READ_STARTED_AT).apply()
                _check.value = null
            }
        }
    }

    override fun forgetAccount() {
        synchronized(lock) {
            clear()
            passwordRefusedAtMs = null
            _check.value = null
            _unsure.value = emptySet()
        }
    }

    private fun clear() = prefs.edit().clear().apply()

    private fun readCheck(): EvaluationCheck? {
        val startedAt = prefs.getLong(KEY_READ_STARTED_AT, -1L).takeIf { it >= 0L } ?: return null
        val outcome = when (prefs.getString(KEY_OUTCOME, null)) {
            OUTCOME_PENDING -> EvaluationCheck.Outcome.Pending(prefs.getInt(KEY_PENDING, 0))
            OUTCOME_ALL_DONE -> EvaluationCheck.Outcome.AllDone
            OUTCOME_NO_LIST -> EvaluationCheck.Outcome.NoList
            else -> return null
        }
        return EvaluationCheck(outcome, startedAt)
    }

    private fun readUnsure(): Set<String> = prefs.getStringSet(KEY_UNSURE, emptySet())?.toSet().orEmpty()

    private companion object {
        const val PREFS_NAME = "course_evaluations"
        const val KEY_OUTCOME = "check_outcome"
        const val KEY_PENDING = "check_pending"
        const val KEY_READ_STARTED_AT = "check_read_started_at"
        const val KEY_ATTEMPTED_AT = "check_attempted_at"
        const val KEY_UNSURE = "unsure_courses"
        const val OUTCOME_PENDING = "pending"
        const val OUTCOME_ALL_DONE = "all_done"
        const val OUTCOME_NO_LIST = "no_list"
    }
}
