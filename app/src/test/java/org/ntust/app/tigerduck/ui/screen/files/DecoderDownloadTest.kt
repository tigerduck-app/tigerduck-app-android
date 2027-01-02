package org.ntust.app.tigerduck.ui.screen.files

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.ntust.app.tigerduck.files.DecoderInstaller
import org.ntust.app.tigerduck.files.DecoderInstaller.Step

/** How the file viewer gets its own decoder where the app came without it, over a store that only says what it is told to. */
@OptIn(ExperimentalCoroutinesApi::class)
class DecoderDownloadTest {
    private val store = FakeDecoderInstaller()
    private val asking = DecoderState.Asking(DecoderDownload.ABOUT_BYTES)

    private fun TestScope.page(installer: DecoderInstaller = store, available: () -> Boolean = { store.loadable }): DecoderDownload {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        return DecoderDownload(installer, TestScope(dispatcher), dispatcher, available).apply { look() }
    }

    @Test
    fun `a build with the decoder inside never asks, nor turns to the store`() = runTest {
        assertEquals(DecoderState.Ready, page(available = { true }).state.value)
        assertEquals(emptyList<String>(), store.told)
    }

    @Test
    fun `it asks before it downloads, tells how far it is, and goes on to play`() = runTest {
        val page = page()
        assertEquals(asking, page.state.value)
        assertEquals("nothing before the tap", emptyList<String>(), store.told)

        page.download()
        assertEquals(DecoderState.Downloading(), page.state.value)
        store.say(Step.Running(5, 20))
        assertEquals(DecoderState.Downloading(5, 20), page.state.value)
        store.say(Step.Installed)

        assertEquals(DecoderState.Ready, page.state.value)
        assertEquals(listOf("install"), store.told)
    }

    @Test
    fun `a second tap starts no second download`() = runTest {
        val page = page()
        page.download()
        page.download()
        assertEquals(listOf("install"), store.told)
    }

    @Test
    fun `once fetched it is not asked for again, by the next page or the next start of the app`() = runTest {
        store.fetched = true
        assertEquals(DecoderState.Ready, page().state.value)
        assertEquals(emptyList<String>(), store.told)
    }

    @Test
    fun `one that came after the page looked for it and before it asked the store is there, not asked for`() = runTest {
        // The store has no download under way any more, as this one has just ended.
        store.onLook = { store.fetched = true }
        assertEquals(DecoderState.Ready, page().state.value)
        assertEquals(1, store.looked)
        assertEquals(emptyList<String>(), store.told)
    }

    @Test
    fun `a failure stays until Retry, which starts over`() = runTest {
        val page = page()
        page.download()
        store.say(Step.Failed)
        assertEquals(DecoderState.Failed, page.state.value)

        page.download()
        assertEquals(DecoderState.Downloading(), page.state.value)
        store.say(Step.Installed)
        assertEquals(DecoderState.Ready, page.state.value)
        assertEquals(listOf("install", "install"), store.told)
    }

    @Test
    fun `libraries that came and do not load are a failure, not a player that ends the app`() = runTest {
        val page = page(available = { false })
        page.download()
        store.say(Step.Installed)
        assertEquals(DecoderState.Failed, page.state.value)
    }

    @Test
    fun `cancel stops it and asks again, with the size the store told`() = runTest {
        val page = page()
        page.download()
        store.say(Step.Running(5, 20))
        page.cancel()
        assertEquals(DecoderState.Asking(20), page.state.value)
        assertEquals(listOf("install", "cancel"), store.told)

    }

    @Test
    fun `a download the store does not stop stays on the page`() = runTest {
        store.cancels = false
        val page = page()
        page.download()
        store.say(Step.Running(5, 20))
        page.cancel()
        assertEquals(DecoderState.Downloading(5, 20), page.state.value)
        store.say(Step.Running(6, 20))
        assertEquals(DecoderState.Downloading(6, 20), page.state.value)
        store.say(Step.Installed)
        assertEquals(DecoderState.Ready, page.state.value)
    }

    @Test
    fun `a download the store canceled asks again`() = runTest {
        val page = page()
        page.download()
        store.say(Step.Canceled)
        assertEquals(asking, page.state.value)
    }

    @Test
    fun `a download under way is taken up without asking`() = runTest {
        store.say(Step.Running(7, 20))
        val page = page()
        assertEquals(DecoderState.Downloading(7, 20), page.state.value)
        store.say(Step.Installed)
        assertEquals(DecoderState.Ready, page.state.value)
        assertEquals("nothing was started", emptyList<String>(), store.told)
    }

    @Test
    fun `a page that offers the download shows the one another page starts, to its end`() = runTest {
        val (here, there) = page() to page()
        there.download()
        store.say(Step.Running(7, 20))
        assertEquals(DecoderState.Downloading(7, 20), here.state.value)
        store.say(Step.Installed)
        assertEquals(DecoderState.Ready, here.state.value)
    }

    @Test
    fun `one that failed before the page was opened is offered anew`() = runTest {
        store.say(Step.Failed)
        assertEquals(asking, page().state.value)
    }

    @Test
    fun `only a download the page showed to its end is its own to play from`() = runTest {
        var heard = 0
        fun TestScope.page() = UnconfinedTestDispatcher(testScheduler).let {
            DecoderDownload(store, TestScope(it), it, { store.loadable }, onFetched = { heard++ }).apply { look() }
        }
        val page = page()
        store.say(Step.Installed)
        assertEquals("it offered one still", DecoderState.Ready, page.state.value)
        assertEquals(0, heard)

        store.fetched = false
        store.loadable = false
        val next = page()
        next.download()
        store.say(Step.Installed)
        assertEquals(DecoderState.Ready, next.state.value)
        assertEquals(1, heard)
    }

    @Test
    fun `the store's own question waits for its answer`() = runTest {
        val page = page()
        page.download()
        store.say(Step.NeedsConsent)
        assertEquals(DecoderState.Consent, page.state.value)
        store.say(Step.Running(1, 20))
        assertEquals(DecoderState.Downloading(1, 20), page.state.value)
    }

    @Test
    fun `where there is no store nothing is offered`() = runTest {
        val page = page(DecoderInstaller.None, available = { false })
        assertEquals(DecoderState.Failed, page.state.value)
        page.download()
        assertEquals(DecoderState.Failed, page.state.value)
    }
}
