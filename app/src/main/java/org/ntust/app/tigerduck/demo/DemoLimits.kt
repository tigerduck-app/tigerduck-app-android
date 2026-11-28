package org.ntust.app.tigerduck.demo

import org.ntust.app.tigerduck.shared.account.SignIn

/** What the demo account does not offer, answered among the demo's own files. */
object DemoLimits {
    /**
     * Whether [signIn] may approve a TigerDuck Web sign-in. The demo's may not: it has no TigerSync
     * account to sign a browser in to, and its requests never leave the phone.
     */
    fun approvesWebSignIns(signIn: SignIn): Boolean = !signIn.isDemo
}
