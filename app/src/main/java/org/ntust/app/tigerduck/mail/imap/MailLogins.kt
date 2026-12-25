package org.ntust.app.tigerduck.mail.imap

/**
 * The logins with the stored password, over every connection of one [MailSessionFactory]: the mail
 * screens', the background check's and a sign-in's. The school may count a login whose answer was
 * lost as a failed one, and enough of those lock the account.
 */
class MailLogins {
    /**
     * Whether the last login that reached the server got no answer. Until one is accepted, the marks
     * that wait open no connection of their own (iOS #1287); a request the student makes still does.
     */
    @Volatile
    var lastWentUnanswered = false
        private set

    fun lost() {
        lastWentUnanswered = true
    }

    fun accepted() {
        lastWentUnanswered = false
    }
}
