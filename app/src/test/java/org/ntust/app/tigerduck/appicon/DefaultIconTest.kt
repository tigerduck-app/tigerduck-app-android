package org.ntust.app.tigerduck.appicon

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.plus
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.data.preferences.AppIconPreference
import org.ntust.app.tigerduck.ui.screen.settings.AppIconViewModel
import org.ntust.app.tigerduck.util.JvmContext
import java.util.Collections
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * The Default icon following the order the portal sets (`icon_order` of `GET /v4/app-home`,
 * MOCK-SPEC 3.5), as on the iPhone (`AppIconOrderTests`): the first icon of the order this build
 * ships, else the build's own; taken up once per changed order, and never over a pick.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class DefaultIconTest {

    private val file = JvmContext().getSharedPreferences("tigerduck_prefs", 0)

    private fun preference() = AppIconPreference(file)

    private suspend fun AppIconPreference.onLauncher() = launcherIcon.first()

    @Test
    fun `Default is the first icon of the order this build ships, names it does not ship skipped`() {
        assertEquals(
            AppIcon.TIGER_DUCK_CHRISTMAS,
            AppIcon.defaultFor(listOf("NotInThisBuild", "TigerDuckChristmas", "TigerDuck")),
        )
        assertEquals(AppIcon.NAIHU, AppIcon.defaultFor(listOf("Naihu", "TigerDuck")))
    }

    @Test
    fun `an order with no icon this build ships, an empty one or none at all leaves Default on the build's own`() {
        assertEquals(AppIcon.DEFAULT, AppIcon.defaultFor(listOf("NotInThisBuild", "tigerduck")))
        assertEquals(AppIcon.DEFAULT, AppIcon.defaultFor(emptyList()))
        assertEquals(AppIcon.DEFAULT, AppIcon.defaultFor(null))
    }

    @Test
    fun `an icon is named by the iPhone's name, the last part of its alias, and Default by none`() {
        AppIcon.entries.filter { it != AppIcon.DEFAULT }.forEach { icon ->
            assertEquals(icon, AppIcon.named(icon.alias.substringAfterLast('.')))
        }
        assertNull(AppIcon.named("MainActivity"))
        assertNull(AppIcon.named(""))
    }

    @Test
    fun `Default follows a changed order once, and the order applied is kept`() = runTest(UnconfinedTestDispatcher()) {
        val icon = preference()
        val order = listOf("NotInThisBuild", "TigerDuckChristmas", "TigerDuck")

        assertTrue(icon.follow(order))
        assertFalse("the same order again is no change", icon.follow(order))

        assertEquals(AppIcon.DEFAULT, icon.value)
        assertEquals(AppIcon.TIGER_DUCK_CHRISTMAS, icon.onLauncher())
        assertEquals(AppIcon.TIGER_DUCK_CHRISTMAS, icon.defaultIcon)
        val next = preference()
        assertEquals("kept across a restart", order, next.appliedOrder.value)
        assertFalse(next.follow(order))
        assertEquals(AppIcon.TIGER_DUCK_CHRISTMAS, next.onLauncher())
    }

    @Test
    fun `the launcher is told only when what Default shows changes`() = runTest(UnconfinedTestDispatcher()) {
        val icon = preference()
        val shown = mutableListOf<AppIcon>()
        backgroundScope.showKeptIcon(icon) { shown += it; true }

        icon.follow(listOf("TigerDuckChristmas", "TigerDuck"))
        icon.follow(listOf("TigerDuckChristmas", "TigerDuck"))
        icon.follow(listOf("TigerDuckChristmas", "Naihu"))
        icon.follow(listOf("TigerDuck"))

        assertEquals(listOf(AppIcon.DEFAULT, AppIcon.TIGER_DUCK_CHRISTMAS, AppIcon.TIGER_DUCK), shown)
    }

    @Test
    fun `a pick is never changed by the order, and Default chosen again shows the order's icon`() =
        runTest(UnconfinedTestDispatcher()) {
            val icon = preference()
            icon.value = AppIcon.TIGER_DUCK

            assertTrue(icon.follow(listOf("TigerDuckChristmas")))

            assertEquals(AppIcon.TIGER_DUCK, icon.value)
            assertEquals(AppIcon.TIGER_DUCK, icon.onLauncher())
            assertEquals("still kept for Default", listOf("TigerDuckChristmas"), icon.appliedOrder.value)

            val shown = mutableListOf<AppIcon>()
            assertTrue(icon.choose(AppIcon.DEFAULT) { shown += it; true })
            assertEquals(listOf(AppIcon.TIGER_DUCK_CHRISTMAS), shown)
            assertEquals(AppIcon.DEFAULT, icon.value)
            assertEquals(AppIcon.TIGER_DUCK_CHRISTMAS, icon.onLauncher())
        }

    /**
     * The follower has worked out the order's icon for Default and is about to show it when the
     * student picks Naihu in Settings: the pick stands, and the follower shows what is current once
     * it gets there, never the icon it worked out before the pick.
     */
    @Test
    fun `a Default change worked out before a pick never lands over it`() = runTest(UnconfinedTestDispatcher()) {
        val icon = preference()
        val shown = mutableListOf<AppIcon>()
        val gate = CompletableDeferred<Unit>()
        backgroundScope.showKeptIcon(icon, beforeApply = { if (it == AppIcon.TIGER_DUCK_CHRISTMAS) gate.await() }) {
            shown += it
            true
        }

        icon.follow(listOf("TigerDuckChristmas"))
        assertTrue(icon.choose(AppIcon.NAIHU) { shown += it; true })
        gate.complete(Unit)
        runCurrent()

        assertFalse("the order's icon shown over the pick: $shown", AppIcon.TIGER_DUCK_CHRISTMAS in shown)
        assertEquals(AppIcon.NAIHU, shown.last())
        assertEquals(AppIcon.NAIHU, icon.value)
    }

    /**
     * The shortcut service holds a lock of its own through a push. The follower switched the
     * launcher to the order's icon and its publication of the library QR shortcut is stalled there:
     * a tap in Settings meanwhile, through the page's own pick and its own publication, returns at
     * once, as no publication runs on the tap's thread. Its publication follows the stalled one.
     */
    @Test
    fun `a tap never waits on a shortcut publication, the follower's or its own`() {
        val icon = preference()
        val service = Any()
        val stalled = CountDownLatch(1)
        val released = CountDownLatch(1)
        val publications = CountDownLatch(2)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val shortcut = ShortcutRepublisher(scope) {
            synchronized(service) {
                stalled.countDown()
                released.await()
                publications.countDown()
            }
        }
        scope.showKeptIcon(icon, shortcut = shortcut) { it != AppIcon.DEFAULT }
        try {
            icon.follow(listOf("TigerDuckChristmas"))
            assertTrue("the follower is publishing", stalled.await(10, TimeUnit.SECONDS))

            val tap = CompletableFuture.supplyAsync { AppIconViewModel(icon, shortcut) { true }.choose(AppIcon.NAIHU) }

            assertTrue("the tap returns while the publication is stalled", tap.get(5, TimeUnit.SECONDS))
            assertEquals(AppIcon.NAIHU, icon.value)
            released.countDown()
            assertTrue("the tap's publication follows", publications.await(10, TimeUnit.SECONDS))
        } finally {
            released.countDown()
            scope.cancel()
        }
    }

    /**
     * The first publication is held, as a push stalled in the shortcut service, after it has read the
     * entry it lands on. Meanwhile picks and new orders race from several threads with the follower,
     * which is then stopped and joined, so every publication it asked for has been asked; a last
     * pick switches the entry once more, to one the held publication did not find. Only then does
     * the held publication go on, and exactly one more must follow, on the final entry, with never
     * two at once: a publisher that dropped what was asked while it was busy would leave the
     * shortcut on the first entry. The fake service records, as each publication starts, the entry
     * it finds, which the system attaches a pushed shortcut to, and how many run at once.
     */
    @Test
    fun `a switch during a publication is followed by one on the final entry, and none overlap`() {
        val icon = preference()
        val enabled = AtomicReference(AppIcon.DEFAULT)
        val running = AtomicInteger()
        val mostAtOnce = AtomicInteger()
        val started = AtomicInteger()
        val entries = Collections.synchronizedList(mutableListOf<AppIcon>())
        val firstHeld = CountDownLatch(1)
        val firstReleased = CountDownLatch(1)
        val secondDone = CountDownLatch(1)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val shortcut = ShortcutRepublisher(scope + Dispatchers.IO) {
            mostAtOnce.accumulateAndGet(running.incrementAndGet(), ::maxOf)
            entries += enabled.get()
            val nth = started.incrementAndGet()
            if (nth == 1) {
                firstHeld.countDown()
                firstReleased.await()
            }
            running.decrementAndGet()
            if (nth == 2) secondDone.countDown()
        }
        // The launcher: Naihu is the build's own, on Default's entry.
        val show = { shown: AppIcon ->
            val entry = if (shown == AppIcon.NAIHU) AppIcon.DEFAULT else shown
            enabled.getAndSet(entry) != entry
        }
        val follower = scope.showKeptIcon(icon, shortcut = shortcut, show = show)
        val pool = Executors.newFixedThreadPool(4)
        try {
            assertTrue(icon.choose(AppIcon.TIGER_DUCK, shortcut, show))
            assertTrue("the first publication is held", firstHeld.await(5, TimeUnit.SECONDS))
            assertEquals(listOf(AppIcon.TIGER_DUCK), entries.toList())

            val picks = listOf(AppIcon.TIGER_DUCK, AppIcon.TIGER_DUCK_CHRISTMAS, AppIcon.DEFAULT, AppIcon.NAIHU)
            val orders = listOf(listOf("TigerDuckChristmas"), listOf("TigerDuck"), listOf("Naihu"), emptyList())
            val race = (0 until 80).map { i ->
                Callable { if (i % 2 == 0) icon.choose(picks[i / 2 % 4], shortcut, show) else icon.follow(orders[i / 2 % 4]) }
            }
            pool.invokeAll(race).forEach { it.get() }
            // The follower's switch and its request run with no suspension between them, so once it
            // is joined every request it made has been made.
            runBlocking { follower.cancelAndJoin() }
            // A last switch while the first publication is still held, asked for at once by the pick.
            icon.choose(AppIcon.NAIHU, shortcut, show)
            assertTrue(icon.choose(AppIcon.TIGER_DUCK_CHRISTMAS, shortcut, show))
            assertEquals(AppIcon.TIGER_DUCK_CHRISTMAS, enabled.get())
            assertEquals("still only the held publication", 1, started.get())

            firstReleased.countDown()

            assertTrue("a publication follows the held one: $entries", secondDone.await(5, TimeUnit.SECONDS))
            assertEquals(listOf(AppIcon.TIGER_DUCK, AppIcon.TIGER_DUCK_CHRISTMAS), entries.toList())
            assertEquals("publications at once", 1, mostAtOnce.get())
        } finally {
            firstReleased.countDown()
            pool.shutdownNow()
            scope.cancel()
        }
    }

    @Test
    fun `an order with no icon this build ships returns Default to the build's own`() = runTest(UnconfinedTestDispatcher()) {
        val icon = preference()
        icon.follow(listOf("TigerDuckChristmas"))

        assertTrue(icon.follow(listOf("NotInThisBuild")))

        assertEquals(AppIcon.DEFAULT, icon.onLauncher())
    }

    /** An earlier build kept the pick alone: its users see what they saw until an order comes. */
    @Test
    fun `an update keeps the pick an earlier build kept, and Default the build's own until an order comes`() =
        runTest(UnconfinedTestDispatcher()) {
            assertEquals(AppIcon.DEFAULT, preference().value)
            assertEquals(AppIcon.DEFAULT, preference().onLauncher())
            assertNull(preference().appliedOrder.value)

            file.edit().putString("appIcon", "Naihu").commit()
            assertEquals(AppIcon.NAIHU, preference().value)
            assertEquals(AppIcon.NAIHU, preference().onLauncher())
        }

    @Test
    fun `an order this build cannot read is none`() = runTest(UnconfinedTestDispatcher()) {
        file.edit().putString("appIconOrder", "{not json").commit()

        val icon = preference()

        assertNull(icon.appliedOrder.value)
        assertEquals(AppIcon.DEFAULT, icon.onLauncher())
        assertTrue(icon.follow(listOf("TigerDuck")))
    }

    @Test
    fun `a full reset forgets the order applied with the pick`() = runTest(UnconfinedTestDispatcher()) {
        val icon = preference()
        icon.value = AppIcon.TIGER_DUCK
        icon.follow(listOf("TigerDuckChristmas"))

        file.edit().clear().commit()
        icon.reload()

        assertNull(icon.appliedOrder.value)
        assertEquals(AppIcon.DEFAULT, icon.onLauncher())
    }
}
