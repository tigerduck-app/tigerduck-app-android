package org.ntust.app.tigerduck.ui.screen.mail

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.Intent
import android.content.IntentSender
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.Feature
import com.google.android.gms.common.api.Api
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.OptionalModuleApi
import com.google.android.gms.common.api.Status
import com.google.android.gms.common.api.internal.ApiKey
import com.google.android.gms.common.moduleinstall.InstallStatusListener
import com.google.android.gms.common.moduleinstall.ModuleAvailabilityResponse
import com.google.android.gms.common.moduleinstall.ModuleAvailabilityResponse.AvailabilityStatus
import com.google.android.gms.common.moduleinstall.ModuleInstallClient
import com.google.android.gms.common.moduleinstall.ModuleInstallIntentResponse
import com.google.android.gms.common.moduleinstall.ModuleInstallRequest
import com.google.android.gms.common.moduleinstall.ModuleInstallResponse
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusCodes
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate
import com.google.android.gms.common.moduleinstall.ModuleInstallStatusUpdate.InstallState
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.common.MlKitException
import com.google.mlkit.vision.documentscanner.GmsDocumentScanner
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.ui.screen.mail.DocumentScannerException.Reason
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Google's document scanner behind [DocumentScanner], over Play services made up here as their reference documents them. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PlayDocumentScannerTest {
    private val app = RuntimeEnvironment.getApplication()
    private val page: IntentSender = PendingIntent.getActivity(app, 0, Intent("scan"), PendingIntent.FLAG_IMMUTABLE).intentSender
    private var playServices = ConnectionResult.SUCCESS
    private var memory = 4_000_000_000L
    private var online = true
    private var opens: Task<IntentSender> = Tasks.forResult(page)
    private val modules = FakeModules()
    private val downloads = mutableListOf<Float>()

    private val google = object : GmsDocumentScanner {
        override fun getStartScanIntent(activity: Activity): Task<IntentSender> = opens
        override fun getOptionalFeatures(): Array<Feature> = arrayOf(Feature("document_ui", 1))
    }

    /** ML Kit started, and the first call that needs it started. */
    private val calls = mutableListOf<String>()
    private val scanner = PlayDocumentScanner(
        app, { playServices }, { memory }, { online }, { modules }, { calls += "start" }, { calls += "scanner"; google },
    )

    private inner class FakeModules : ModuleInstallClient {
        var status = AvailabilityStatus.STATUS_ALREADY_AVAILABLE
        var session = 7
        var listener: InstallStatusListener? = null
        var requests = 0

        fun tell(state: Int, bytes: Long? = null, error: Int = 0) =
            listener!!.onInstallStatusUpdated(ModuleInstallStatusUpdate(session, state, bytes, bytes?.let { 200L }, error))

        override fun areModulesAvailable(vararg apis: OptionalModuleApi): Task<ModuleAvailabilityResponse> =
            Tasks.forResult(ModuleAvailabilityResponse(status == AvailabilityStatus.STATUS_ALREADY_AVAILABLE, status))

        override fun installModules(request: ModuleInstallRequest): Task<ModuleInstallResponse> {
            requests++
            listener = request.listener
            return Tasks.forResult(ModuleInstallResponse(session))
        }

        override fun unregisterListener(listener: InstallStatusListener): Task<Boolean> {
            val known = listener === this.listener
            this.listener = null
            return Tasks.forResult(known)
        }

        override fun deferredInstall(vararg apis: OptionalModuleApi): Task<Void> = throw AssertionError()
        override fun releaseModules(vararg apis: OptionalModuleApi): Task<Void> = throw AssertionError()
        override fun getInstallModulesIntent(vararg apis: OptionalModuleApi): Task<ModuleInstallIntentResponse> = throw AssertionError()
        override fun getApiKey(): ApiKey<Api.ApiOptions.NoOptions> = throw AssertionError()
    }

    private fun TestScope.opening() = async { runCatching { scanner.open(Activity()) { downloads += it } } }.also { runCurrent() }

    private fun Result<IntentSender>.reason() = (exceptionOrNull() as DocumentScannerException).reason

    @Test
    fun `offered with Play services that work and the memory Google asks for`() {
        assertTrue(scanner.isOffered())
        for (trouble in listOf(ConnectionResult.SERVICE_MISSING, ConnectionResult.SERVICE_VERSION_UPDATE_REQUIRED, ConnectionResult.SERVICE_DISABLED)) {
            playServices = trouble
            assertFalse(scanner.isOffered())
        }
        playServices = ConnectionResult.SUCCESS
        memory = 1_600_000_000L
        assertFalse(scanner.isOffered())
        assertEquals("asked of Play services and the phone alone", emptyList<String>(), calls)
    }

    @Test
    fun `the real thing asks this phone, which has no Play services`() {
        assertFalse(DocumentScannerBuild.scanner(app)!!.isOffered())
    }

    @Test
    fun `there already, it opens at once, offline too`() = runTest {
        online = false
        assertSame(page, opening().await().getOrThrow())
        assertEquals(0, modules.requests)
        assertEquals(emptyList<Float>(), downloads)
        assertEquals(listOf("start", "scanner"), calls)
    }

    @Test
    fun `on first use it waits for the download and tells of it`() = runTest {
        modules.status = AvailabilityStatus.STATUS_READY_TO_DOWNLOAD
        val opening = opening()
        modules.tell(InstallState.STATE_PENDING)
        modules.tell(InstallState.STATE_DOWNLOADING, 50)
        modules.tell(InstallState.STATE_INSTALLING, 200)
        runCurrent()
        assertFalse(opening.isCompleted)
        modules.tell(InstallState.STATE_COMPLETED, 200)
        assertSame(page, opening.await().getOrThrow())
        assertEquals(listOf(0f, 0.25f, 1f, 1f), downloads)
        assertNull("no longer listened to", modules.listener)
    }

    @Test
    fun `installed meanwhile by another app, it opens`() = runTest {
        modules.status = AvailabilityStatus.STATUS_READY_TO_DOWNLOAD
        modules.session = 0
        assertSame(page, opening().await().getOrThrow())
    }

    @Test
    fun `offline before the download or during it, it says so`() = runTest {
        modules.status = AvailabilityStatus.STATUS_READY_TO_DOWNLOAD
        online = false
        assertEquals(Reason.OFFLINE, opening().await().reason())
        assertEquals("nothing is asked for that cannot come", 0, modules.requests)

        online = true
        for (end in listOf(
            { modules.tell(InstallState.STATE_DOWNLOAD_PAUSED, 50) },
            { modules.tell(InstallState.STATE_FAILED, error = CommonStatusCodes.NETWORK_ERROR) },
        )) {
            val opening = opening()
            end()
            assertEquals(Reason.OFFLINE, opening.await().reason())
            assertNull(modules.listener)
        }
    }

    @Test
    fun `a download that fails or is called off ends it`() = runTest {
        modules.status = AvailabilityStatus.STATUS_READY_TO_DOWNLOAD
        val failed = opening()
        modules.tell(InstallState.STATE_FAILED, error = ModuleInstallStatusCodes.INSUFFICIENT_STORAGE)
        assertEquals(Reason.OTHER, failed.await().reason())
        val canceled = opening()
        modules.tell(InstallState.STATE_CANCELED)
        assertEquals(Reason.OTHER, canceled.await().reason())
        val refused = opening()
        modules.tell(InstallState.STATE_FAILED, error = ModuleInstallStatusCodes.NOT_ALLOWED_MODULE)
        assertEquals(Reason.UNSUPPORTED, refused.await().reason())
    }

    @Test
    fun `no longer waited for, it is no longer listened to`() = runTest {
        modules.status = AvailabilityStatus.STATUS_READY_TO_DOWNLOAD
        val opening = opening()
        opening.cancelAndJoin()
        assertNull(modules.listener)
    }

    @Test
    fun `a phone Google turns down is told apart from other trouble`() = runTest {
        modules.status = AvailabilityStatus.STATUS_UNKNOWN_MODULE
        assertEquals(Reason.UNSUPPORTED, opening().await().reason())
        modules.status = AvailabilityStatus.STATUS_ALREADY_AVAILABLE
        for ((trouble, reason) in listOf(
            MlKitException("under 1.7 GB", MlKitException.UNSUPPORTED) to Reason.UNSUPPORTED,
            MlKitException("no network", MlKitException.NETWORK_ISSUE) to Reason.OFFLINE,
            MlKitException("broken", MlKitException.INTERNAL) to Reason.OTHER,
            ApiException(Status(CommonStatusCodes.API_NOT_CONNECTED)) to Reason.OTHER,
            IllegalStateException() to Reason.OTHER,
        )) {
            opens = Tasks.forException(trouble)
            assertEquals(reason, opening().await().reason())
        }
    }

    @Test
    fun `an answer without a scan has none`() {
        assertNull(scanner.scanIn(null))
        assertNull(scanner.scanIn(Intent()))
        assertEquals("in a new process too", listOf("start", "start"), calls)
    }
}
