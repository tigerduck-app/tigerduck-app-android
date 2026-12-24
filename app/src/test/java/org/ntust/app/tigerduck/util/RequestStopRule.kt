package org.ntust.app.tigerduck.util

import org.junit.rules.ExternalResource
import org.ntust.app.tigerduck.network.ApiVersionGate
import org.ntust.app.tigerduck.shared.RequestStop

/** Leaves the process-wide stop of every request, and the gate behind it, open for the next test. */
class RequestStopRule : ExternalResource() {
    override fun before() = open()

    override fun after() = open()

    private fun open() {
        RequestStop.resetForTesting()
        ApiVersionGate.resetForTesting()
    }
}
