package org.ntust.app.tigerduck.mail.imap

import jakarta.mail.Session
import jakarta.mail.URLName
import org.eclipse.angus.mail.iap.Response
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
    override val logins = MailLogins()

    constructor(config: MailServerConfig) : this(MailServerConfigSource { config })

    override fun open(credentials: MailCredentials): MailSession = open(credentials) { true }

    override fun open(credentials: MailCredentials, stillWanted: () -> Boolean): MailSession {
        val config = configs.current()
        val session = Session.getInstance(MailProperties.imap(config, tls))
        val protocol = MailProperties.imapProtocol(config)
        val store = AskingStore(
            session, URLName(protocol, null, -1, null, null, null), protocol,
            ssl = config.imap.security == MailTransportSecurity.IMPLICIT_TLS, stillWanted, logins,
        )
        try {
            RequestStop.check()
            store.connect(config.imap.host, config.imap.port, credentials.loginName, credentials.password)
            store.opened()
        } catch (e: Exception) {
            val _ = runCatching { store.close() }
            throw MailErrors.classifyLogin(e)
        }
        return AngusMailSession(store, session, store)
    }
}

/** The logins of an [AngusMailSession]'s store, which can open further connections, each logging in too. */
internal interface StoreLogins {
    /** How many went out, each with the password. */
    val sent: Int

    /** See [MailSession.forMarksAlone]. */
    var forMarksAlone: Boolean

    /** See [MailSession.lostLogin]. */
    val lostLogin: Boolean
}

/** For a session made without a factory, as a test's. */
internal class NoStoreLogins : StoreLogins {
    override val sent = 1
    override var forMarksAlone = false
    override val lostLogin = false
}

/** Angus's IMAP store, as [Session.getStore] would make it for [protocol], asking before its first login. */
private class AskingStore(
    session: Session,
    url: URLName,
    protocol: String,
    ssl: Boolean,
    stillWanted: () -> Boolean,
    private val outcomes: MailLogins,
) : IMAPStore(session, url, protocol, ssl), StoreLogins {
    // Another connection of the store's, opened later, serves another request than the one that asked.
    @Volatile
    private var stillWanted: (() -> Boolean)? = stillWanted

    private val loginsSent = AtomicInteger()
    override val sent: Int get() = loginsSent.get()

    @Volatile
    override var forMarksAlone = false

    // A login of this store's went unanswered. It sends no other, whichever command asks: as iOS's
    // client, which forgets the password with it.
    @Volatile
    override var lostLogin = false
        private set

    fun opened() {
        stillWanted = null
    }

    /**
     * Every connection's, so each login's own answer is read, before Angus words what it became: of
     * a further connection it says only that it could not be made.
     */
    override fun newIMAPProtocol(host: String, port: Int): IMAPProtocol =
        object : IMAPProtocol(name, host, port, session.properties, isSSL, logger) {
            override fun handleLoginResult(r: Response) {
                when {
                    r.isOK -> outcomes.accepted()
                    // A refusal answers the first login. A further one's reaches nobody, so it is lost too.
                    r.isBYE || stillWanted == null -> {
                        lostLogin = true
                        outcomes.lost()
                    }
                }
                super.handleLoginResult(r)
            }
        }

    override fun preLogin(p: IMAPProtocol) {
        val asked = stillWanted ?: { true }
        val refusal = try {
            RequestStop.check()
            if (lostLogin || forMarksAlone && outcomes.lastWentUnanswered) {
                MailError.LoginUnanswered()
            } else if (asked()) {
                loginsSent.incrementAndGet()
                return
            } else {
                MailError.Abandoned()
            }
        } catch (e: Exception) {
            e
        }
        // Angus closes the connection only for its own exceptions.
        p.disconnect()
        throw refusal
    }
}
