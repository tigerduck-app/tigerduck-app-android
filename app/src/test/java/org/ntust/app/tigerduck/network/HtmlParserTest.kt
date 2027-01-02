package org.ntust.app.tigerduck.network

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

class HtmlParserTest {

    // -------------------------------------------------------------------------
    // isSSOLoginPage
    // -------------------------------------------------------------------------

    @Test
    fun `isSSOLoginPage returns true for ssoam2 host with id loginForm`() {
        val html = """<html><body><form id="loginForm"></form></body></html>"""
        val url = "https://ssoam2.ntust.edu.tw/login".toHttpUrl()
        assertTrue(HtmlParser.isSSOLoginPage(html, url))
    }

    @Test
    fun `isSSOLoginPage returns true for ssoam2 host with Username and Password fields`() {
        val html = """<input name="Username"><input name="Password">"""
        val url = "https://ssoam2.ntust.edu.tw/auth".toHttpUrl()
        assertTrue(HtmlParser.isSSOLoginPage(html, url))
    }

    @Test
    fun `isSSOLoginPage returns false when host is not ssoam2`() {
        val html = """<form id="loginForm"><input name="Username"><input name="Password"></form>"""
        val url = "https://portal.ntust.edu.tw/login".toHttpUrl()
        assertFalse(HtmlParser.isSSOLoginPage(html, url))
    }

    @Test
    fun `isSSOLoginPage returns false when host matches but no login markers present`() {
        val html = """<html><body><p>Welcome</p></body></html>"""
        val url = "https://ssoam2.ntust.edu.tw/dashboard".toHttpUrl()
        assertFalse(HtmlParser.isSSOLoginPage(html, url))
    }

    @Test
    fun `isSSOLoginPage returns false for empty html on ssoam2 host`() {
        val url = "https://ssoam2.ntust.edu.tw/".toHttpUrl()
        assertFalse(HtmlParser.isSSOLoginPage("", url))
    }

    @Test
    fun `isSSOLoginPage also recognizes the ssoam host without the trailing 2`() {
        // Some services' redirect chain lands on ssoam.ntust.edu.tw rather than ssoam2 — both
        // are NTUST's same SSO front door, and missing this one silently skipped credential
        // submission (and, in the WebView, auto-fill) for whichever service used it.
        val html = """<form id="loginForm"><input name="Username"><input name="Password"></form>"""
        val url = "https://ssoam.ntust.edu.tw/login".toHttpUrl()
        assertTrue(HtmlParser.isSSOLoginPage(html, url))
    }

    @Test
    fun `isSsoHost matches both known SSO hostnames and nothing else`() {
        assertTrue(HtmlParser.isSsoHost("ssoam.ntust.edu.tw"))
        assertTrue(HtmlParser.isSsoHost("ssoam2.ntust.edu.tw"))
        assertFalse(HtmlParser.isSsoHost("portal.ntust.edu.tw"))
        assertFalse(HtmlParser.isSsoHost("evil-ssoam2.ntust.edu.tw.attacker.example"))
    }

    // -------------------------------------------------------------------------
    // findFormById
    // -------------------------------------------------------------------------

    @Test
    fun `findFormById extracts action and inputs from well-formed form`() {
        val html = """
            <form id="loginForm" action="/auth/submit">
              <input name="Username" value="user1">
              <input name="Password" value="secret">
            </form>
        """.trimIndent()
        val form = HtmlParser.findFormById(html, "loginForm")
        assertNotNull(form)
        assertEquals("/auth/submit", form!!.action)
        assertEquals(2, form.inputs.size)
        assertEquals("user1", form.inputs.first { it.first == "Username" }.second)
        assertEquals("secret", form.inputs.first { it.first == "Password" }.second)
    }

    @Test
    fun `a value is decoded once, and a character that does not exist is left as written`() {
        val html = """<form id="loginForm" action="/a?x=1&amp;y=&amp;lt;"><input name="n" value="&#39;&#9999999;"></form>"""
        val form = HtmlParser.findFormById(html, "loginForm")!!
        assertEquals("/a?x=1&y=&lt;", form.action)
        assertEquals("'&#9999999;", form.inputs.single().second)
    }

    @Test
    fun `findFormById returns null when id not found`() {
        val html = """<form id="otherForm" action="/nowhere"></form>"""
        assertNull(HtmlParser.findFormById(html, "loginForm"))
    }

    @Test
    fun `findFormById returns null for empty html`() {
        assertNull(HtmlParser.findFormById("", "loginForm"))
    }

    @Test
    fun `findFormById with action in single quotes extracts action correctly`() {
        // Regression test: extractAttribute must handle single-quoted action attribute.
        // Before the fix, a single-quoted action returned null and the SSO bridge
        // would silently skip the form.
        val html = """<form id='loginForm' action='/sso/submit'><input name="tok" value="abc"></form>"""
        val form = HtmlParser.findFormById(html, "loginForm")
        assertNotNull(form)
        assertEquals("/sso/submit", form!!.action)
    }

