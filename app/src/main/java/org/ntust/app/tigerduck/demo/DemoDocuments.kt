package org.ntust.app.tigerduck.demo

import org.ntust.app.tigerduck.shared.account.SignIn

/** Whether [this] is the demo account's, none of whose settings documents leaves the phone. */
internal val SignIn.keepsDocumentsHere: Boolean get() = isDemo
