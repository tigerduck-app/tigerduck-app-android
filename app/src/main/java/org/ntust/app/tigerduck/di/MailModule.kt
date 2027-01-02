package org.ntust.app.tigerduck.di

import android.content.Context
import dagger.Binds
import dagger.Lazy
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.auth.AuthService
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.data.preferences.MailTextSizePreference
import org.ntust.app.tigerduck.debug.DemoModeInterceptor
import org.ntust.app.tigerduck.mail.AssetsMailDemoGate
import org.ntust.app.tigerduck.mail.MailBodyImages
import org.ntust.app.tigerduck.mail.MailConnectionProbe
import org.ntust.app.tigerduck.mail.MailDemoGate
import org.ntust.app.tigerduck.mail.MailDevServerStore
import org.ntust.app.tigerduck.mail.MailRepository
import org.ntust.app.tigerduck.mail.MailServerConfigSource
import org.ntust.app.tigerduck.mail.MailSite
import org.ntust.app.tigerduck.mail.SchoolMailRepository
import org.ntust.app.tigerduck.mail.SharedPrefsMailDevServerStore
import org.ntust.app.tigerduck.mail.SocketMailConnectionProbe
import org.ntust.app.tigerduck.mail.compose.MessageBuilder
import org.ntust.app.tigerduck.mail.imap.AngusMailSessionFactory
import org.ntust.app.tigerduck.mail.imap.MailSessionFactory
import org.ntust.app.tigerduck.mail.index.MailIndexScheduler
import org.ntust.app.tigerduck.mail.index.MailSearchIndex
import org.ntust.app.tigerduck.mail.index.SqliteMailSearchIndex
import org.ntust.app.tigerduck.mail.index.WorkManagerMailIndexScheduler
import org.ntust.app.tigerduck.mail.notify.AndroidMailNotifier
import org.ntust.app.tigerduck.mail.notify.MailNotifier
import org.ntust.app.tigerduck.mail.smtp.AngusMailTransport
import org.ntust.app.tigerduck.mail.smtp.MailSender
import org.ntust.app.tigerduck.mail.smtp.MailTransport
import org.ntust.app.tigerduck.mail.store.HeldSendStore
import org.ntust.app.tigerduck.mail.store.MailCache
import org.ntust.app.tigerduck.mail.store.MailCredentialStore
import org.ntust.app.tigerduck.mail.store.MailStateStore
import org.ntust.app.tigerduck.mail.store.SharedPrefsMailStateStore
import org.ntust.app.tigerduck.mail.sync.ExactAlarmAccess
import org.ntust.app.tigerduck.mail.sync.MailAlarmScheduler
import org.ntust.app.tigerduck.mail.sync.MailBackgroundScheduler
import org.ntust.app.tigerduck.mail.sync.MailClock
import org.ntust.app.tigerduck.mail.sync.PendingSeenScheduler
import org.ntust.app.tigerduck.mail.sync.WorkManagerPendingSeenScheduler
import org.ntust.app.tigerduck.shared.tls.PinnedTls
import org.ntust.app.tigerduck.ui.screen.mail.ContentResolverAttachmentReader
import org.ntust.app.tigerduck.ui.screen.mail.DocumentScannerBuild
import org.ntust.app.tigerduck.ui.screen.mail.NtustAccountSource
import org.ntust.app.tigerduck.ui.screen.mail.PickedAttachmentReader
import java.io.File
import javax.inject.Qualifier
import javax.inject.Singleton

/** The mail account's [AccountSession], one of the three [AccountSessions] holds. */
@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class MailAccountSession

@Module
@InstallIn(SingletonComponent::class)
object MailModule {
    /**
     * `BuildConfig.DEBUG` is a compile-time constant, so a release build's connections never
     * get the preferences-backed store. `DeveloperValues` alone makes one there, to clear it.
     */
    @Provides
    @Singleton
    fun devServerStore(@ApplicationContext context: Context): MailDevServerStore =
        if (BuildConfig.DEBUG) SharedPrefsMailDevServerStore(context) else MailDevServerStore.None

    /**
     * Developer -> Email's "Test connection", guarded the same way and for the same reason:
     * the probe is built only in a debug build, so its staged diagnosis -- and every string
     * naming a stage, a verdict or an exception -- is dropped from a release APK along with
     * the class, rather than sitting in it behind a branch.
     */
    @Provides
    @Singleton
    fun connectionProbe(credentials: MailCredentialStore, site: MailSite, tls: PinnedTls): MailConnectionProbe =
        if (BuildConfig.DEBUG) SocketMailConnectionProbe(credentials, site, tls.socketFactory) else MailConnectionProbe.Unavailable

