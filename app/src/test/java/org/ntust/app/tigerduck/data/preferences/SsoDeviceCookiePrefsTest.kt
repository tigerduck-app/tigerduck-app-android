package org.ntust.app.tigerduck.data.preferences

import android.content.Context
import android.content.SharedPreferences
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import okhttp3.Cookie
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.ntust.app.tigerduck.util.JvmContext

class SsoDeviceCookiePrefsTest {

    private val prefs: SharedPreferences = JvmContext().getSharedPreferences("sso-device-test", Context.MODE_PRIVATE)
        .also { it.edit().clear().commit() }
    private var now = NOW
    private val sso = "https://ssoam2.ntust.edu.tw/account/login".toHttpUrl()

    /** The store as a start of the app finds it: nothing in memory but [from]. */
    private fun started(from: SharedPreferences = prefs) = SsoDeviceCookiePrefs(from) { now }

    private fun parsed(header: String, url: HttpUrl = sso): Cookie = checkNotNull(Cookie.parse(url, header))

    private fun device(value: String, maxAge: Long = YEAR_S): Cookie =
        parsed("$NAME=$value; Max-Age=$maxAge; Path=/; Secure; HttpOnly; SameSite=Lax")

    private fun SsoDeviceCookiePrefs.sent(url: HttpUrl = sso): String? = forRequest(url)?.value

    @Test
    fun `the cookie is there after a restart, still secure, host-only and for every path`() {
        started().saveFromResponse(sso, listOf(device("one")))

        val cookie = checkNotNull(started().forRequest(sso))

        assertEquals("one", cookie.value)
        assertEquals(NAME, cookie.name)
        assertTrue(cookie.secure)
        assertTrue(cookie.hostOnly)
        assertTrue(cookie.httpOnly)
        assertEquals("ssoam2.ntust.edu.tw", cookie.domain)
        assertEquals("/", cookie.path)
        assertFalse("a __Host- cookie names no domain", "domain" in cookie.toString().lowercase())
    }

