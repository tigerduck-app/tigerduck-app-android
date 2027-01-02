package org.ntust.app.tigerduck.files

import android.os.Bundle
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityOptionsCompat
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.android.play.core.splitinstall.SplitInstallException
import com.google.android.play.core.splitinstall.SplitInstallSessionState
import com.google.android.play.core.splitinstall.model.SplitInstallErrorCode
import com.google.android.play.core.splitinstall.model.SplitInstallSessionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.files.DecoderInstaller.Step
import java.time.Duration

/** What Google Play's module installer says, as the file viewer's page is told it. */
class DecoderModuleTest : OverPlay() {

    @Test
    fun `a download is told to its end`() {
        val steps = follow()
        say(state(SplitInstallSessionStatus.PENDING))
        say(state(SplitInstallSessionStatus.DOWNLOADING, 5, 20))
        say(state(SplitInstallSessionStatus.DOWNLOADING, 9, 99, name = "another"))
        say(state(SplitInstallSessionStatus.INSTALLING, 20, 20))
        say(state(SplitInstallSessionStatus.INSTALLED, 20, 20))

        assertEquals(listOf(Step.Running(), Step.Running(5, 20), Step.Running(20, 20), Step.Installed), steps)
    }

    @Test
    fun `no Play Store, an app it did not install, no network and a full phone are failures`() {
        for (code in listOf(SplitInstallErrorCode.PLAY_STORE_NOT_FOUND, SplitInstallErrorCode.APP_NOT_OWNED, SplitInstallErrorCode.NETWORK_ERROR, SplitInstallErrorCode.INSUFFICIENT_STORAGE)) {
            starts = { Tasks.forException(SplitInstallException(code)) }
            val _ = follow { it.last() == Step.Failed }
        }
        starts = { error("a broken Play") }
        val _ = follow { it.last() == Step.Failed }
    }

    @Test
    fun `a full phone found out on the way is a failure too`() {
        val steps = follow()
        say(state(SplitInstallSessionStatus.FAILED, error = SplitInstallErrorCode.INSUFFICIENT_STORAGE))
        assertEquals(listOf(Step.Running(), Step.Failed), steps)
    }

    @Test
    fun `a module that is there already is installed at once`() {
        starts = { Tasks.forResult(0) }
        val _ = follow { it.last() == Step.Installed }
    }

    @Test
    fun `a download under way is followed, not started again`() {
        plays(state(SplitInstallSessionStatus.CANCELED, id = 3), state(SplitInstallSessionStatus.DOWNLOADING, 5, 20))
        val _ = follow { it.last() == Step.Running(5, 20) }
        assertEquals(0, started)
    }

    @Test
    fun `cancel stops the download, whose last words do not reach the next one`() {
        follow()
        say(state(SplitInstallSessionStatus.DOWNLOADING, 5, 20))
        cancel()
        assertEquals(listOf(7), stopped)

        page?.cancel()
        starts = { Tasks.forResult(8) }
        val next = follow()
        say(state(SplitInstallSessionStatus.CANCELED))
        say(state(SplitInstallSessionStatus.DOWNLOADING, 1, 20, id = 8))
        assertEquals(listOf<Step>(Step.Running(), Step.Running(1, 20)), next)
    }

    @Test
    fun `cancel before Play gave it a number stops it once it has one, and it stands till then`() {
        val number = TaskCompletionSource<Int>()
        starts = { number.task }
        val steps = follow()
        module.cancel()
        pass(Duration.ofSeconds(2))
        say(state(SplitInstallSessionStatus.PENDING))
        assertTrue(stopped.isEmpty())
        assertEquals(listOf<Step>(Step.Running()), steps)

        module.install()
        number.setResult(7)
        until { steps.last() == Step.Canceled }
        assertEquals(listOf(7), stopped)
        assertEquals("Download tapped meanwhile starts no second one", 1, started)
    }

    @Test
    fun `cancel before Play gave it a number, which it never does`() {
        val number = TaskCompletionSource<Int>()
        starts = { number.task }
        val steps = follow()
        module.cancel()
        number.setException(SplitInstallException(SplitInstallErrorCode.NETWORK_ERROR))
        until { steps.last() == Step.Canceled }
        assertTrue("$steps", Step.Failed !in steps)
    }

    @Test
    fun `a download goes on being heard with no page open, as Play unpacks it only for a listener`() {
        follow()
        say(state(SplitInstallSessionStatus.DOWNLOADING, 5, 20))
        page?.cancel()
        until { page?.isCompleted == true }
        assertEquals(1, listeners.size)

        say(state(SplitInstallSessionStatus.DOWNLOADING, 9, 20))
        assertEquals("the next page takes it up where it is", listOf(Step.Running(9, 20)), watch())
        say(state(SplitInstallSessionStatus.INSTALLED, 20, 20))
        assertEquals("one for the process", 1, listeners.size)
        assertEquals(1, started)
    }