    @Test
    fun `findFormById id in single quotes is still found via double-quote pattern`() {
        // id attribute itself still uses double quotes — the form tag regex requires id="..."
        val html = """<form id="myForm" action='/path/to/action'><input name="x" value="1"></form>"""
        val form = HtmlParser.findFormById(html, "myForm")
        assertNotNull(form)
        assertEquals("/path/to/action", form!!.action)
        assertEquals("1", form.inputs.first { it.first == "x" }.second)
    }

    // -------------------------------------------------------------------------
    // findOIDCBridgeForm — OIDC code+state+iss
    // -------------------------------------------------------------------------

    @Test
    fun `findOIDCBridgeForm returns form for code, state, iss hidden inputs`() {
        val html = """
            <form action="https://service.ntust.edu.tw/oidc/cb">
              <input name="code" value="authcode">
              <input name="state" value="statevalue">
              <input name="iss" value="https://ssoam2.ntust.edu.tw">
            </form>
        """.trimIndent()
        val form = HtmlParser.findOIDCBridgeForm(html)
        assertNotNull(form)
        assertEquals("https://service.ntust.edu.tw/oidc/cb", form!!.action)
    }

    // -------------------------------------------------------------------------
    // findOIDCBridgeForm — SAMLResponse
    // -------------------------------------------------------------------------

    @Test
    fun `findOIDCBridgeForm returns form for SAMLResponse input`() {
        val html = """
            <form action="https://sp.ntust.edu.tw/saml/acs">
              <input name="SAMLResponse" value="base64data">
              <input name="RelayState" value="relayval">
            </form>
        """.trimIndent()
        val form = HtmlParser.findOIDCBridgeForm(html)
        assertNotNull(form)
        assertEquals("https://sp.ntust.edu.tw/saml/acs", form!!.action)
    }

    // -------------------------------------------------------------------------
    // findOIDCBridgeForm — skips Username/Password forms
    // -------------------------------------------------------------------------

    @Test
    fun `findOIDCBridgeForm returns null when only Username and Password inputs present`() {
        val html = """
            <form action="https://ssoam2.ntust.edu.tw/auth">
              <input name="Username" value="">
              <input name="Password" value="">
            </form>
        """.trimIndent()
        assertNull(HtmlParser.findOIDCBridgeForm(html))
    }

    // -------------------------------------------------------------------------
    // findOIDCBridgeForm — skips logout actions
    // -------------------------------------------------------------------------

    @Test
    fun `findOIDCBridgeForm skips form whose action contains logout`() {
        val html = """
            <form action="/logout?next=home">
              <input name="SAMLResponse" value="base64data">
            </form>
        """.trimIndent()
        assertNull(HtmlParser.findOIDCBridgeForm(html))
    }

    // -------------------------------------------------------------------------
    // findOIDCBridgeForm — skips forms with empty action
    // -------------------------------------------------------------------------

    @Test
    fun `findOIDCBridgeForm skips form with empty action`() {
        val html = """
            <form action="">
              <input name="code" value="abc">
              <input name="state" value="xyz">
              <input name="iss" value="https://ssoam2.ntust.edu.tw">
            </form>
        """.trimIndent()
        assertNull(HtmlParser.findOIDCBridgeForm(html))
    }

    // -------------------------------------------------------------------------
    // findOIDCBridgeForm — returns null for empty html
    // -------------------------------------------------------------------------

    @Test
    fun `findOIDCBridgeForm returns null for html with no forms`() {
        assertNull(HtmlParser.findOIDCBridgeForm("<html><body><p>no forms here</p></body></html>"))
    }

    // -------------------------------------------------------------------------
    // findOIDCBridgeForm — id_token and wresult variants
    // -------------------------------------------------------------------------

    @Test
    fun `findOIDCBridgeForm returns form for id_token input`() {
        val html = """
            <form action="https://service.ntust.edu.tw/oidc/token">
              <input name="id_token" value="jwt.payload.sig">
            </form>
        """.trimIndent()
        val form = HtmlParser.findOIDCBridgeForm(html)
        assertNotNull(form)
    }

    @Test
    fun `findOIDCBridgeForm returns form for wresult input`() {
        val html = """
            <form action="https://service.ntust.edu.tw/wsfed/cb">
              <input name="wresult" value="wsfedtoken">
              <input name="wctx" value="ctx">
            </form>
        """.trimIndent()
        val form = HtmlParser.findOIDCBridgeForm(html)
        assertNotNull(form)
    }

    // -------------------------------------------------------------------------
    // extractInputFields — double-quoted attributes
    // -------------------------------------------------------------------------

