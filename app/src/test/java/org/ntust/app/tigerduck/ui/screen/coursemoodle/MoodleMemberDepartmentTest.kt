package org.ntust.app.tigerduck.ui.screen.coursemoodle

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.R
import org.ntust.app.tigerduck.data.moodle.MoodleCacheContext
import org.ntust.app.tigerduck.data.moodle.MoodleCachePort
import org.ntust.app.tigerduck.data.moodle.MoodleCourseStore
import org.ntust.app.tigerduck.data.moodle.MoodleDepartment
import org.ntust.app.tigerduck.network.model.moodle.MoodleCourseSummary
import org.ntust.app.tigerduck.network.model.moodle.MoodleDiscussion
import org.ntust.app.tigerduck.network.model.moodle.MoodleFile
import org.ntust.app.tigerduck.network.model.moodle.MoodleForum
import org.ntust.app.tigerduck.network.model.moodle.MoodleGradeItem
import org.ntust.app.tigerduck.network.model.moodle.MoodleMember
import org.ntust.app.tigerduck.network.model.moodle.MoodleMemberList
import org.ntust.app.tigerduck.network.model.moodle.MoodleMemberRole
import org.ntust.app.tigerduck.network.moodle.MoodleCourseApi
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.lang.reflect.Type

/**
 * A member's department comes from the department code in their student ID (#697), never from
 * Moodle's `department` field, which NTUST fills for the account alone and with the degree level:
 * the member's page names it in full, the list in short, and the search matches what the list shows.
 * The account's own is the school's word, and everyone else's shows only while guesses do (tigerduck-app#1318).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class MoodleMemberDepartmentTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun tearDown() = scope.cancel()

    private fun student(id: Int, fullName: String) = MoodleMember(
        id = id, fullName = fullName, idNumber = null, email = null,
        groups = emptyList(), roles = listOf(MoodleMemberRole("student", "", 0)), pictureUrl = null,
        description = "", interests = emptyList(), fields = emptyList(),
    )

    private fun api(members: List<MoodleMember>) = object : MoodleCourseApi {
        override suspend fun functions() = setOf(MoodleCourseApi.MEMBERS_FUNCTION)
        override suspend fun forums(courseIds: List<Int>) = emptyList<MoodleForum>()
        override suspend fun discussions(forumId: Int, page: Int) = emptyList<MoodleDiscussion>()
        override suspend fun markViewed(discussionId: Int, isCurrent: () -> Boolean) = Unit
        override suspend fun members(courseId: Int) = MoodleMemberList(0, members)
        override suspend fun picture(url: String) = ByteArray(0)
        override suspend fun gradeItems(courseId: Int) = emptyList<MoodleGradeItem>()
        override suspend fun summary(courseId: Int) = MoodleCourseSummary.EMPTY
        override suspend fun download(file: MoodleFile, target: java.io.File, maxBytes: Long, progress: (Float) -> Unit) = Unit
    }

    private val cache = object : MoodleCachePort {
        override suspend fun <T> load(type: Type, name: String): Pair<T, Long>? = null
        override suspend fun save(value: Any, fetchedAtMs: Long, name: String) = Unit
    }

    private fun stateDescription(value: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, value)

    @Test
    fun `the members request does not ask Moodle for its department field`() {
        assertFalse(MoodleCourseApi.MEMBER_FIELDS, "department" in MoodleCourseApi.MEMBER_FIELDS.split(","))
    }

    @Test
    fun `every department the app knows has a name for the page and one for the list, its key's`() {
        fun res(name: String) = R.string::class.java.getField(name).getInt(null)
        assertEquals(34, MoodleDepartment.keys.size)
        for (key in MoodleDepartment.keys) {
            assertEquals(key, res("course_member_department_$key"), departmentNameRes(key, short = false))
            assertEquals(key, res("course_member_department_${key}_short"), departmentNameRes(key, short = true))
        }
        assertNull(departmentNameRes("zz", short = false))
        assertNull(departmentNameRes("zz", short = true))
    }

    @Test
    fun `the page names the department in full from the ID`() {
        val members = listOf(
            student(1, "B00015001 @ Amy"),
            student(2, "M00015002 @ Max"),
            student(3, "M00035003 @ Uma"),
        )
        var rows: Map<Int, List<MemberRow>> = emptyMap()
        composeRule.setContent {
            val shown = memberDepartments(null, showsGuesses = true)
            rows = members.associate { it.id to memberRows(it, shown.of(it, isMe = false)?.full) }
        }
        composeRule.waitForIdle()

        val studentId = composeRule.activity.getString(R.string.sign_in_student_id)
        val department = composeRule.activity.getString(R.string.course_member_department)
        assertEquals(
            listOf(
                MemberRow(studentId, "B00015001"),
                MemberRow(department, "Department of Computer Science and Information Engineering"),
            ),
            rows[1],
        )
        assertEquals(
            "a master's ID names its department too",
            listOf(
                MemberRow(studentId, "M00015002"),
                MemberRow(department, "Department of Computer Science and Information Engineering"),
            ),
            rows[2],
        )
        assertEquals("a code the app does not know", listOf(MemberRow(studentId, "M00035003")), rows[3])
    }

    @Test
    fun `the list shows the short name beside the ID, and the search matches it`() {
        val members = listOf(student(1, "B00015001 @ Amy"), student(2, "B00000002 @ Bob"), student(3, "D00015003 @ Dee"))
        val store = MoodleCourseStore(5, emptyList(), emptyList(), api(members), MoodleCacheContext("B1", cache, { true }), scope)
        var query by mutableStateOf("")
        composeRule.setContent {
            MembersList(store = store, query = query, onQueryChange = { query = it }, onOpen = {}, departments = memberDepartments(null, showsGuesses = true))
        }
        composeRule.waitUntil(5_000) { store.members.value?.members?.size == 3 }
        composeRule.waitForIdle()

        composeRule.onNode(hasContentDescription("Amy"))
            .assert(stateDescription("B00015001 · Computer Science and Information Engineering"))
        composeRule.onNode(hasContentDescription("Bob")).assert(stateDescription("B00000002"))
        composeRule.onNode(hasContentDescription("Dee"))
            .assert(stateDescription("D00015003 · Computer Science and Information Engineering"))

        query = "computer science"
        composeRule.waitForIdle()
        composeRule.onNode(hasContentDescription("Amy")).assertExists()
        composeRule.onNode(hasContentDescription("Bob")).assertDoesNotExist()
    }

    @Test
    fun `a lowercase own idnumber displays in uppercase in both the list and the member page`() {
        val me = student(1, "B00015001 @ Amy").copy(idNumber = "b00015001")
        val store = MoodleCourseStore(5, emptyList(), emptyList(), api(listOf(me)), MoodleCacheContext("B1", cache, { true }), scope)
        var pageRows: List<MemberRow> = emptyList()
        composeRule.setContent {
            val shown = memberDepartments(null, showsGuesses = true)
            pageRows = memberRows(me, shown.of(me, isMe = true)?.full)
            MembersList(store = store, query = "", onQueryChange = {}, onOpen = {}, departments = shown)
        }
        composeRule.waitUntil(5_000) { store.members.value?.members?.size == 1 }
        composeRule.waitForIdle()

        val studentIdLabel = composeRule.activity.getString(R.string.sign_in_student_id)
        assertEquals(MemberRow(studentIdLabel, "B00015001"), pageRows.first())
        composeRule.onNode(hasContentDescription("Amy"))
            .assert(stateDescription("B00015001 · Computer Science and Information Engineering"))
    }

    @Test
    fun `the own row shows the school's department, and only guesses fill in for it or for anyone else`() {
        val me = student(1, "B00015001 @ Amy")
        val classmate = student(2, "B00001002 @ Bob")
        val shown = mutableMapOf<Pair<String?, Boolean>, List<String?>>()
        composeRule.setContent {
            for (school in listOf("電機工程系", "新設立的系", null)) for (guesses in listOf(false, true)) {
                val departments = memberDepartments(school, guesses)
                shown[school to guesses] = listOf(departments.of(me, isMe = true)?.short, departments.of(classmate, isMe = false)?.short)
            }
        }
        composeRule.waitForIdle()
        fun short(key: String) = composeRule.activity.getString(departmentNameRes(key, short = true)!!)

        assertEquals(listOf(short("ee"), null), shown["電機工程系" to false])
        assertEquals(listOf(short("ee"), short("im")), shown["電機工程系" to true])
        assertEquals(listOf("新設立的系", null), shown["新設立的系" to false])
        assertEquals(listOf(null, null), shown[null to false])
        assertEquals(listOf(short("cs"), short("im")), shown[null to true])
    }

    @Test
    fun `the school's name for a department finds it, whatever language the app is in`() {
        assertEquals("cs", departmentKeyOf("資訊工程系", composeRule.activity))
        assertEquals("ba", departmentKeyOf("企業管理系", composeRule.activity))
        assertNull(departmentKeyOf("Computer Science", composeRule.activity))
    }
}
