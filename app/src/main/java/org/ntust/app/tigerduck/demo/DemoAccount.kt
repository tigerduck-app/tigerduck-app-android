package org.ntust.app.tigerduck.demo

import android.content.Context
import android.util.Log
import androidx.core.os.ConfigurationCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import org.ntust.app.tigerduck.auth.session.AccountSessions
import org.ntust.app.tigerduck.auth.session.StartsAccountWork
import org.ntust.app.tigerduck.clubs.ClubDirectory
import org.ntust.app.tigerduck.clubs.ClubStores
import org.ntust.app.tigerduck.coursechanges.CourseChangeStore
import org.ntust.app.tigerduck.data.cache.BulletinCache
import org.ntust.app.tigerduck.data.cache.DataCache
import org.ntust.app.tigerduck.data.cache.PortalLinksCache
import org.ntust.app.tigerduck.data.cache.PortalLinksSnapshot
import org.ntust.app.tigerduck.data.preferences.AppLanguageManager
import org.ntust.app.tigerduck.data.preferences.AppPreferences
import org.ntust.app.tigerduck.data.sharing.ClassTableShareCode
import org.ntust.app.tigerduck.data.sharing.ImportedClassTableStore
import org.ntust.app.tigerduck.data.sharing.ImportedPerson
import org.ntust.app.tigerduck.debug.DebugFixtureStore
import org.ntust.app.tigerduck.department.SchoolDepartment
import org.ntust.app.tigerduck.network.CourseService
import org.ntust.app.tigerduck.network.MoodleCourseIds
import org.ntust.app.tigerduck.network.moodle.MoodleCourseApi
import org.ntust.app.tigerduck.penpal.PenPalGate
import org.ntust.app.tigerduck.penpal.OwnPenPalLink
import org.ntust.app.tigerduck.penpal.PenPalLink
import org.ntust.app.tigerduck.penpal.PenPalLinkStore
import org.ntust.app.tigerduck.penpal.PenPalRefresh
import org.ntust.app.tigerduck.penpal.PenPalRequestStore
import org.ntust.app.tigerduck.penpal.PenPalStudent
import org.ntust.app.tigerduck.shared.Course
import org.ntust.app.tigerduck.inbox.InboxStore
import org.ntust.app.tigerduck.shared.account.SignIn
import org.ntust.app.tigerduck.shared.clock.AppClock
import org.ntust.app.tigerduck.shared.time.TaipeiClock
import org.ntust.app.tigerduck.ui.component.ServerStatusTracker
import org.ntust.app.tigerduck.ui.screen.classtable.CourseNameOverrides
import org.ntust.app.tigerduck.util.logSummary
import java.time.Instant
import java.time.temporal.ChronoUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The store-review account. Signing in with the student ID and school
 * password in `assets/demo.json` puts the app on that file's made-up student
 * and never contacts a server — not NTUST, not Moodle, not the library, not
 * ours. The library sign-in takes the same ID with the file's library
 * password, with or without the demo account signed in ([signInLibrary]).
 *
 * Play review has no NTUST account to sign in with and a real one cannot be
 * handed out, so without this a reviewer sees nothing past the sign-in page.
 *
 * How: [DebugFixtureStore.demoMode] makes
 * [org.ntust.app.tigerduck.debug.DemoModeInterceptor] refuse every request on
 * every OkHttp client, the file's data goes into the same caches the real
 * fetches fill, and [ServerStatusTracker] holds every status dot at OK. Each
 * screen then takes the offline path it already has, over the demo data.
 * Signing out leaves it. The school session answers whether the app is in the
 * demo ([org.ntust.app.tigerduck.auth.session.AccountSession.isDemo]): this
 * class moves it, and the stored flag it starts from at the next process.
 *
 * The file's dates follow today ([DemoDates]). Its course changes, transcript, Information System
 * services and clubs go where the real ones do, the club directory and activities in memory alone,
 * since those caches are public. Its pen pals join the class table list as a pairing would
 * ([DemoPenPals]), and the pen pals' assignments are held in memory, as a read holds them; on a
 * build with pen pals only, so not on F-Droid.
 */
