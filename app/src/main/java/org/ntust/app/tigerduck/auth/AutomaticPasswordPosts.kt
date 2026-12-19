package org.ntust.app.tigerduck.auth

import org.ntust.app.tigerduck.network.MoodleWebserviceError

// The Moodle token harvest's automatic posts of the stored school password, each under the
// latch's lock and its wait (StoredPasswordLatch.postAutomatically).

/**
 * How a Moodle token harvest posts the password to NTUST's SSO: [post] runs `send`, which posts it
 * and reads SSO's answer, throwing its refusal as [MoodleWebserviceError.SsoLoginRejected].
 */
internal interface PasswordPosting {
    suspend fun <T> post(send: suspend () -> T): T

    /** For credentials the user just typed: posted as they are, whatever the count holds. */
    object Typed : PasswordPosting {
        override suspend fun <T> post(send: suspend () -> T): T = send()
    }
}

/**
 * Runs [harvest], a Moodle token harvest the user did not start, which posts the stored
 * [password] to NTUST's SSO with the [PasswordPosting] it is handed: not at all while a refusal's
 * wait holds, counting a refusal of the password it posted, as
 * [MoodleWebserviceError.SignInNotAccepted] where SSO did not say the password is wrong, and
 * ending the count when SSO takes it. That posting takes [StoredPasswordLatch.automaticPosts] and checks the count again right
 * before the password goes out ([postAutomatically]), so a refusal another sign-in counted
 * meanwhile stops it too. A harvest that gets its token from a live session posts nothing and
 * leaves the count. The harvest a sign-in the user makes posts with [PasswordPosting.Typed].
 */
internal suspend fun <T> StoredPasswordLatch.guardAutomaticHarvest(
    studentId: String,
    password: String,
    harvest: suspend (posting: PasswordPosting) -> T,
): T {
    if (postMustWait()) throw MoodleWebserviceError.storedPasswordWait(rejection.value)
    val before = generation
    val latch = this
    // Once the password has gone out, the rest of the harvest's failures are final too (#882).
    var posted = false
    return failingAfterPost(posted = { posted }) { harvest(object : PasswordPosting {
        override suspend fun <R> post(send: suspend () -> R): R =
            latch.postAutomatically(
                generation = before,
                studentId = studentId,
                password = password,
                refused = MoodleWebserviceError::storedPasswordWait,
                // As a harvest that finds the account signed out once it has the token.
                stale = { MoodleWebserviceError.MissingStoredCredentials() },
            ) {
                posted = true
                try {
                    send().also { latch.markAccepted(before, studentId, password) }
                } catch (e: MoodleWebserviceError.SsoLoginRejected) {
                    val failure = PostFailure.refusal(e.reason).also { latch.markFailed(before, studentId, password, it) }
                    throw if (failure is PostFailure.WrongPassword) e else MoodleWebserviceError.SignInNotAccepted(e.reason)
                }
            }
    }) }
}
