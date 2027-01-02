package org.ntust.app.tigerduck.ui.screen.classtable

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Where the class table's tested rules are called. The view model takes some twenty
 * collaborators and cannot be built in a JVM test, so what these pin is that it still calls
 * them; read from the source, as [ClassTableViewModelInitOrderTest] does.
 */
class ClassTableWiringTest {

    private val rel = "src/main/java/org/ntust/app/tigerduck/ui/screen/classtable/ClassTableViewModel.kt"

    private fun source(): List<String> = source(rel)

    private fun source(path: String): List<String> {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            File(dir, path).let { if (it.isFile) return it.readLines() }
            File(dir, "app/$path").let { if (it.isFile) return it.readLines() }
            dir = dir.parentFile
        }
        throw AssertionError("Could not locate $path from ${File("").absolutePath}")
    }

    /** Member function [name], up to the next member or doc comment. */
    private fun body(name: String): String {
        val lines = source()
        val start = lines.indexOfFirst {
            Regex("""^ {4}(?:(?:private|internal|override|suspend) )*fun $name\(""").containsMatchIn(it)
        }
        if (start < 0) throw AssertionError("ClassTableViewModel has no fun $name")
        val next = Regex("""^ {4}(?:(?:private|internal|override|suspend) )*(?:fun|val|var) |^ {4}/\*\*|^}""")
        val end = (start + 1 until lines.size).firstOrNull { next.containsMatchIn(lines[it]) } ?: lines.size
        return lines.subList(start, end).joinToString("\n")
    }

    private fun assertCalls(name: String, vararg calls: String) {
        val body = body(name)
        for (call in calls) assertTrue("$name no longer calls $call", call in body)
    }

    /** Every change, not the state: a sign-out and a sign-in landing together still clear the page. */
    @Test
    fun `the class table follows each change of the account from before it first runs`() {
        val text = source().joinToString("\n")
        val follows = Regex(
            """viewModelScope\.launch\(start = CoroutineStart\.UNDISPATCHED\) \{(?:\s*//[^\n]*)*\s*var wasAuthed: Boolean\? = null\s*""" +
                """authTokenManager\.session\.changes\.collect \{ isAuthed ->""",
        )
        assertTrue("the init no longer follows the session's changes as they land", follows.containsMatchIn(text))
    }

    /** The clock ticks on the minute: no poll with a delay is left in the view model's init. */
    @Test
    fun `the class table follows the minute ticks instead of polling`() {
        val text = source().joinToString("\n")
        assertTrue("the init no longer collects ClassTableSelection.dayTimes(clockRestarts)", "ClassTableSelection.dayTimes(clockRestarts)" in text)
        assertFalse("a delay() poll is back in the view model", Regex("""\bdelay\(""").containsMatchIn(text))
    }

    /**
     * tigerduck-app-android#951: the page's week from today is the tested one, whose holidays
     * follow the store's choices on the user's own table, and whose dates follow the app clock's
     * day, not only its weekday and minute (ClassTableHolidayWeeksTest).
     */
    @Test
    fun `the week from today follows the academic calendar store`() {
        val text = source().joinToString("\n")
        val weeks = Regex(
            """val thisWeek: StateFlow<ClassTableWeek\?> = ClassTableThisWeek\.weeks\(\s*""" +
                """courseChangeStore\.changes, shownTable, ClassTableSelection\.days\(clockRestarts\), _currentDayTime, academicCalendar,\s*""" +
                """courseService::currentSemesterCode,""",
        )
        assertTrue("thisWeek is no longer ClassTableThisWeek.weeks over the store", weeks.containsMatchIn(text))
    }

    /** The line at the current time goes with "Mark current time" on this page, whoever's table it shows; MarkNowPreferenceTest has the switch. */
    @Test
    fun `the grid's line at the current time follows its switch`() {
        val text = source().joinToString("\n")
        assertTrue(
            "nowMinute is no longer ClassTableThisWeek.nowMinutes over the switch",
            "val nowMinute: StateFlow<Int?> = ClassTableThisWeek.nowMinutes(_currentDayTime, appPreferences.marksNowOnClassTable.flow)" in text,
        )
        val page = source(rel.replace("ClassTableViewModel", "ClassTableScreen")).joinToString("\n")
        assertTrue("the grid no longer takes that minute", "nowMinute = viewModel.nowMinute.collectAsStateWithLifecycle().value," in page)
    }

    /** A resume realigns the ticks, and nothing else: no fetch, no guard. */
    @Test
    fun `coming back to the page only realigns the clock`() {
        val body = body("realignClock")
        assertTrue("clockRestarts" in body)
        assertFalse("fetch" in body.lowercase() || "authService" in body)
        // First in the resume, ahead of the guards that follow it.
        assertTrue(body("onPageResumed").lines()[1].trim().startsWith("realignClock()"))
    }

    /** tigerduck-app-android#241. */
    @Test
    fun `a reset goes through the backend first, and says so when the backend could not take it`() {
        assertCalls("wipeTerm", "termReset.run(semester, signIn) { pushApiClient.deleteAllCoursesAnswered(semester, signIn, resetAt = null) }")
        assertCalls("resetCourses", "if (wiped) fetchData() else _resetFailedEvent.tryEmit(semester)")
    }

    /**
     * tigerduck-app-android#347: an add landing after the DELETE would bring the course back.
     * A delete goes through PendingCourseDeletes, which keeps it until it lands and holds the
     * adds back itself (see PendingCourseDeletesTest), so the view model must not take that
     * lock around it: the lock is not reentrant.
     */
    @Test
    fun `a delete and a reset reach the backend with no course add being sent`() {
        val delete = body("deleteCourse")
        assertTrue("deleteCourse no longer deletes through the outbox", "pendingCourseDeletes.send(semester, courseNo, queuedAt, signIn, " in delete)
        assertTrue("deleteCourse takes the adds lock the outbox takes itself", "pendingCourseAdds.removing {" !in delete)

        val wipe = body("wipeTerm")
        // TermResets.run holds them back (PendingCourseAdds.removing): TermResetsWiringTest.
        val held = wipe.indexOf("termResets.run(semester) {")
        assertTrue("wipeTerm no longer holds the course adds back over the reset", held in 0 until wipe.indexOf("termReset.run(semester, signIn)"))
    }

    /**
     * A retried delete of the term's, sent after the reset's refetch re-uploaded the roster,
     * would take a course off the server again and tombstone it: the term's queued deletes go
     * before the adds lock does, which the retry sends under.
     */
    @Test
    fun `a reset drops the term's queued deletes before letting the adds lock go`() {
        val wipe = body("wipeTerm")
        val reset = wipe.indexOf("termReset.run(semester, signIn)")
        val forgot = wipe.indexOf("pendingCourseDeletes.forgetTerm(semester, signIn)")
        val released = wipe.indexOf("?: return false")
        assertTrue("wipeTerm forgets the term's queued deletes after the reset lands", forgot > reset)
        assertTrue("wipeTerm forgets them inside the adds lock", forgot < released)
    }

    /**
     * PR R fix rounds 5 and 6: a term upload waiting for the first pull, or let go by it and waiting
     * for the adds lock, would send the term from before the reset. The reset goes through
     * TermResets, which lets go of it inside the lock once the reset lands (TermResetsWiringTest,
     * and SchoolUploadsTest for what that drops), over the app's own SchoolUploads and adds.
     */
    @Test
    fun `a reset lets go of the term's uploads waiting for the first pull before letting the adds lock go`() {
        assertTrue(
            "the class table's TermResets is no longer over the app's adds and school uploads",
            source().any { "TermResets(pendingCourseAdds, schoolUploads)" in it },
        )
        val wipe = body("wipeTerm")
        assertTrue("wipeTerm's reset no longer goes through TermResets", wipe.indexOf("termResets.run(semester) {") in 0 until wipe.indexOf("termReset.run(semester, signIn)"))
    }

    /** tigerduck-app-android#380: sent again later, a waiting colour or name would bring a row the user removed back. */
    @Test
    fun `a deleted course, and a reset term, take their waiting colours and names with them`() {
        assertCalls("deleteCourse", "pendingCourseOverrides.forget(")
        val wipe = body("wipeTerm")
        val reset = wipe.indexOf("termReset.run(semester, signIn)")
        val forgot = wipe.indexOf("pendingCourseOverrides.forget(")
        assertTrue("wipeTerm no longer forgets the term's waiting colours and names after the reset", forgot > reset)
    }

    /** tigerduck-app-android#242. */
    @Test
    fun `the page counts as settled once the first load's fetch is done`() {
        val body = body("loadNow")
        val fetch = body.indexOf("fetchFlight.join(::fetchData)")
        val settled = body.indexOf("_hasSettled.value = true")
        assertTrue("loadNow no longer marks the first load settled after its fetch", fetch in 0 until settled)
    }

    /** tigerduck-app-android#243. */
    @Test
    fun `a selection opens on its block`() {
        assertCalls("selectCourse", "_selectedPeriods.value = periods ?: ClassTableSelection.block(")
    }

    /**
     * tigerduck-app-android#264: mergeFetched keeps hand-added rows as stored, so a fetch looks
     * them up first — through ClassTableTermFetch, which folds the answers onto the term's list
     * as it is after the lookups: for the term on screen the list every edit writes, told by
     * the term it is tagged with, not the picker, which moves before the list is swapped.
     */
    @Test
    fun `a fetch looks the term's hand-added courses up again, onto the list as the user left it`() {
        assertCalls("fetchData", "fetchTermCourses(semester, source, moodleByNo, recorded, signIn, countsAsUse = true)")
        assertCalls("fetchTermCourses", "termFetch.lookUp(", "termFetch.foldLatest(", "latestCourses(semester)")
        assertCalls("latestCourses", "if (coursesSemester == semester) _courses.value else dataCache.loadCourses(semester)")
    }

    /** The list on screen moves with its tag, so a reader can tell the list from the picker. */
    @Test
    fun `the list on screen is swapped together with the term it belongs to`() {
        for (name in listOf("setSemester", "followSelectedSemester", "loadNow")) {
            assertCalls(name, "showCourses(")
            assertTrue("$name still swaps the list without its tag", "_courses.value = " !in body(name))
        }
        assertCalls("showCourses", "coursesSemester = semester", "_courses.value = courses")
        assertCalls("lookUpMissingRooms", "coursesSemester != semester")
    }

    /** deleteCourse takes the row off the list at once and writes its tombstone after. */
    @Test
    fun `a delete's tombstone reaches a fetch before its write lands`() {
        for (name in listOf("deleteCourse", "addCourse")) {
            val body = body(name)
            val edit = body.indexOf("tombstoneEdits.edit {")
            assertTrue("$name no longer notes its tombstone edit before launching the write", edit in 0 until body.indexOf("viewModelScope.launch"))
            assertTrue("$name no longer retires the edit once written", "tombstoneEdits.saved(" in body)
        }
        assertCalls("fetchTermCourses", "withPendingEdits = tombstoneEdits::over")
    }

    /**
     * An edit made while a commit reads the term's cache may reach the cache after the read, with
     * the list on screen gone to another term by then; the commit counts the term's edits and
     * reads again — see ClassTableTermFetch.foldLatest, whose coroutine tests cover the retry.
     */
    @Test
    fun `every in-place edit of a term's list is counted at the tap, for a commit to read again`() {
        for (name in listOf(
            "addCourse", "deleteCourse", "setCustomCourseName", "revertCourseName", "updateCourseColor", "lookUpMissingRooms",
        )) {
            val body = body(name)
            assertTrue("$name no longer makes its edit through showEdit", "showEdit(updated, " in body)
            assertTrue("$name no longer saves its edit through saveEdit", "saveEdit(updated, " in body)
            assertFalse("$name sets the list on screen past showEdit", "_courses.value = " in body)
        }
        // The abbreviation relabel is an edit too, made from a collector in init rather than a function.
        val source = source().joinToString("\n")
        val relabel = source.indexOf("showEdit(relabeled, semester)")
        assertTrue("the abbreviation relabel no longer makes its edit through showEdit", relabel >= 0)
        assertTrue("the abbreviation relabel no longer saves through saveEdit", source.indexOf("saveEdit(relabeled, semester, edit)", relabel) > relabel)
        assertCalls("showEdit", "_courses.value = updated", "noteTermEdit(semester)", "unsavedEdits[edit.id] = semester to edited")
        // Onto the term as it stands, what the edit changed of the list it was made of: ClassTableEditSave, under RefreshOverEditTest.
        assertCalls("saveEdit", "dataCache.saveClassTableEdit(semester, edit.signIn, edit.before, updated)", "unsavedEdits.remove(edit.id)")
        assertCalls("showEdit", "UnsavedEdit(nextUnsavedEdit++, signInNow(), before = _courses.value)")
        assertCalls("fetchTermCourses", "editGeneration = { termEdits[semester] ?: 0 }")
    }

    /**
     * A sync or the background fetch can save the term's cache before its notice reaches the list
     * on screen. The commit folds under the courses' lock onto the cache as it stands, taking from
     * the screen only the courses an edit there changed whose save has not landed, and reads the
     * drop list again there for a term only gaining; see ClassTableTermFetch.foldLatest.
     */
    @Test
    fun `a fetch folds onto the term's cache under the courses' lock, with the edits still on their way`() {
        val body = body("fetchTermCourses")
        val locked = body.indexOf("dataCache.updateCourses(semester, signIn) { current, _ ->")
        val fold = body.indexOf("termFetch.foldLatest(")
        assertTrue("fetchTermCourses no longer folds under the courses' lock", locked in 0 until fold)
        assertCalls("fetchTermCourses", "cachedCourses = { current }", "unsavedEdits = { unsavedEditsIn(semester) }")
        for (read in listOf(
            "droppedNos = { dataCache.fetchDropsIn(semester) }",
            "waitingAdds = { pendingCourseAdds.waitingIn(semester) }",
        )) {
            assertTrue("fetchTermCourses no longer reads $read again under the courses' lock", body.indexOf(read, fold) > fold)
        }
        assertFalse("fetchTermCourses saves the folded term outside the courses' lock", "dataCache.saveCourses(" in body)
        val add = body("addCourse")
        val marked = add.indexOf("showEdit(updated, semester)")
        assertTrue("addCourse no longer marks its add unsaved before launching the save", marked in 0 until add.indexOf("viewModelScope.launch"))
    }

    /** A warm's older rows must not land over a reset of the term, or a fetch the user asked for. */
    @Test
    fun `a warm result superseded by a pick, a fetch or a reset is discarded, its upload included`() {
        for (name in listOf("setSemester", "followSelectedSemester", "fetchData", "resetCourses")) {
            assertCalls(name, "termWarm.supersede(")
        }
        val reset = body("resetCourses")
        assertTrue(
            "resetCourses no longer supersedes the warm before anything else",
            reset.indexOf("termWarm.supersede(") < reset.indexOf("viewModelScope.launch"),
        )
        assertCalls("warmTerm", "fetchTermCourses(semester, source, moodleByNo, recorded, signIn) {", "isCurrent()")
        // The commit — the generation check, the snapshot, the fold, the save and the upload —
        // in the order the backend's DELETEs run in, and held through the upload: a reset's
        // DELETE waits for an upload under way, and an upload after it finds the term superseded.
        // The snapshot's own read order (the cache, then the file, then the list chosen and
        // folded with nothing suspending in between) is ClassTableTermFetch.foldLatest's, under
        // its coroutine tests; what is pinned here is that the commit hands it the right sources.
        val body = body("fetchTermCourses")
        val commit = body.indexOf("pendingCourseAdds.uploading {")
        val fold = body.indexOf("termFetch.foldLatest(")
        // The fold is saved by the courses' lock it is taken under.
        val save = body.indexOf("dataCache.updateCourses(semester, signIn)")
        val upload = body.indexOf("pushApiClient.uploadCourses(")
        val checks = Regex("""if \(!mayCommit\(\)\) return""").findAll(body).map { it.range.first }.toList()
        assertTrue("fetchTermCourses no longer commits under PendingCourseAdds.uploading", commit in 0 until fold)
        assertTrue("fetchTermCourses no longer checks mayCommit under the lock before the snapshot", checks.any { it in commit until fold })
        assertTrue("fetchTermCourses no longer folds onto a snapshot taken under the lock", save in commit until fold)
        assertTrue("fetchTermCourses no longer checks mayCommit before the upload", checks.any { it in fold until upload })
        assertCalls(
            "fetchTermCourses",
            "cachedCourses = { current }",
            "storedTombstones = { dataCache.loadDeletedCourseNos() }",
            "shownCourses = { _courses.value.takeIf { coursesSemester == semester } }",
        )
    }

    /**
     * Race 5, PR L's gaps: a rename saves its course first, onto the term as it stands, then its
     * name once its change is kept, so a pull's names step between finds neither a name with no
     * course nor one with no change held (RefreshOverEditTest drives the same writes).
     */
    @Test
    fun `a rename saves its course, then its name once its change is kept`() {
        for (name in listOf("setCustomCourseName", "revertCourseName")) {
            val body = body(name)
            val kept = body.indexOf("val kept = ")
            val save = body.indexOf("saveEdit(updated, _currentSemester.value, edit)")
            val waits = body.indexOf(".await()", save)
            val names = body.indexOf("dataCache.updateCourseCustomNames(edit.signIn)")
            assertTrue("$name no longer records its change first", kept in 0 until save)
            assertTrue("$name no longer saves its course, then waits for the change, then its name", save < waits && waits < names)
        }
        assertCalls("syncCourseOverride", "courseNo = course.courseNo, signIn = signInNow(), kept = kept,", "kept.complete(Unit)")
    }

    /**
     * PR R fix rounds 3 and 5: the class table's commit stores the roster it committed the term as,
     * course selection's or a rebuilt past term's, with the write, under the courses' lock, as
     * `commitFetchedTerm` does for Home and the background (SchoolUploadsTest drives that one).
     */
    @Test
    fun `the class table's commit stores its roster with the term's write`() {
        val body = body("fetchTermCourses")
        val save = body.indexOf("dataCache.updateCourses(semester, signIn)")
        val stored = body.indexOf("dataCache.committedWith(semester, roster(), signIn)")
        val fold = body.indexOf("termFetch.foldLatest(")
        assertTrue("the commit no longer stores its roster inside the write", save in 0 until fold && fold < stored)
        assertTrue("stored outside the courses' lock", body.indexOf("folded ?: current", stored) > stored)
    }

    /** tigerduck-app-android#264: rooms are announced late, and the page fetches on launch only. */
    /**
     * A fetch whose course selection answer a newer one replaced (Home's, the background's or
     * another of the class table's) saves and uploads nothing: the newer answer dropped what it
     * no longer lists. Checked at the snapshot and again before the upload; DataCache.isLatestAnswer,
     * as TermCourseSyncTest drives it.
     */
    @Test
    fun `a fetch of a superseded course selection answer saves and uploads nothing`() {
        val body = body("fetchTermCourses")
        val checks = Regex("""answer != null && !dataCache\.isLatestAnswer\(semester, answer\)""").findAll(body).map { it.range.first }.toList()
        val save = body.indexOf("dataCache.updateCourses(semester, signIn)")
        val fold = body.indexOf("termFetch.foldLatest(")
        val upload = body.indexOf("pushApiClient.uploadCourses(")
        assertTrue("fetchTermCourses no longer checks the answer under the courses' lock", checks.any { it in save until fold })
        assertTrue("fetchTermCourses no longer checks the answer before the upload", checks.any { it in fold until upload })
    }

    /**
     * A course selection answer DataCache refused, for a newer one kept or a wipe since the fetch
     * began, is looked up, saved and uploaded by neither the page's fetch nor the warm: its roster
     * would take off what the newer answer lists. Stopped before the lookups, and no failure for
     * the warm to stop on.
     */
    @Test
    fun `a fetch or warm of a refused course selection answer looks up, saves and uploads nothing`() {
        for (name in listOf("fetchData", "warmTerm")) {
            assertCalls(name, "val recorded = dataCache.recordSelectionRoster(semester, selectionNos, signIn, listed.readAtMs)")
        }
        assertCalls("fetchData", "fetchTermCourses(semester, source, moodleByNo, recorded, signIn, countsAsUse = true)")
        assertCalls("warmTerm", "fetchTermCourses(semester, source, moodleByNo, recorded, signIn)")
        val body = body("fetchTermCourses")
        val stop = body.indexOf("if (recorded == RecordedSelection.Refused) return true")
        assertTrue("fetchTermCourses no longer stops on a refused answer before the lookups", stop in 0 until body.indexOf("termFetch.lookUp("))
    }

    @Test
    fun `each visit looks the courses without a room up again, and a hit reaches the widget`() {
        assertCalls("onPageShown", "lookUpMissingRooms()")
        assertCalls(
            "lookUpMissingRooms",
            "ClassTableCourseMerge.nosWithoutRoom(",
            "ClassTableCourseMerge.withRoomsFound(",
            "saveEdit(updated, semester, edit)",
            "widgetUpdater.requestUpdate()",
        )
    }

    /** tigerduck-app-android#265. */
    @Test
    fun `the first fetch of a session warms the other terms, and a sign-out ends the warm`() {
        val fetch = body("fetchData")
        val synced = fetch.indexOf("_syncCompleteEvent.tryEmit(Unit)")
        val warmed = fetch.indexOf("warmTerms(")
        assertTrue("fetchData no longer warms the other terms once its own is done", synced in 0 until warmed)
        assertCalls("warmTerms", "termWarm.run(")
        assertCalls("warmTerm", "fetchTermCourses(semester, source, moodleByNo, recorded, signIn)")
        val source = source().joinToString("\n")
        for (call in listOf("warmJob?.cancel()", "termWarm.reset()")) {
            assertTrue("a sign-out no longer calls $call", call in source)
        }
    }

    // --- Past terms from the transcript (iOS tigerduck-app#890) ---

    /**
     * The page's own fetch asks the score system only for a term course selection gave nothing
     * for, alongside Moodle, through its day-long cache; the warm of the other terms reuses that
     * answer. The fetch and the warm read their terms the same way.
     */
    @Test
    fun `the transcript is asked for only when course selection gave nothing, and handed to the warm`() {
        assertCalls(
            "fetchData",
            "if (selectionDef.await().enrolled.isEmpty()) transcript.fetched() else transcript.cachedOnly()",
            "scoreService.fetchScoreReport(studentId, password, signIn)",
            "ServerStatusTracker.set(it, ServerKind.SCORE_SYSTEM)",
            "warmTerms(studentId, password, moodleAll, transcript, signIn)",
            "ClassTableTermSource.of(semester, selectionNos, report, servesSelectionSemester,",
        )
        assertTrue("fetchData forces the transcript past its cache", "forceRefresh" !in body("fetchData"))
        assertCalls("warmTerms", "shared = { transcript.fetched() }")
        assertCalls("warmTerm", "ClassTableTermSource.of(semester, selectionNos, report, servesSelection,")
    }

    /** What was withdrawn from (二次退選) leaves the term before its answer is recorded; see WithdrawnCoursesTest. */
    @Test
    fun `a withdrawn course leaves before the answer is recorded, and the widget and the Live Update follow`() {
        for (name in listOf("fetchData", "warmTerm")) {
            val body = body(name)
            val taken = body.indexOf("WithdrawnCourses.takeOff(dataCache, semester, listed, report, signIn, listed.readAtMs) { pendingCourseAdds.waitingIn(semester) }")
            val listed = body.indexOf("val selectionNos = listed.enrolled")
            val recorded = body.indexOf("dataCache.recordSelectionRoster(semester, selectionNos, signIn, listed.readAtMs)")
            assertTrue("$name records an answer before the withdrawn courses leave", taken in 0 until listed && listed < recorded)
        }
        assertCalls("fetchData", "if (withdrawn.isNotEmpty()) { widgetUpdater.requestUpdate(); liveActivityManager.refresh() }")
        val commit = body("fetchTermCourses")
        assertTrue(
            "a committed term no longer reaches the Live Update",
            commit.indexOf("dataCache.updateCourses(") in 0 until commit.indexOf("if (semester == liveSemesterCode) liveActivityManager.refresh()"),
        )
    }

    /** A list that could not be had is as old as its fetch: another fetch may have kept a newer one while it failed. */
    @Test
    fun `a failed course selection fetch is dated by its start`() {
        val body = body("fetchData")
        val started = body.indexOf("val startedAt = System.currentTimeMillis()")
        assertTrue("not dated before the fetch", started in 0 until body.indexOf("courseService.fetchEnrolledCourseNos("))
        assertCalls("fetchData", "ListedCourses(emptyList(), readAtMs = startedAt)")
    }

    /** Moodle's sites add no course to any term; they still decide whose assignments are asked for. */
    @Test
    fun `Moodle's sites are no term's roster`() {
        for (name in listOf("fetchData", "warmTerm")) {
            assertFalse("$name still takes Moodle's sites for a roster", "rosterOrder" in body(name))
        }
        assertCalls("fetchData", "rosterCourseNos = assignmentNos.toSet()")
        // A co-listed course goes by the code kept: see AssignmentCoursesTest.
        assertCalls("fetchData", "CourseRosterMerge.assignmentCourseNos(selectionNos, moodleForSem, withdrawn, held = cached.mapTo(mutableSetOf()) { it.courseNo })")
        assertFalse("the warm asks for assignments", "assignmentCourseNos" in body("warmTerm"))
    }

    /**
     * Answers fetched for an account that signed out meanwhile reach no term (iOS
     * WarmTermsTests): the page's own term commits only while the account its fetch began under
     * is signed in, and so does each term of the warm, whose answers are dropped otherwise; see
     * ClassTableTermWarmTest.
     */
    @Test
    fun `answers fetched for an account that left reach no term`() {
        assertCalls("fetchData", "fetchTermCourses(semester, source, moodleByNo, recorded, signIn, countsAsUse = true) { signIn.isCurrent }")
        assertCalls("fetchData", "stillSignedIn = { signIn.isCurrent }")
        assertCalls("warmTerms", "stillSignedIn = { signIn.isCurrent }")
    }

    /**
     * A rebuilt past term's drops reach the disk before the term is saved, inside the commit
     * lock, with the hand-adds still on their way up kept out of them; the order within the
     * commit is ClassTableTermFetch.committed's, under ClassTableTermFetchTest.
     */
    @Test
    fun `a rebuilt past term records its drops, then is saved and uploaded, under the commit lock`() {
        val body = body("fetchTermCourses")
        val commit = body.indexOf("pendingCourseAdds.uploading {")
        val committed = body.indexOf("termFetch.committed(")
        val record = body.indexOf("dataCache.recordFinalRoster(semester, it.roster, alsoListed = it.dropping, signIn)")
        val fold = body.indexOf("termFetch.foldLatest(")
        val save = body.indexOf("dataCache.updateCourses(semester, signIn)")
        val upload = body.indexOf("pushApiClient.uploadCourses(")
        assertTrue("fetchTermCourses no longer commits the drawn term under the lock", commit in 0 until committed)
        assertTrue("fetchTermCourses no longer records a rebuild's drops in the commit", record in committed until fold)
        assertTrue("fetchTermCourses no longer saves, then uploads, the folded term", record < save && save < fold && fold < upload)
        assertCalls(
            "fetchTermCourses",
            "waitingAdds = { pendingCourseAdds.waitingIn(semester) }",
            // A term only gaining leaves out what a rebuild committed meanwhile dropped, and what a
            // roster dropped on the server (tigerduck-app#918).
            "droppedNos = { dataCache.fetchDropsIn(semester) }",
            "atMost = source.lookupsAtOnce",
        )
    }

    /**
     * The upload goes as the term's roster (`roster_terms`, tigerduck-app-android#595) from
     * course selection's answer this fetch got, or a past term's roster read off its final
     * transcript as it was committed; CourseUpload.of, under CourseUploadTest, decides whether
     * the upload lists all of it.
     */
    @Test
    fun `a fetch uploads course selection's answer or a rebuilt term's transcript as the term's roster`() {
        val body = body("fetchTermCourses")
        assertCalls(
            "fetchTermCourses",
            "rebuiltRoster = it.roster",
            "is ClassTableTermSource.Selection -> source.rosterNos",
            "is ClassTableTermSource.Rebuild -> rebuiltRoster",
            // The upload SchoolUploads.term builds of the term with that roster, under SchoolUploadsTest.
            "schoolUploads.term(signIn, semester, merged, roster(),",
            "pushApiClient.uploadCourses(upload.courses, semester, signIn, rosterTerms = upload.rosterTerms)",
        )
        assertTrue("fetchTermCourses decides the roster before the commit records it", body.indexOf("rebuiltRoster = it.roster") < body.indexOf("schoolUploads.term("))
    }

    /**
     * The upload goes with the token of the sign-in read before the lookups alone: a sign-out
     * and another sign-in while they run would send this account's roster as the next one's,
     * which drops that account's courses.
     */
    @Test
    fun `a fetch uploads as the sign-in its lookups began under`() {
        val fetch = body("fetchData")
        val pinned = fetch.indexOf("val signIn = signInNow()")
        assertTrue("fetchData no longer reads the sign-in before its fetch", pinned in 0 until fetch.indexOf("courseService.fetchEnrolledCourseNos("))
        assertCalls("fetchData", "fetchTermCourses(semester, source, moodleByNo, recorded, signIn,", "warmTerms(studentId, password, moodleAll, transcript, signIn)")
        assertCalls("warmTerm", "fetchTermCourses(semester, source, moodleByNo, recorded, signIn)")
        assertCalls("fetchTermCourses", "pushApiClient.uploadCourses(upload.courses, semester, signIn,")
    }

    /** Someone else's class table is looked up as shared; only the user's own terms are rebuilt. */
    @Test
    fun `someone else's class table is never rebuilt from a transcript`() {
        assertCalls("refresh", "people.refresh(")
        val shown = source("src/main/java/org/ntust/app/tigerduck/ui/screen/classtable/ShownPersonActions.kt").joinToString("\n")
        for (call in listOf("ClassTableTermSource", "recordFinalRoster", "transcript", "fetchTermCourses")) {
            assertFalse("ShownPersonActions reaches $call", call in shown)
        }
        val lookup = source("src/main/java/org/ntust/app/tigerduck/data/sharing/ImportedCourseLookup.kt").joinToString("\n")
        for (call in listOf("TranscriptTerms", "recordFinalRoster", "ScoreReport", "ClassTableTermSource")) {
            assertFalse("ImportedCourseLookup reaches $call", call in lookup)
        }
    }

    /**
     * The calendar's current term, not course selection's newest, which runs a term ahead: the
     * table opens on it, an unpicked one follows it as the calendar loads, at each load and fetch
     * and as a term begins, and a pick of the term the calendar says has begun is dropped then
     * and never stored, so the table follows the calendar into the next term (iOS 4.2.6,
     * tigerduck-app#1200, #1202). The rules are ClassTableTermPick's, under ClassTableTermPickTest.
     */
    @Test
    fun `the class table keeps to the calendar's current term and drops a pick of the begun one on each reload`() {
        val text = source().joinToString("\n")
        assertTrue(
            "the table no longer opens on the stored pick, else the calendar's current term",
            "ClassTableTermPick.opening(appPreferences.school.classTableSelectedSemester.get(), courseService.currentSemesterCode(), semesterCatalog.availableSemesters())" in text,
        )
        assertFalse("the table reads course selection's newest term again", "availableSemesters().firstOrNull()" in text)
        assertCalls(
            "followSelectedSemester",
            "ClassTableTermPick.stored(pick.get(), courseService.confirmedSemesterCode())",
            "ClassTableTermPick.follow(pick.get(), courseService.currentSemesterCode(), semesterCatalog.availableSemesters(), _currentSemester.value)",
        )
        for (name in listOf("loadNow", "fetchData")) assertCalls(name, "followSelectedSemester()")
        assertTrue(
            "a new current term no longer moves an unpicked table once the page's load is done",
            Regex("""currentTerm\.drop\(1\)\.collect \{\s*loadJob\?\.join\(\)\s*if \(hasLoaded && authService\.authState\.value && followSelectedSemester\(\)\)""")
                .containsMatchIn(text),
        )
        val pick = body("setSemester")
        val stores = pick.indexOf("classTableSelectedSemester.set(ClassTableTermPick.stored(code, courseService.confirmedSemesterCode()), signInNow())")
        assertTrue("setSemester no longer stores a pick of the term on screen", stores in 0 until pick.indexOf("if (code == _currentSemester.value) return"))
        assertTrue("a pick on someone else's class table is stored no more", stores in 0 until pick.indexOf("if (isShowingSomeoneElse)"))
        assertCalls("followShownTable", "nextDisplayedTable(_displayed.value, tables, wanted)", "followSelectedSemester()")
        assertCalls("semesterOptions", "ClassTableTermPick.options(semesterCatalog.availableSemesters(), courseService.currentSemesterCode(), selected)")
        val follow = body("followSelectedSemester")
        assertTrue(
            "a reload no longer puts the current term in the picker whether the table moves or not",
            follow.indexOf("_availableSemesters.value = semesterOptions(") in 0 until follow.indexOf("?: return false"),
        )
        assertTrue(
            "the current term is no longer read again on Taipei's dated day, which a debug clock move changes",
            "combine(academicCalendar.calendar, ClassTableSelection.days(clockRestarts))" in text,
        )
        assertTrue("the clubs no longer follow the calendar's current term", "shownTableOf(courses, semester, semesters, tables, displayed, current, " in text)
        assertTrue("the grid no longer draws the withdrawn courses of its own term, named as the others", "current, resolveCustomNames(withdrawn.on(semester)))" in text)
        assertTrue(
            "the withdrawn courses no longer follow the switch, the term, or the abbreviations",
            "withdrawnRows.shown(_currentSemester, showsWithdrawn)" in text &&
                "withdrawnRows.lookUpShown(_currentSemester, showsWithdrawn, _isLoading, appPreferences.courseLabelsChanged, " in text,
        )
        val screen = source("src/main/java/org/ntust/app/tigerduck/ui/screen/classtable/ClassTableScreen.kt").joinToString("\n")
        assertTrue(
            "Subscribe to Clubs is no longer offered on the term clubs are drawn on alone",
            "onSubscribeClubs = { close(); clubSheets.subscribing = true }.takeIf { shown.onClubTerm }," in screen,
        )
    }

    /** As iOS ClassTableShareModel(selecting:): the share sheet opens on the user's own term on screen. */
    @Test
    fun `the share sheet opens on the term the class table shows`() {
        val overlays = source("src/main/java/org/ntust/app/tigerduck/ui/navigation/ClassTableOverlays.kt").joinToString("\n")
        assertTrue(
            "the share sheet no longer opens on the class table's term",
            "ClassTableShare(studentId, terms, exported, shown = classTable.currentSemester.value)" in overlays,
        )
    }
}
