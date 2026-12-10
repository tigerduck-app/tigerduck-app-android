package org.ntust.app.tigerduck.demo

import org.ntust.app.tigerduck.shared.account.SignIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The demo account's side of pen pals, the one place pen-pal code asks whether a sign-in is the
 * demo's (iOS DemoAccount.swift and `signIn.isDemo`). The demo's pen pal lives on this device
 * alone: its edits are never marked unsent, and no request of the demo's goes to the backend.
 */
@Singleton
class DemoPenPals @Inject constructor() {
    /** Whether [signIn] is the demo account's, whose pen pals the backend never sees. */
    fun covers(signIn: SignIn): Boolean = signIn.isDemo
}