    /**
     * Resolved per connection rather than provided as a value: [MailSite] can answer
     * differently after the debug override changes, and both consumers below are singletons.
     * A release build has nothing that could answer anything but `MailServerConfig.NTUST`.
     */
    @Provides
    @Singleton
    fun serverConfigs(site: MailSite): MailServerConfigSource = MailServerConfigSource { site.config() }

    @Provides
    @Singleton
    fun sessionFactory(configs: MailServerConfigSource, tls: PinnedTls): MailSessionFactory =
        AngusMailSessionFactory(configs, tls.socketFactory)

    @Provides
    @Singleton
    fun transport(configs: MailServerConfigSource, tls: PinnedTls): MailTransport =
        AngusMailTransport(configs, tls.socketFactory)

    @Provides
    @Singleton
    @MailAccountSession
    fun accountSession(sessions: AccountSessions): AccountSession = sessions.mail

    @Provides
    @Singleton
    fun messageBuilder(): MessageBuilder = MessageBuilder()

    @Provides
    @Singleton
    fun sender(builder: MessageBuilder, transport: MailTransport): MailSender =
        MailSender(builder, transport)

    @Provides
    @Singleton
    fun cache(@ApplicationContext context: Context): MailCache =
        MailCache(File(context.cacheDir, "mail"), scansDir = DocumentScannerBuild.scansDir(context))

    /** A tapped image of a mail's body, a remote one fetched on a client of its own ([MailBodyImages.client]). */
    @Provides
    @Singleton
    fun bodyImages(tls: PinnedTls, demoMode: DemoModeInterceptor, cache: MailCache, @IoDispatcher io: CoroutineDispatcher): MailBodyImages =
        MailBodyImages(MailBodyImages.client(tls, demoMode), cache, io)

    /** School Mail's text size, one for every mail, which [AppPreferences] keeps. */
    @Provides
    fun textSize(prefs: AppPreferences): MailTextSizePreference = prefs.mailTextSize

    // Not the cache directory, which the system may empty to free space: a held mail must stay
    // until it is sent or taken back. No backup copies this one.
    @Provides
    @Singleton
    fun heldSends(@ApplicationContext context: Context): HeldSendStore = HeldSendStore(File(context.noBackupFilesDir, "mail_held_sends"))

    @Provides
    @Singleton
    fun state(@ApplicationContext context: Context): MailStateStore = SharedPrefsMailStateStore(context)

    @Provides
    @Singleton
    fun searchIndex(@ApplicationContext context: Context): MailSearchIndex = SqliteMailSearchIndex(context)

    @Provides
    fun clock(): MailClock = MailClock { System.currentTimeMillis() }

    /**
     * The stored NTUST account, for the School Mail sign-in prefill and nothing else.
     *
     * Read through [AuthService] -- the accessor the rest of the app uses -- rather than out
     * of [CredentialManager] directly, and narrowed to the two values the sign-in may see.
     * [Lazy] because a mail screen can be the first thing opened, and asking what the stored
     * ID is should not be what builds the whole auth graph.
     */
    @Provides
    @Singleton
    fun ntustAccount(auth: Lazy<AuthService>): NtustAccountSource = object : NtustAccountSource {
        override val studentId: String? get() = auth.get().storedStudentId
        override val password: String? get() = auth.get().storedPassword
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class MailBindings {
    @Binds
    abstract fun credentials(impl: CredentialManager): MailCredentialStore

    @Binds
    abstract fun repository(impl: MailRepository): SchoolMailRepository

    @Binds
    abstract fun notifier(impl: AndroidMailNotifier): MailNotifier

    @Binds
    abstract fun scheduler(impl: MailAlarmScheduler): MailBackgroundScheduler

    @Binds
    abstract fun indexScheduler(impl: WorkManagerMailIndexScheduler): MailIndexScheduler

    @Binds
    abstract fun seenScheduler(impl: WorkManagerPendingSeenScheduler): PendingSeenScheduler

    @Binds
    abstract fun exactAlarms(impl: MailAlarmScheduler): ExactAlarmAccess

    @Binds
    abstract fun demo(impl: AssetsMailDemoGate): MailDemoGate

    @Binds
    abstract fun pickedAttachmentReader(impl: ContentResolverAttachmentReader): PickedAttachmentReader
}
