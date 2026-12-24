package org.ntust.app.tigerduck.mail.imap

import jakarta.mail.Session
import jakarta.mail.URLName
import org.eclipse.angus.mail.imap.IMAPStore
import org.eclipse.angus.mail.imap.protocol.IMAPProtocol
import org.ntust.app.tigerduck.mail.MailCredentials
import org.ntust.app.tigerduck.mail.MailError
import org.ntust.app.tigerduck.mail.MailErrors
import org.ntust.app.tigerduck.mail.MailProperties
import org.ntust.app.tigerduck.mail.MailServerConfig
import org.ntust.app.tigerduck.mail.MailServerConfigSource
import org.ntust.app.tigerduck.mail.MailTransportSecurity
import org.ntust.app.tigerduck.shared.RequestStop
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLSocketFactory

class AngusMailSessionFactory(
    private val configs: MailServerConfigSource,
    /** The app's TLS; see [MailProperties]. */
    private val tls: SSLSocketFactory? = null,
) : MailSessionFactory {
    constructor(config: MailServerConfig) : this(MailServerConfigSource { config })

    override fun open(credentials: MailCredentials): MailSession = open(credentials) { true }

    override fun open(credentials: MailCredentials, stillWanted: () -> Boolean): MailSession {
        val config = configs.current()
        val session = Session.getInstance(MailProperties.imap(config, tls))
        val protocol = MailProperties.imapProtocol(config)
        val store = AskingStore(
            session, URLName(protocol, null, -1, null, null, null), protocol,
            ssl = config.imap.security == MailTransportSecurity.IMPLICIT_TLS, stillWanted,
        )
        try {
            RequestStop.check()
            store.connect(config.imap.host, config.imap.port, credentials.loginName, credentials.password)
            store.opened()
        } catch (e: Exception) {
            val _ = runCatching { store.close() }
            throw MailErrors.classifyLogin(e)
        }
        return AngusMailSession(store, session, store.logins::get)
    }
}

/** Angus's IMAP store, as [Session.getStore] would make it for [protocol], asking before its first login. */
private class AskingStore(
    session: Session,
    url: URLName,
    protocol: String,
    ssl: Boolean,
    stillWanted: () -> Boolean,
) : IMAPStore(session, url, protocol, ssl) {
    // Another connection of the store's, opened later, serves another request than the one that asked.
    @Volatile
    private var stillWanted: (() -> Boolean)? = stillWanted

    /** The logins let through, the later connections' included: each sends the password. */
    val logins = AtomicInteger()

    fun opened() {
        stillWanted = null
    }

    override fun preLogin(p: IMAPProtocol) {
        val asked = stillWanted ?: { true }
        val refusal = try {
            RequestStop.check()
            if (asked()) {
                logins.incrementAndGet()
                return
            }
            MailError.Abandoned()
        } catch (e: Exception) {
            e
        }
        // Angus closes the connection only for its own exceptions.
        p.disconnect()
        throw refusal
    }
}