    @Test
    fun `no other cookie is stored`() {
        started().saveFromResponse(sso, listOf(parsed("AuthServer=s; Path=/; Secure"), parsed("__host-sso_device=x; Path=/; Secure; Max-Age=99")))

        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun `it is taken from ssoam2's own answer over https alone`() {
        val store = started()
        listOf("http://ssoam2.ntust.edu.tw/", "https://ssoam.ntust.edu.tw/", "https://moodle2.ntust.edu.tw/", "https://ssoam2.ntust.edu.tw.example.com/")
            .map { it.toHttpUrl() }
            .forEach { store.saveFromResponse(it, listOf(parsed("$NAME=x; Max-Age=99; Path=/; Secure", it))) }

        assertNull(store.sent())
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun `one a __Host- cookie may not be is refused, and leaves the one held`() {
        val store = started()
        store.saveFromResponse(sso, listOf(device("one")))
        val ofADomain = Cookie.Builder().name(NAME).value("x").domain("ssoam2.ntust.edu.tw").path("/").secure().expiresAt(FAR).build()

        listOf(parsed("$NAME=x; Max-Age=99; Path=/"), parsed("$NAME=x; Max-Age=99; Path=/account; Secure"), ofADomain, parsed("$NAME=; Max-Age=0; Path=/"))
            .forEach { store.saveFromResponse(sso, listOf(it)) }

        assertEquals("one", store.sent())
        assertEquals("one", started().sent())
    }

    @Test
    fun `it is sent to ssoam2 over https alone`() {
        val store = started()
        store.saveFromResponse(sso, listOf(device("one")))

        assertEquals("one", store.sent("https://ssoam2.ntust.edu.tw/connect/authorize".toHttpUrl()))
        listOf("http://ssoam2.ntust.edu.tw/", "https://ssoam.ntust.edu.tw/", "https://moodle2.ntust.edu.tw/", "https://x.ssoam2.ntust.edu.tw/")
            .forEach { assertNull(it, store.sent(it.toHttpUrl())) }
    }

    @Test
    fun `an expired one is dropped, from the disk too`() {
        val store = started()
        store.saveFromResponse(sso, listOf(device("one")))
        now = System.currentTimeMillis() + (YEAR_S + 60) * 1000

        assertNull(store.sent())
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun `one that expired while the app was closed is dropped`() {
        started().saveFromResponse(sso, listOf(device("one")))
        now = System.currentTimeMillis() + (YEAR_S + 60) * 1000

        assertNull(started().sent())
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun `a new value replaces it, and an answer that deletes it deletes it`() {
        val store = started()
        store.saveFromResponse(sso, listOf(device("one")))
        store.saveFromResponse(sso, listOf(device("two")))
        assertEquals("two", store.sent())
        assertEquals("two", started().sent())

        store.saveFromResponse(sso, listOf(device("", maxAge = 0)))
        assertNull(store.sent())
        assertNull(started().sent())
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun `one with no lifetime of its own is held for this run of the app alone`() {
        started().saveFromResponse(sso, listOf(device("one")))
        val store = started()
        store.saveFromResponse(sso, listOf(parsed("$NAME=two; Path=/; Secure")))

        assertEquals("two", store.sent())
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun `a stored value that is no such cookie counts as none`() {
        started().saveFromResponse(sso, listOf(device("one")))
        val key = prefs.all.keys.single()
        listOf("", "garbage", "$NAME=x; Path=/", "AuthServer=x; Path=/; Secure; Max-Age=99").forEach {
            prefs.edit().putString(key, it).commit()
            assertNull(it, started().sent())
        }
    }

    @Test
    fun `a store that cannot be read or written throws nothing, and the cookie lasts as long as the app`() {
        val broken = object : SharedPreferences by prefs {
            override fun getString(key: String?, defValue: String?): String? = throw SecurityException("made-up keystore failure")
            override fun edit(): SharedPreferences.Editor = throw SecurityException("made-up keystore failure")
        }
        val store = started(broken)

        assertNull(store.sent())
        store.saveFromResponse(sso, listOf(device("one")))
        assertEquals("one", store.sent())
        store.forget()
        assertNull(store.sent())
    }

    @Test
    fun `a value the school issues before the first load is the one kept`() {
        started().saveFromResponse(sso, listOf(device("old")))
        val store = started()

        store.saveFromResponse(sso, listOf(device("new")))

        assertEquals("new", store.sent())
        assertEquals("new", started().sent())
    }

    @Test
    fun `a value the school issues while a slow first load runs wins over the loaded one`() {
        started().saveFromResponse(sso, listOf(device("old")))
        val loading = CountDownLatch(1)
        val letGo = CountDownLatch(1)
        val slow = object : SharedPreferences by prefs {
            override fun getString(key: String?, defValue: String?): String? = prefs.getString(key, defValue).also {
                loading.countDown()
                letGo.await(5, TimeUnit.SECONDS)
            }
        }
        val store = started(slow)
        val load = thread { store.forRequest(sso) }
        assertTrue(loading.await(5, TimeUnit.SECONDS))
        val save = thread { store.saveFromResponse(sso, listOf(device("new"))) }
        letGo.countDown()
        load.join(5_000)
        save.join(5_000)

        assertEquals("new", store.sent())
        assertEquals("new", started().sent())
    }

    @Test
    fun `values land on the disk in the order they came`() {
        val store = started()
        val answers = (1..200).map { device("v$it") }
        val next = Any()
        var given = 0
        // Whichever thread carries it, the last value the store took is the one on the disk.
        List(4) {
            thread {
                while (true) {
                    val cookie = synchronized(next) { answers.getOrNull(given++) } ?: break
                    store.saveFromResponse(sso, listOf(cookie))
                }
            }
        }.forEach { it.join(10_000) }

        assertEquals(store.sent(), started().sent())
    }

    @Test
    fun `nothing the store says of itself holds the value`() {
        val store = started()
        store.saveFromResponse(sso, listOf(device("very-secret")))

        assertFalse("very-secret" in store.toString())
    }

    private companion object {
        const val NAME = "__Host-sso_device"
        const val YEAR_S = 365L * 24 * 3600
        val NOW = System.currentTimeMillis()
        val FAR = NOW + YEAR_S * 1000
    }
}
