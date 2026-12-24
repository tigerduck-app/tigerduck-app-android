package org.ntust.app.tigerduck.network

import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What the information system's portal answers, its status read before its page (#884). */
class NtustPortalAnswerTest {

    private fun response(code: Int, retryAfter: String? = null): Response =
        Response.Builder().request(Request.Builder().url(NtustPortalService.PORTAL_URL_ZH).build())
            .protocol(Protocol.HTTP_1_1).code(code).message("")
            .apply { if (retryAfter != null) header("Retry-After", retryAfter) }
            .body("<html></html>".toResponseBody()).build()

    @Test
    fun `a failure status is kept, with how long a 429 asks to wait`() {
        val busy = runCatching { NtustPortalService.pageOf(response(429, "4")) }.exceptionOrNull() as NtustPortalError.InvalidResponse
        assertEquals(429, busy.code)
        assertEquals(4_000L, busy.retryAfterMs)
        val down = runCatching { NtustPortalService.pageOf(response(503)) }.exceptionOrNull() as NtustPortalError.InvalidResponse
        assertEquals(503, down.code)
        assertTrue(isTransientFailure(down))
    }

    @Test
    fun `a page is the page, and the host it came from`() =
        assertEquals("<html></html>" to NtustPortalService.PORTAL_HOST, NtustPortalService.pageOf(response(200)))

    /** The other language's page only widens the search, so a school in trouble is not asked for it again. */
    @Test
    fun `the page's own links are asked again, the other language's are not`() {
        val source = File("src/main/java/org/ntust/app/tigerduck/ui/screen/informationsystem/InformationSystemViewModel.kt").readText()
        val fetches = Regex("(.*)portalService\\.fetchPortalLinks\\(").findAll(source).map { "retryingForPage(" in it.groupValues[1] }.toList()
        assertEquals(listOf(true, false), fetches)
    }
}
