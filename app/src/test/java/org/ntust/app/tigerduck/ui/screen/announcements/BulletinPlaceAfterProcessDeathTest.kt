package org.ntust.app.tigerduck.ui.screen.announcements

import android.app.Application
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.runtime.remember
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.SavedStateHandle
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.data.BulletinReadStateStore
import org.ntust.app.tigerduck.data.BulletinRepository
import org.ntust.app.tigerduck.data.cache.BulletinCache
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.V3TokenStore
import org.ntust.app.tigerduck.network.BulletinApiClient
import org.ntust.app.tigerduck.network.model.BulletinSummary
import org.ntust.app.tigerduck.ui.theme.TigerDuckAppTheme
import org.ntust.app.tigerduck.util.AppReturns
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The bulletin list after Android killed the process behind it: a view model and a repository made
 * anew, whose bulletins come from the cache and whose saved department only once the department
 * list loads. The list is still where the student left it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "en-w400dp-h600dp")
class BulletinPlaceAfterProcessDeathTest {

    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val context = RuntimeEnvironment.getApplication()
    private val prefs = AppPreferences(context).apply { announcementApiBaseUrlOverride = "http://127.0.0.1:9/v3" }
    private val cache = BulletinCache(context)
    private val restoration = StateRestorationTester(composeRule)

    /** The department list answers once this opens; open from the start but where a test closes it. */
    @Volatile private var departments = CountDownLatch(0)

    private val client = OkHttpClient.Builder().addInterceptor { chain ->
        val taxonomy = chain.request().url.encodedPath.endsWith("/taxonomy")
        if (taxonomy) departments.await(20, TimeUnit.SECONDS)
        Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(if (taxonomy) 200 else 503)
            .message("")
            .body((if (taxonomy) TAXONOMY else "{}").toResponseBody("application/json".toMediaType()))
            .build()
    }.build()

    private lateinit var vm: AnnouncementsViewModel

    /** [orgs] as the back-stack entry saved them, for a view model and a repository of a new process. */
    private fun newProcess(orgs: List<String>): AnnouncementsViewModel {
        val tokens = V3TokenStore(context.getSharedPreferences("v3-tokens-test", Context.MODE_PRIVATE))
        return AnnouncementsViewModel(
            SavedStateHandle(mapOf("selectedOrgs" to orgs.toTypedArray())),
            BulletinApiClient(client, prefs, AuthTokenManager(tokens, client, prefs, "device-1")),
            cache, BulletinRepository(), BulletinReadStateStore(context), testSessions(context),
            AppReturns(now = { 0L }, register = {}),
        ).also { vm = it }
    }

    @Before
    fun fillCache() = runBlocking {
        // Every other one the library's; the newest id first.
        cache.save((1..60).map { bulletin(it, if (it % 2 == 0) "library" else "registrar") })
    }

    @After
    fun letGo() = departments.countDown()

    private fun bulletin(id: Int, org: String) = BulletinSummary(
        id = id, externalId = "bulletin-$id", title = "Bulletin $id", titleClean = null, canonicalOrg = org,
        importance = null, summary = null, sourceUrl = null, postedAt = "2026-10-01T00:00:00Z",
    )

    private fun show(orgs: List<String>) {
        restoration.setContent {
            val model = remember { newProcess(orgs) }
            TigerDuckAppTheme(darkTheme = false) {
                AnnouncementsScreen(onOpenBulletin = {}, signedIn = true, onOpenSignInSettings = {}, viewModel = model)
            }
        }
        awaitFilter(orgs)
    }

    private fun awaitFilter(orgs: List<String>) {
        eventually {
            vm.state.value.let { it.displayed.isNotEmpty() && it.taxonomy != null && it.selectedOrgs == orgs.toSet() }
        }
        composeRule.waitForIdle()
    }

    /** Answers come back on the main looper, which waitUntil alone does not run. */
    private fun eventually(condition: () -> Boolean) = composeRule.waitUntil(15_000) {
        composeRule.waitForIdle()
        condition()
    }

    private fun scrollTo(title: String) {
        // The chips' rows scroll too, sideways.
        composeRule.onNode(hasScrollToIndexAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).performScrollToNode(hasText(title))
        composeRule.waitForIdle()
        composeRule.onNodeWithText(title).assertIsDisplayed()
    }

    @Test
    fun `with a department selected, the list is back where it was once the departments load`() {
        show(listOf("library"))
        scrollTo("Bulletin 20")
        departments = CountDownLatch(1)

        restoration.emulateSavedInstanceStateRestore()
        eventually { vm.state.value.displayed.isNotEmpty() }
        composeRule.waitForIdle()
        departments.countDown()
        awaitFilter(listOf("library"))

        composeRule.onNodeWithText("Bulletin 20").assertIsDisplayed()
        composeRule.onNodeWithText("Bulletin 60").assertDoesNotExist()
    }

    @Test
    fun `a student who scrolls before the departments load is not thrown anywhere`() {
        show(listOf("library"))
        scrollTo("Bulletin 20")
        departments = CountDownLatch(1)

        restoration.emulateSavedInstanceStateRestore()
        eventually { vm.state.value.displayed.size == 60 }
        scrollTo("Bulletin 40")
        departments.countDown()
        awaitFilter(listOf("library"))

        composeRule.onNodeWithText("Bulletin 40").assertIsDisplayed()
    }

    @Test
    fun `with nothing selected, the list is back without waiting for the departments`() {
        show(emptyList())
        scrollTo("Bulletin 30")
        departments = CountDownLatch(1)

        restoration.emulateSavedInstanceStateRestore()
        eventually { vm.state.value.displayed.isNotEmpty() }
        composeRule.waitForIdle()

        assertEquals(null, vm.state.value.taxonomy)
        composeRule.onNodeWithText("Bulletin 30").assertIsDisplayed()
    }

    @Test
    fun `a department picked after that still starts at the top`() {
        show(listOf("library"))
        scrollTo("Bulletin 20")
        restoration.emulateSavedInstanceStateRestore()
        awaitFilter(listOf("library"))

        composeRule.runOnIdle { vm.setOrgFilter(setOf("registrar")) }
        composeRule.waitForIdle()

        composeRule.onNodeWithText("Bulletin 59").assertIsDisplayed()
    }

    private companion object {
        const val TAXONOMY = """{"orgs":[{"id":"library","label":"圖書館"},{"id":"registrar","label":"註冊組"}],"tags":[],"default_tags":[]}"""
    }
}