    @Test
    fun `extractInputFields extracts name and value from double-quoted attributes`() {
        val html = """<input name="user" value="alice"><input name="role" value="admin">"""
        val fields = HtmlParser.extractInputFields(html)
        assertEquals(2, fields.size)
        assertEquals("alice", fields.first { it.first == "user" }.second)
        assertEquals("admin", fields.first { it.first == "role" }.second)
    }

    // -------------------------------------------------------------------------
    // extractInputFields — single-quoted attributes
    // -------------------------------------------------------------------------

    @Test
    fun `extractInputFields extracts name and value from single-quoted attributes`() {
        val html = """<input name='token' value='xyz123'>"""
        val fields = HtmlParser.extractInputFields(html)
        assertEquals(1, fields.size)
        assertEquals("token", fields[0].first)
        assertEquals("xyz123", fields[0].second)
    }

    // -------------------------------------------------------------------------
    // extractInputFields — input without name is skipped
    // -------------------------------------------------------------------------

    @Test
    fun `extractInputFields skips input tags without a name attribute`() {
        val html = """<input value="ignored"><input name="kept" value="yes">"""
        val fields = HtmlParser.extractInputFields(html)
        assertEquals(1, fields.size)
        assertEquals("kept", fields[0].first)
    }

    // -------------------------------------------------------------------------
    // extractInputFields — input with empty name is skipped
    // -------------------------------------------------------------------------

    @Test
    fun `extractInputFields skips input tags with empty name`() {
        val html = """<input name="" value="nope"><input name="valid" value="ok">"""
        val fields = HtmlParser.extractInputFields(html)
        assertEquals(1, fields.size)
        assertEquals("valid", fields[0].first)
    }

    // -------------------------------------------------------------------------
    // extractInputFields — missing value defaults to empty string
    // -------------------------------------------------------------------------

    @Test
    fun `extractInputFields defaults value to empty string when value attribute absent`() {
        val html = """<input name="novalue">"""
        val fields = HtmlParser.extractInputFields(html)
        assertEquals(1, fields.size)
        assertEquals("novalue", fields[0].first)
        assertEquals("", fields[0].second)
    }

    // -------------------------------------------------------------------------
    // decodeHtmlEntities (tested through extractInputFields results)
    // -------------------------------------------------------------------------

    @Test
    fun `decodeHtmlEntities via input value decodes amp entity`() {
        val html = """<input name="q" value="a&amp;b">"""
        val fields = HtmlParser.extractInputFields(html)
        assertEquals("a&b", fields[0].second)
    }

    @Test
    fun `decodeHtmlEntities via input value decodes numeric 39 entity to apostrophe`() {
        val html = """<input name="q" value="it&#39;s">"""
        val fields = HtmlParser.extractInputFields(html)
        assertEquals("it's", fields[0].second)
    }

    @Test
    fun `decodeHtmlEntities via input value decodes decimal numeric entity 65 to A`() {
        val html = """<input name="q" value="&#65;BC">"""
        val fields = HtmlParser.extractInputFields(html)
        assertEquals("ABC", fields[0].second)
    }

    @Test
    fun `decodeHtmlEntities via input value decodes hex numeric entity x41 to A`() {
        val html = """<input name="q" value="&#x41;BC">"""
        val fields = HtmlParser.extractInputFields(html)
        assertEquals("ABC", fields[0].second)
    }

    @Test
    fun `decodeHtmlEntities via input value decodes lt and gt entities`() {
        val html = """<input name="q" value="&lt;tag&gt;">"""
        val fields = HtmlParser.extractInputFields(html)
        assertEquals("<tag>", fields[0].second)
    }