    @Test
    fun `Download right after Cancel waits until Play let go of the old one`() {
        follow()
        say(state(SplitInstallSessionStatus.DOWNLOADING, 5, 20))
        var asked = 0
        sessions = {
            asked++
            Tasks.forResult(if (asked < 4) listOf(state(SplitInstallSessionStatus.CANCELING, 5, 20)) else emptyList())
        }
        starts = {
            if (asked < 4) Tasks.forException(SplitInstallException(SplitInstallErrorCode.INCOMPATIBLE_WITH_EXISTING_SESSION)) else Tasks.forResult(8)
        }
        cancel()
        page?.cancel()

        val next = follow()
        say(state(SplitInstallSessionStatus.DOWNLOADING, 1, 20, id = 8))
        assertEquals(Step.Running(1, 20), next.last())
        assertTrue("$next", Step.Failed !in next)
    }

    @Test
    fun `cancel stops a download Play told of before it gave its number`() {
        starts = { TaskCompletionSource<Int>().task }
        follow()
        say(state(SplitInstallSessionStatus.PENDING))
        module.cancel()
        assertEquals(listOf(7), stopped)
    }

    @Test
    fun `a download Play refuses to cancel goes on, and is heard out`() {
        val answer = TaskCompletionSource<Void>()
        onStop = { answer.task }
        val steps = follow()
        plays(state(SplitInstallSessionStatus.DOWNLOADING, 5, 20))
        say(state(SplitInstallSessionStatus.DOWNLOADING, 5, 20))
        module.cancel()
        answer.setException(SplitInstallException(SplitInstallErrorCode.INTERNAL_ERROR))
        pass(Duration.ofSeconds(1))
        say(state(SplitInstallSessionStatus.DOWNLOADING, 9, 20))
        assertEquals(Step.Running(9, 20), steps.last())
        assertTrue("$steps", Step.Canceled !in steps)

        onStop = { Tasks.forResult(null) }
        module.cancel()
        say(state(SplitInstallSessionStatus.CANCELING, 9, 20))
        assertEquals("another tap asks Play again", listOf(7, 7), stopped)
        assertEquals(Step.Canceled, steps.last())
    }

    @Test
    fun `a download Play took on to cancel stands until it is`() {
        val steps = follow()
        plays(state(SplitInstallSessionStatus.DOWNLOADING, 5, 20))
        say(state(SplitInstallSessionStatus.DOWNLOADING, 5, 20))
        module.cancel()
        pass(Duration.ofSeconds(5))
        say(state(SplitInstallSessionStatus.DOWNLOADING, 9, 20))
        assertEquals(Step.Running(9, 20), steps.last())
        say(state(SplitInstallSessionStatus.CANCELED, 9, 20))
        assertEquals(Step.Canceled, steps.last())
    }

    @Test
    fun `a download Play knows no more is canceled, though it refuses`() {
        onStop = { Tasks.forException(SplitInstallException(SplitInstallErrorCode.SESSION_NOT_FOUND)) }
        follow()
        cancel()
        assertEquals(listOf(7), stopped)
    }

    /** Play has a question to ask first: a state the library makes only of what Play sends it, not in its own factory. */
    private fun question(): SplitInstallSessionState {
        val sent = Bundle().apply {
            putInt("session_id", 7)
            putInt("status", SplitInstallSessionStatus.REQUIRES_USER_CONFIRMATION)
            putStringArrayList("module_names", arrayListOf("decoder"))
        }
        // By what it takes, as its name is Play's own.
        val read = SplitInstallSessionState::class.java.methods.single { it.parameterTypes.contentEquals(arrayOf(Bundle::class.java)) }
        return read.invoke(null, sent) as SplitInstallSessionState
    }

    private val launcher = object : ActivityResultLauncher<IntentSenderRequest>() {
        override val contract = ActivityResultContracts.StartIntentSenderForResult()
        override fun launch(input: IntentSenderRequest, options: ActivityOptionsCompat?) = Unit
        override fun unregister() = Unit
    }

    @Test
    fun `Play's question is passed on, and the download waits for its answer`() {
        val steps = follow()
        say(question())
        assertEquals(Step.NeedsConsent, steps.last())
        module.askConsent(launcher)
        pass(Duration.ofSeconds(1))
        assertEquals(Step.NeedsConsent, steps.last())
        say(state(SplitInstallSessionStatus.DOWNLOADING, 5, 20))
        assertEquals(Step.Running(5, 20), steps.last())
    }

    @Test
    fun `a question that cannot be shown is a failure, which Play is not left waiting with`() {
        val steps = follow()
        say(question())
        showsQuestion = false
        module.askConsent(launcher)
        until { steps.last() == Step.Failed }
        assertEquals(listOf(7), stopped)
    }

    @Test
    fun `cancel while Play is still ending the last one starts nothing`() {
        follow()
        plays(state(SplitInstallSessionStatus.CANCELING, 5, 20))
        cancel()
        page?.cancel()
        started = 0
        module.install()
        pass(Duration.ofSeconds(1))
        cancel()
        plays()
        pass(Duration.ofSeconds(20))
        assertEquals(0, started)
    }
}
