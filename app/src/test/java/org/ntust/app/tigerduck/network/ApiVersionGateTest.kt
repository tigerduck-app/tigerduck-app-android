package org.ntust.app.tigerduck.network

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.ntust.app.tigerduck.network.backend.BackendError

/**
 * An `app_version_retired` judges the version the backend holds for this device, which after an
 * update can be the build that ran before until this one has told it
 * ([org.ntust.app.tigerduck.push.VersionReport]); the gate waits while the report holds it back.
 * A retired API is not about the device's version and latches at once.
 */
class ApiVersionGateTest {

    private var asked = 0

    @Before fun reset() = ApiVersionGate.resetForTesting()

    @After fun tearDown() = ApiVersionGate.resetForTesting()

    // When the request the last question was about went out.
    private var askedAbout: Long? = null

    private fun holding(holds: Boolean) {
        ApiVersionGate.holdsVersionRetirement = { sentAt -> asked++; askedAbout = sentAt; holds }
    }

    @Test
    fun `the version report is asked about the time the refused request went out`() {
        holding(true)

        ApiVersionGate.note(BackendError(410, "app_version_retired"), sentAt = 42L)

        assertEquals(42L, askedAbout)
    }

    @Test
    fun `an app version retirement the version report holds back does not latch`() {
        holding(true)

        ApiVersionGate.note(BackendError(410, "app_version_retired"))

        assertFalse(ApiVersionGate.isRetired.value)
        assertEquals(1, asked)
    }

    @Test
    fun `an app version retirement latches once the version report lets it`() {
        holding(false)

        ApiVersionGate.note(BackendError(410, "app_version_retired"))

        assertTrue(ApiVersionGate.isRetired.value)
    }

    @Test
    fun `a retired API latches whatever the version report holds`() {
        holding(true)

        ApiVersionGate.note(BackendError(410, "api_retired"))

        assertTrue(ApiVersionGate.isRetired.value)
        assertEquals("the device's version has nothing to do with it", 0, asked)
    }

    @Test
    fun `a 410 naming no code latches whatever the version report holds`() {
        holding(true)

        ApiVersionGate.note(BackendError(410, null))

        assertTrue(ApiVersionGate.isRetired.value)
        assertEquals(0, asked)
    }

    @Test
    fun `other refusals neither latch nor ask the version report`() {
        holding(false)

        ApiVersionGate.note(BackendError(409, "sync_revision_expired"))
        ApiVersionGate.note(BackendError(401, "app_version_retired"))

        assertFalse(ApiVersionGate.isRetired.value)
        assertEquals(0, asked)
    }

    @Test
    fun `with no version report the gate latches as it always has`() {
        ApiVersionGate.note(BackendError(410, "app_version_retired"))

        assertTrue(ApiVersionGate.isRetired.value)
    }
}
