package org.ntust.app.tigerduck.network

/**
 * The school's answers to a sign-in, as tests hand them out (tigerduck-app-android#928): its one
 * line for a wrong account or password, and the sign-in page it comes back on.
 */
internal object SsoFixtures {
    /** The `.text-danger` line inside `form#loginForm`, both languages in one. */
    const val WRONG_PASSWORD_LINE = "帳號或密碼輸入錯誤。(The username or password is incorrect.)"

    /** A message the school might show that says nothing of a wrong password. */
    const val CAPTCHA_LINE = "請先完成驗證碼 Please complete the captcha"

    /** The sign-in form as it comes back after a wrong password: `resources/sso/ssoam2_wrong_password.html`. */
    val wrongPasswordPage: String by lazy {
        requireNotNull(SsoFixtures::class.java.getResource("/sso/ssoam2_wrong_password.html")) {
            "missing fixture sso/ssoam2_wrong_password.html"
        }.readText()
    }
}
