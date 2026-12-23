package org.ntust.app.tigerduck.data.moodle

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.ntust.app.tigerduck.network.model.moodle.MoodleMember
import org.ntust.app.tigerduck.network.moodle.MoodleStandIn
import java.lang.reflect.Type

/**
 * What a store asks Moodle in its caller's coroutine, not its own scope, still goes out for the
 * sign-in the store was built in: under the next account's, nothing is sent, no site info either.
 */
class MoodleStoreSignInTest {

    @get:Rule val tmp = TemporaryFolder()

    private val moodle = MoodleStandIn()
    private val dispatcher = StandardTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)

    @After
    fun tearDown() = scope.cancel()

    private val noCopies = object : MoodleCachePort {
        override suspend fun <T> load(type: Type, name: String): Pair<T, Long>? = null
        override suspend fun save(value: Any, fetchedAtMs: Long, name: String) = Unit
    }

    private val member = MoodleMember(
        id = 42, fullName = "A", idNumber = null, email = null, groups = emptyList(), roles = emptyList(),
        pictureUrl = "https://moodle2.ntust.edu.tw/pluginfile.php/1/user/icon/moove/f1?rev=3",
        description = "", interests = emptyList(), fields = emptyList(),
    )

    /** A store of the sign-in now, whose account the context takes as still current: only the calls' own sign-in stops them. */
    private fun store() = MoodleCourseStore(
        5, emptyList(), emptyList(), moodle.api,
        MoodleCacheContext("B1", noCopies, isCurrent = { true }, signIn = moodle.series.current), scope,
        openedPicturesDir = tmp.root, background = dispatcher,
    )

    @Test
    fun `a picture, one opened full screen, an inline image and the picture check go out under no later sign-in`() = runTest(dispatcher) {
        val store = store()
        assertFalse(store.canChangePicture())
        assertEquals("asked while signed in", 1, moodle.siteInfos)
        moodle.series.end()
        moodle.series.open()
        moodle.sent.clear()

        store.loadPicture(member)
        store.fullPicture(member)
        store.canChangePicture()
        store.inlineImage("https://moodle2.ntust.edu.tw/pluginfile.php/1/mod_label/intro/a.png", 200, MoodleImageBudget(Long.MAX_VALUE))

        assertEquals(emptyList<String>(), moodle.sent.map { it.url.toString() })
    }
}
