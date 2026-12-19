package org.ntust.app.tigerduck.network

import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException

/**
 * Where the sign-in form's POST failed (#928): before its body, which carries the password, went
 * out, it says so ([PasswordNotSentException]); after, the failure is what it is, a connection
 * refused on the way to SSO's answer included.
 */
class SignInFormPostTest {

    private val form = Request.Builder()
        .url("https://ssoam2.ntust.edu.tw/account/login".toHttpUrl())
        .post(FormBody.Builder().add("Password", "made-up").build())
        .build()

    private fun client(answer: (Request) -> Response) =
        OkHttpClient.Builder().addInterceptor { chain -> answer(chain.request()) }.build()

    private fun failure(answer: (Request) -> Response): IOException? =
        runCatching { client(answer).executeSignInFormPost(form)?.close() }.exceptionOrNull() as IOException?

    @Test
    fun `a POST that failed before its body went out says so`() {
        val failure = failure { throw ConnectException("refused") }

        assertTrue("got $failure", failure is PasswordNotSentException)
        assertTrue(failure!!.cause is ConnectException)
    }

    @Test
    fun `a failure once the body went out is what it is`() {
        val failure = failure { request ->
            request.body?.writeTo(Buffer())
            throw ConnectException("refused")
        }

        assertTrue("got $failure", failure is ConnectException)
    }

    @Test
    fun `a failure of the GET that follows the POST's 302 is what it is`() {
        var calls = 0
        val failure = failure { request ->
            calls++
            if (request.method == "GET") throw ConnectException("refused")
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(302).message("Found")
                .header("Location", "/").body("".toResponseBody("text/html".toMediaType())).build()
        }

        assertEquals(2, calls)
        assertTrue("got $failure", failure is ConnectException)
    }
}