@Singleton
class DemoAccount @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val store: DebugFixtureStore,
    private val dataCache: DataCache,
    private val bulletinCache: BulletinCache,
    private val appPreferences: AppPreferences,
    private val importedClassTables: ImportedClassTableStore,
    private val sessions: AccountSessions,
    // Lazy, as in SchoolStores: built when the demo writes or leaves, not with the sign-in at the app's start.
    private val courseChanges: dagger.Lazy<CourseChangeStore>,
    // Its exit, a synchronous step of the sign-out, shows the stored directory again.
    private val clubDirectory: dagger.Lazy<ClubDirectory>,
    // Its writes, on each start, take the club stores built off the main thread.
    private val clubStores: ClubStores,
    private val portalLinks: PortalLinksCache,
    // Lazy, as courseChanges: the read loop, which holds the pen pal's assignments, built when the demo writes.
    private val penPals: dagger.Lazy<PenPalRefresh>,
    // Whether this build has pen pals at all ([PenPalGate.buildPairs]): F-Droid's has none.
    private val penPalGate: PenPalGate,
    // Lazy, as penPals: both are built with the backend's client.
    private val penPalRequests: dagger.Lazy<PenPalRequestStore>,
    private val penPalLink: dagger.Lazy<PenPalLinkStore>,
    private val inbox: dagger.Lazy<InboxStore>,
) {
    private val isActive: Boolean get() = sessions.school.isDemo

    /** Whether these are the demo account's credentials. Reads the bundled file and nothing else. */
    fun matches(studentId: String, password: String): Boolean =
        load(DemoFixture.LANG_EN)?.matches(studentId, password) == true

    /**
     * Whether the demo library is signed in: through the file's
     * `libraryQr.fakeLoggedIn` at the demo sign-in, or a library sign-in with
     * its library password, with or without the demo account.
     */
    val isLibrarySignedIn: Boolean
        get() = store.libraryQrContent != null && store.libraryFakeSignedIn

    /** The library user name to show while [isLibrarySignedIn], or null. */
    val libraryUsername: String?
        get() = if (isLibrarySignedIn) store.libraryUsername ?: store.studentIdOverride else null

    /**
     * The demo library sign-in. Signs the library in, on the file's QR, when
     * these are its library credentials, the ID normalized as for the school
     * sign-in; contacts nothing either way, and needs no demo account. The
     * school side is untouched, so a real or absent NTUST account stays as
     * it is. Returns whether it signed in.
     */
    fun signInLibrary(username: String, password: String): Boolean {
        val fixture = load(DemoFixture.LANG_EN) ?: return false
        val qr = fixture.libraryQrContent
        if (qr == null || !fixture.matchesLibrary(username, password)) return false
        store.libraryQrContent = qr
        store.libraryUsername = fixture.studentId?.trim()?.uppercase()
        store.libraryFakeSignedIn = true
        return true
    }

    /**
     * The demo library sign-out. Also run after every real library sign-in:
     * otherwise the library screen goes on showing the demo QR and user name
     * in place of the real account's.
     */
    fun signOutLibrary() {
        store.libraryFakeSignedIn = false
        store.libraryUsername = null
        // Outside the demo account nothing else wants the demo QR, and left
        // behind it would stand in for a real library account's QR.
        if (!isActive) store.libraryQrContent = null
    }

    /**
     * Switch to the demo account, in place of the sign-in [from], and hand back the sign-in that
     * follows it; null, with nothing changed, when a sign-out has ended [from]. Demo mode goes on
     * first, then the session's answer, so nothing that starts after this can reach a server and
     * overwrite the data written next. All that the demo's sign-out takes away goes on in one step
     * against that sign-out's end of [from]: it came first, and nothing is left behind it, or it
     * clears all of this after.
     */
    suspend fun enter(from: SignIn): SignIn? {
        val fixture = load(currentLang()) ?: return from
        val signIn = sessions.school.startDemo(from) {
            store.demoMode = true
            store.studentIdOverride = fixture.studentId
            store.libraryQrContent = fixture.libraryQrContent
            store.libraryFakeSignedIn = fixture.libraryFakeSignedIn
            ServerStatusTracker.enterDemoMode()
        } ?: return null
        write(fixture, signIn)
        return signIn
    }

    /**
     * Write the demo data again, on each app start while signed in: in the
     * language the app now shows, and over anything a request already in
     * flight at sign-in may have written after it.
     */
    @OptIn(StartsAccountWork::class)
    suspend fun reapply() {
        val signIn = sessions.school.current
        if (!signIn.isDemo) return
        load(currentLang())?.let { write(it, signIn) }
    }

    /**
     * Leave the demo account. Part of the school sign-out, which clears the cached data itself, the
     * transcript, the club subscriptions and the club feed among them; a demo library signed in
     * stays, as a real library account does, until [signOutLibrary]. Then what the demo wrote over:
     * the course changes, which the account's stores drop as well, and its directory of clubs shown
     * in place of the stored one. The stored flag after those and before the rest: one that would not clear
     * leaves the session's answer as the flag reads, which the next start tries again from, and
     * School Mail, which only that answer keeps shut, shut until then.
     */
    fun exit() {
        if (store.demoMode) {
            courseChanges.get().replaceFeed(null)
            clubDirectory.get().showStored()
        }
        store.clearSchool()
        sessions.school.leaveDemo()
        ServerStatusTracker.exitDemoMode()
    }

    /**
     * Whether the school account has Moodle notification preferences to edit: every account but
     * the demo, which has no Moodle site to keep them, and so no page for them.
     */
    val hasMoodleNotifications: Boolean get() = !isActive

    /**
     * The demo account's Moodle, which answers from the bundled file; null outside the demo
     * account, or for a file without a `moodle` section.
     */
    fun moodleApi(): MoodleCourseApi? {
        if (!isActive) return null
        val moodle = load(currentLang())?.moodle ?: return null
        return DemoMoodleCourseApi(
            moodle,
            readIds = { store.demoMoodleReadIds },
            markRead = { store.demoMoodleReadIds = store.demoMoodleReadIds + it },
        )
    }

    private suspend fun write(fixture: DemoFixture, signIn: SignIn) {
        fixture.courses?.let { saveCourses(it, signIn) }
        fixture.department?.let { appPreferences.school.department.set(SchoolDepartment(it, System.currentTimeMillis(), confirmed = true), signIn) }
        val term = dataCache.currentSemesterCode()
        // The ids the course detail finds the demo courses' Moodle content under. A course has
        // no idnumber of its own, so it is looked up as `<term><courseNo>`, as one added by hand.
        fixture.moodle?.let { moodle ->
            val ids = moodle.courses.associate {
                MoodleCourseIds.normalizedIdnumber(term + it.courseNo) to it.moodleId
            }
            dataCache.saveMoodleCourseIds(dataCache.loadMoodleCourseIds() + ids, signIn)
            dataCache.saveMoodleEnrolledCourseIds(dataCache.loadMoodleEnrolledCourseIds() + ids.values, signIn)
        }
        fixture.assignments?.let { dataCache.saveAssignments(it, signIn) }
        // The assignments' pages read these, as a round would have kept them.
        fixture.moodle?.let { dataCache.saveAssignmentRecords(DemoMoodleFixture.records(it, fixture.assignments.orEmpty()), signIn) }
        // Only while still this sign-in, asked under the cache's lock: a sign-out ends it before
        // its clear, which a write let through earlier lands before.
        fixture.bulletins?.let { bulletins ->
            bulletinCache.saveIf(bulletins, fetchedAt = null) { signIn.isCurrent }
            // Each one's page reads its body from there, as the demo refuses the fetch.
            bulletins.forEach { bulletinCache.saveDetail(DemoFeatures.bulletinDetail(it)) { signIn.isCurrent } }
        }
        fixture.calendar?.let { dataCache.saveCalendarEvents(it, signIn) }
        val penPals = fixture.shownPenPals
        val shared = penPals.map { DemoPenPals.person(it, term, now()) }
        writeInbox(fixture, shared, signIn)
        writeFeatures(fixture, term, signIn)
        if (penPals.isEmpty()) return
        // Again at each start, as the assignments below: an answer to a request lasts while the app runs.
        fixture.penPalRequests?.let { penPalRequests.get().show(it, signIn) }
        fixture.studentId?.let { penPalLink.get().show(OwnPenPalLink(PenPalLink.DEMO, PenPalStudent(it.trim().uppercase(), fixture.name)), signIn) }
        importedClassTables.update(signIn) { DemoPenPals.refreshed(it, shared) }
        showPenPalAssignments(penPals, importedClassTables.load().people, term, signIn)
    }

    private fun writeInbox(fixture: DemoFixture, penPals: List<ImportedPerson>, signIn: SignIn) {
        val moodle = fixture.moodle ?: return
        val names = fixture.courses.orEmpty().associate { it.courseNo to it.courseName }
        val nowMs = AppClock.nowMillis()
        val requests = fixture.penPalRequests?.received.orEmpty().takeIf { penPalGate.buildPairs }.orEmpty()
        val items = DemoInbox.items(moodle, fixture.assignments.orEmpty(), names, nowMs) + DemoInbox.penPalItems(requests, penPals, nowMs)
        inbox.get().update(signIn) { it.showing(items) }
    }

    /**
     * The file's pen pals, on a build with pen pals ([PenPalGate.buildPairs]): F-Droid's has none,
     * so its demo shows none either. Play's demo keeps its own, which store review sees.
     */
    private val DemoFixture.shownPenPals: List<DemoFixture.PenPal> get() = penPals.orEmpty().takeIf { penPalGate.buildPairs }.orEmpty()

    private fun now(): Instant = AppClock.instant().truncatedTo(ChronoUnit.MINUTES)

    /**
     * The assignments of each of [penPals], which live in memory alone, on the term its class table
     * in [people] is on, else [term] (iOS DemoAccount.showUnstored): again at each start, since no
     * read brings them in the demo.
     */
    private fun showPenPalAssignments(penPals: List<DemoFixture.PenPal>, people: List<ImportedPerson>, term: String, signIn: SignIn) {
        val refresh = this.penPals.get()
        for (penPal in penPals) {
            val listed = people.firstOrNull { it.penPal != null && it.studentId == penPal.studentId }
            val assignments = DemoPenPals.assignments(penPal, listed?.terms?.firstOrNull()?.semester ?: term)
            // A sign-out ends the sign-in before it forgets the assignments, so none is left for the next student.
            signIn.ifCurrent { refresh.show(assignments, listed?.id ?: DemoPenPals.id(penPal.studentId)) }
        }
    }

    /**
     * The file's [courses], with the names the student gave them in the language the courses show
     * in, as every write of the cached courses has them: the class table reads the names file, but
     * the widgets and the watch read the names off the cached courses, so a rename would go from
     * them at each start.
     */
    private suspend fun saveCourses(courses: List<Course>, signIn: SignIn) {
        val locale = AppLanguageManager.resolvedCourseApiLanguage(appPreferences.appLanguage)
        dataCache.saveCourses(CourseNameOverrides.resolve(courses, dataCache.loadCourseCustomNames(), locale), signIn)
    }

    /**
     * The course changes, each on its coming weekday, the transcript and the Information System's
     * services under the demo's student ID, and the clubs, shown in memory alone: again on each
     * start, which nothing else writes.
     */
    private suspend fun writeFeatures(fixture: DemoFixture, term: String, signIn: SignIn) {
        val today = TaipeiClock.today()
        fixture.courseChanges?.let { changes ->
            val feed = DemoFeatures.courseChangeFeed(term, changes, today)
            val store = courseChanges.get()
            signIn.ifCurrent { store.replaceFeed(feed) }
        }
        val studentId = fixture.studentId?.trim()?.uppercase()
        val enrolled = fixture.courses.orEmpty().sumOf { it.credits.toDouble() }.toFloat()
        val report = fixture.scores?.let { DemoFeatures.scoreReport(it, term, enrolled) }
        if (studentId != null && report != null) dataCache.saveScoreReport(report, studentId, signIn)
        // Each page of the portal where its scrape keeps it, which the page shows while the demo
        // refuses the scrape. A service opens on a page made here for it ([DemoSchoolPages]).
        if (studentId != null) {
            fixture.informationSystem?.forEach { (lang, links) -> portalLinks.save(PortalLinksSnapshot(links, null, studentId), lang, signIn) }
        }
        fixture.clubs?.let { clubs ->
            val activities = clubs.flatMap { DemoFeatures.activities(it, today) }
            val (directory, feed) = clubStores.directory() to clubStores.activities()
            signIn.ifCurrent {
                directory.show(clubs.map(DemoFeatures::card))
                feed.show(activities)
            }
        }
    }

    /**
     * The file's subscribed clubs, subscribed, the classmates' class tables, imported as their
     * share codes would import them, and then the pen pals ([DemoPenPals.person]), on the term the
     * demo courses are in (iOS DemoAccount.enter), where the build has pen pals ([shownPenPals]).
     * Called by the demo sign-in once the store knows the demo account signed in, so another account's leftovers are gone first. Only at sign-in, not
     * on each start: a club unsubscribed, a classmate deleted and a pairing ended stay so. A
     * sign-out empties them with every other subscription and import, and one past [signIn]'s end,
     * whose would be the next student's, is not made.
     */
    suspend fun signedIn(signIn: SignIn) {
        val fixture = load(currentLang()) ?: return
        fixture.clubs.orEmpty().filter { it.subscribed }.forEach { clubStores.subscriptions().subscribe(it.id, signIn) }
        val semester = dataCache.currentSemesterCode()
        fixture.classmates?.let { importDemoClassmates(importedClassTables, semester, it, now()) { signIn.isCurrent } }
        val penPals = fixture.shownPenPals.ifEmpty { return }.map { DemoPenPals.person(it, semester, now()) }
        importedClassTables.update(signIn) { people ->
            people + penPals.filter { penPal -> people.none { it.penPal != null && it.studentId == penPal.studentId } }
        }
    }

    private fun load(lang: String): DemoFixture? = runCatching {
        DemoFixture.parse(DemoDates.read(context), lang)
    }.onFailure { Log.e(TAG, "cannot read ${DemoDates.ASSET}: ${it.logSummary()}") }.getOrNull()

    /** The language the app is showing, resolved the way push registration resolves it. */
    private fun currentLang(): String {
        val locale = AppLanguageManager.resolveExplicitLocale(appPreferences.appLanguage)
            ?: ConfigurationCompat.getLocales(context.resources.configuration)[0]
        return if (locale?.language == "zh") DemoFixture.LANG_ZH else DemoFixture.LANG_EN
    }

    private companion object {
        const val TAG = "DemoAccount"
    }
}

/**
 * Imports [classmates] into [store] on [semester], each as its share code shared at
 * [sharedAt] would import it: the course codes NTUST's query can look up, with their details;
 * each while [stillCurrent] says so ([ImportedClassTableStore.add]).
 */
internal suspend fun importDemoClassmates(
    store: ImportedClassTableStore,
    semester: String,
    classmates: List<DemoFixture.Classmate>,
    sharedAt: Instant,
    stillCurrent: () -> Boolean = { true },
) {
    for (classmate in classmates) {
        val courses = classmate.courses.filter { CourseService.isCourseNo(it.courseNo) }
        val code = ClassTableShareCode(
            ClassTableShareCode.Format.TIGER_DUCK,
            classmate.studentId,
            sharedAt,
            listOf(ClassTableShareCode.Term(semester, courses.map { it.courseNo })),
        )
        store.add(code, classmate.nickname, mapOf(semester to courses), stillCurrent = stillCurrent)
    }
}