    @Test
    fun `decodeHtmlEntities via input value decodes quot entity to double quote`() {
        val html = """<input name="q" value="say &quot;hello&quot;">"""
        val fields = HtmlParser.extractInputFields(html)
        assertEquals("""say "hello"""", fields[0].second)
    }

    @Test
    fun `decodeHtmlEntities via form action decodes amp entity in double-quoted action`() {
        val html = """<form id="myForm" action="/redirect?a=1&amp;b=2"><input name="x" value="y"></form>"""
        val form = HtmlParser.findFormById(html, "myForm")
        assertNotNull(form)
        assertEquals("/redirect?a=1&b=2", form!!.action)
    }

    @Test
    fun `decodeHtmlEntities via form action decodes amp entity in single-quoted action`() {
        // Regression: single-quoted action must also have entities decoded.
        val html = """<form id="myForm" action='/redirect?a=1&amp;b=2'><input name="x" value="y"></form>"""
        val form = HtmlParser.findFormById(html, "myForm")
        assertNotNull(form)
        assertEquals("/redirect?a=1&b=2", form!!.action)
    }

    // -------------------------------------------------------------------------
    // loginErrorMessage (hand-made pages)
    // -------------------------------------------------------------------------

    @Test
    fun `loginErrorMessage reads a message wrapped in nested markup`() {
        val html = """
            <span class="text-danger field-validation-error" data-valmsg-for="Password">
              <span id="Password-error">Wrong <b>account</b> or <em>password</em></span>
            </span>
        """.trimIndent()
        assertEquals("Wrong account or password", HtmlParser.loginErrorMessage(html))
    }

    @Test
    fun `loginErrorMessage reads every item of a validation summary`() {
        val html = """
            <div class="validation-summary-errors" data-valmsg-summary="true">
              <ul><li>Account locked</li><li>Try again in 15 minutes</li></ul>
            </div>
        """.trimIndent()
        assertEquals("Account locked Try again in 15 minutes", HtmlParser.loginErrorMessage(html))
    }

    @Test
    fun `loginErrorMessage takes nothing from a self-closing input that carries the class`() {
        val html = """
            <form id="loginForm">
              <input class="form-control text-danger" name="Username" />
              <label for="Password">Password</label>
              <input type="password" name="Password" />
            </form>
        """.trimIndent()
        assertNull(HtmlParser.loginErrorMessage(html))
    }

    @Test
    fun `loginErrorMessage skips an empty error element for one that has words`() {
        val html = """
            <span class="field-validation-error"></span>
            <div class="alert-danger">Captcha required &amp; account locked</div>
        """.trimIndent()
        assertEquals("Captcha required & account locked", HtmlParser.loginErrorMessage(html))
    }

    @Test
    fun `loginErrorMessage keeps a runaway message to a line or two`() {
        val html = """<div class="alert-danger">${"word ".repeat(200)}</div>"""
        val message = HtmlParser.loginErrorMessage(html)!!
        assertTrue(message.length <= 200)
        assertTrue(message.startsWith("word word"))
    }

    @Test
    fun `loginErrorMessage is null without any error element`() {
        assertNull(HtmlParser.loginErrorMessage("""<form id="loginForm"><input name="Username"/></form>"""))
    }

    // -------------------------------------------------------------------------
    // The school's wrong-password page (tigerduck-app-android#928)
    // -------------------------------------------------------------------------

    private fun page(name: String) =
        requireNotNull(javaClass.getResource("/sso/$name")) { "missing fixture sso/$name" }.readText()

    @Test
    fun `the school's wrong-password page gives its one line, which names a wrong password`() {
        val message = HtmlParser.loginErrorMessage(page("ssoam2_wrong_password.html"))

        assertEquals(WRONG_PASSWORD_LINE, message)
        assertTrue(HtmlParser.namesWrongPassword(message))
    }

    @Test
    fun `the sign-in page with no message names no wrong password, though its labels say password`() {
        val html = page("ssoam2_wrong_password.html").replace(WRONG_PASSWORD_LINE, "")

        assertNull(HtmlParser.loginErrorMessage(html))
        assertFalse(HtmlParser.namesWrongPassword(HtmlParser.loginErrorMessage(html)))
    }

    @Test
    fun `an error element ahead of the form does not hide the wrong-password line`() {
        val html = page("ssoam2_wrong_password.html")
            .replace("<div class=\"container\">", "<div class=\"container\"><div class=\"alert-danger\">系統公告 System notice</div>")

        assertEquals(WRONG_PASSWORD_LINE, HtmlParser.loginErrorMessage(html))
    }

    @Test
    fun `the school's wrong-password message counts in either language, any case`() {
        assertTrue(HtmlParser.namesWrongPassword(WRONG_PASSWORD_LINE))
        assertTrue(HtmlParser.namesWrongPassword("帳號或密碼輸入錯誤。"))
        assertTrue(HtmlParser.namesWrongPassword("The username or password is incorrect."))
        assertTrue(HtmlParser.namesWrongPassword("THE USERNAME OR PASSWORD IS INCORRECT"))
    }

    @Test
    fun `a message that only mentions the password, a lock, or none at all is no wrong password`() {
        assertFalse(HtmlParser.namesWrongPassword("請先完成驗證碼再輸入密碼"))
        assertFalse(HtmlParser.namesWrongPassword("Please complete the captcha before submitting your password"))
        assertFalse(HtmlParser.namesWrongPassword("帳號已鎖定，請 15 分鐘後再試"))
        assertFalse(HtmlParser.namesWrongPassword("密碼"))
        assertFalse(HtmlParser.namesWrongPassword("Wrong account or password"))
        assertFalse(HtmlParser.namesWrongPassword(""))
        assertFalse(HtmlParser.namesWrongPassword(null))
    }

    private companion object {
        const val WRONG_PASSWORD_LINE = SsoFixtures.WRONG_PASSWORD_LINE
    }
}
