package org.ntust.app.tigerduck.demo

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import org.ntust.app.tigerduck.auth.session.Account
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The demo account's side of pen pals, the one place pen-pal code asks whether a sign-in is the
 * demo's (iOS DemoAccount.swift and `signIn.isDemo`). The demo's pen pal lives on this device
 * alone: its edits are never marked unsent, and no request of the demo's goes to the backend.
 */
@Singleton
class DemoPenPals internal constructor(
    /** Whether the school session is the demo's now ([org.ntust.app.tigerduck.auth.session.AccountSession.isDemo]). */
    private val demoNow: () -> Boolean = { false },
    /** Each of the school account's sign-ins and sign-outs. */
    schoolEvents: Flow<Unit> = emptyFlow(),
) {
    @Inject constructor(sessions: AccountSessions) : this(
        demoNow = { sessions.school.isDemo },
        schoolEvents = sessions.events.filter { it.account == Account.SCHOOL }.map { },
    )

    /** Whether [signIn] is the demo account's, whose pen pals the backend never sees. */
    fun covers(signIn: SignIn): Boolean = signIn.isDemo

    /** Whether the demo account is signed in now. */
    fun isSignedIn(): Boolean = demoNow()

    /** Each moment the demo may have come or gone: the school account's every sign-in and sign-out. */
    val changes: Flow<Unit> = schoolEvents
}
