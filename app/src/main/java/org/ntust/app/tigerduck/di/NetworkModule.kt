package org.ntust.app.tigerduck.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import org.ntust.app.tigerduck.BuildConfig
import org.ntust.app.tigerduck.auth.AuthTokenManager
import org.ntust.app.tigerduck.auth.session.AccountSession
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.preferences.CredentialManager
import org.ntust.app.tigerduck.debug.DemoModeInterceptor
import org.ntust.app.tigerduck.network.ApiVersionInterceptor
import org.ntust.app.tigerduck.network.AppStateHeaderInterceptor
import org.ntust.app.tigerduck.network.SchoolHostHolds
import org.ntust.app.tigerduck.network.leavesBusySchoolHostsAlone
import org.ntust.app.tigerduck.network.moodle.MoodleSite
import org.ntust.app.tigerduck.network.tls.PinManager
import org.ntust.app.tigerduck.push.DepartingUnregisterWorker
import org.ntust.app.tigerduck.push.OwedUnregister
import org.ntust.app.tigerduck.push.PushIdentity
import org.ntust.app.tigerduck.shared.LibraryService
import org.ntust.app.tigerduck.shared.tls.PinnedTls
import org.ntust.app.tigerduck.shared.tls.pinnedClientBuilder
import org.ntust.app.tigerduck.ui.component.ServerFailureInterceptor
import org.ntust.app.tigerduck.ui.component.ServerKind
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    /**
     * The trust every HTTPS client of the app's uses, the library's and School Mail's among
     * them: the platform's system trust with [PinManager]'s pins on top (TLS pins spec, A9).
     */
    @Provides
    @Singleton
    // A debug build's local Moodle origin goes unverified (MoodleSite.unverifiedOrigin); a release build gives no source at all.
    fun providePinnedTls(pins: PinManager): PinnedTls =
        PinnedTls.forPlatform(pins.state, pins::onMismatch, pins, unverifiedOrigin = if (BuildConfig.DEBUG) MoodleSite::unverifiedOrigin else null)

    /**
     * The [ApiVersionInterceptor] and the [AppStateHeaderInterceptor] sit on the
     * shared client so every call to our backend is seen, whichever service made
     * it. They filter by host, so the NTUST / Moodle / library traffic that
     * shares this client is unaffected.
     */
    @Provides
    @Singleton
    fun provideOkHttpClient(
        prefs: AppPreferences,
        demoMode: DemoModeInterceptor,
        tls: PinnedTls,
    ): OkHttpClient =
        pinnedClientBuilder(tls)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            // First, so a demo session refuses the call before any other
            // interceptor gets to stamp headers on a request that is not
            // going anywhere.
            .addInterceptor(demoMode)
            .addInterceptor(AppStateHeaderInterceptor(prefs))
            .addInterceptor(ApiVersionInterceptor(prefs))
            .leavesBusySchoolHostsAlone()
            .build()

    /**
     * Bridge phone's [CredentialManager] into the shared [LibraryService].
     * The service itself lives in `:shared` (so the watch can use the same
     * wire schema) and takes a [LibraryCredentialStore] interface; binding it
     * to CredentialManager keeps phone storage in EncryptedSharedPreferences.
     */
    @Provides
    @Singleton
    fun provideLibraryService(
        credentials: CredentialManager,
        demoMode: DemoModeInterceptor,
        tls: PinnedTls,
    ): LibraryService = LibraryService(
        credentials,
        isDebugBuild = BuildConfig.DEBUG,
        extraInterceptors = libraryInterceptors(demoMode, debug = BuildConfig.DEBUG),
        tls = tls,
    )

    /**
     * The library client's own interceptors: the demo-mode kill switch, the wait
     * after a 429, and in a debug build the
     * server failure simulator's Library row, which fails the library's sign-in and code the way
     * the other rows fail theirs.
     */
    internal fun libraryInterceptors(demoMode: Interceptor, debug: Boolean): List<Interceptor> =
        listOfNotNull(demoMode, SchoolHostHolds.shared.interceptor, if (debug) ServerFailureInterceptor(ServerKind.LIBRARY) else null)

    /** The school's: mail and library sessions are handed out by name, from [AccountSessions]. */
    @Provides
    fun provideSchoolSession(sessions: AccountSessions): AccountSession = sessions.school

    @Provides
    @Singleton
    fun provideAuthTokenManager(
        @ApplicationContext context: Context,
        credentials: CredentialManager,
        httpClient: OkHttpClient,
        identity: PushIdentity,
        prefs: AppPreferences,
        owedUnregister: OwedUnregister,
        sessions: AccountSessions,
    ): AuthTokenManager = AuthTokenManager(
        tokens = credentials.v3Tokens,
        httpClient = httpClient,
        prefs = prefs,
        deviceUuid = identity.uuid(),
        owedUnregister = owedUnregister,
        session = sessions.school,
        enqueueDepartingUnregister = { DepartingUnregisterWorker.enqueue(context) },
    )
}
