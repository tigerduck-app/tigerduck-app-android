package org.ntust.app.tigerduck.penpal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * The pen pal routes' JSON (`docs/api-v4.md`, "Pen pals"), read as iOS's `PenPalAPI` reads it:
 * every field the contract names, the pause read tolerantly, unknown fields ignored, and anything
 * else of the wrong shape unreadable as a whole.
 */
class PenPalWireTest {

    private val pairing = "0b6f2b0e-52c7-4b0c-9e0f-6a1f4c1d2e3f"
    private val code = "7K2M9XQ4T8RWN6C3HVPJ5YDA0B"

    private fun penPal(
        id: String = "\"$pairing\"",
        extra: String = """, "paused": true, "paused_by": "them",
            "versions": {"class_table": "a1", "clubs": "0", "assignments": "0"}""",
        leaveOut: String? = null,
    ): String {
        val fields = linkedMapOf(
            "id" to id,
            "student_id" to "\"B11234568\"",
            "name" to "\"王小明\"",
            "paired_at" to "\"2026-12-09T01:45:00.123456+00:00\"",
            "allows_me" to """{"live_class_table": true, "clubs": false, "assignments": false}""",
            "i_allow" to """{"live_class_table": true, "clubs": true, "assignments": false}""",
        )
        leaveOut?.let(fields::remove)
        return fields.entries.joinToString(", ", "{", "$extra}") { (key, value) -> "\"$key\": $value" }
    }

    private fun list(vararg penPals: String, tail: String = """, "last_sharing_device": true""") =
        """{"pen_pals": [${penPals.joinToString()}], "version": "v1"$tail}"""

    @Test
    fun `the list reads every field the contract names`() {
        val read = PenPalWire.list(list(penPal()))

        assertEquals(
            PenPalList(
                penPals = listOf(
                    ListedPenPal(
                        id = pairing,
                        studentId = "B11234568",
                        name = "王小明",
                        pairedAt = Instant.parse("2026-12-09T01:45:00.123456Z"),
                        allowsMe = PenPalAllows(liveClassTable = true, clubs = false, assignments = false),
                        iAllow = PenPalAllows(liveClassTable = true, clubs = true, assignments = false),
                        paused = true,
                        pausedBy = PausedBy.THEM,
                        versions = PenPalVersions("a1", PenPalVersions.REFUSED, PenPalVersions.REFUSED),
                    ),
                ),
                lastSharingDevice = true,
                version = "v1",
            ),
            read,
        )
    }

    @Test
    fun `a pairing's own answer reads as not paused, with no versions`() {
        val read = PenPalWire.penPal(penPal(extra = ""))

        assertFalse(read.paused)
        assertNull(read.pausedBy)
        assertNull(read.versions)
    }

    @Test
    fun `a pause by someone this build does not know reads as none`() {
        assertNull(PenPalWire.penPal(penPal(extra = """, "paused": true, "paused_by": "someone"""")).pausedBy)
        assertNull(PenPalWire.penPal(penPal(extra = """, "paused": false, "paused_by": null""")).pausedBy)
        assertNull(PenPalWire.penPal(penPal(extra = """, "paused_by": 3""")).pausedBy)
        assertEquals(PausedBy.BOTH, PenPalWire.penPal(penPal(extra = """, "paused_by": "both"""")).pausedBy)
    }

    @Test
    fun `a session that names no device has no last sharing device`() {
        assertNull(PenPalWire.list(list(penPal(), tail = """, "last_sharing_device": null""")).lastSharingDevice)
        assertNull(PenPalWire.list(list(penPal(), tail = "")).lastSharingDevice)
        assertEquals(false, PenPalWire.list(list(tail = """, "last_sharing_device": false""")).lastSharingDevice)
    }

    @Test
    fun `fields this build does not know are ignored`() {
        val read = PenPalWire.list(
            """{"pen_pals": [${penPal(extra = """, "mood": {"x": 1}, "versions": {"class_table": "a", "clubs": "b", "assignments": "c", "notes": "d"}""")}],
               "version": "v2", "since": [1, 2]}""",
        )

        assertEquals(PenPalVersions("a", "b", "c"), read.penPals.single().versions)
    }

    @Test
    fun `a pairing id is kept in lower case`() {
        assertEquals(pairing, PenPalWire.penPal(penPal(id = "\"${pairing.uppercase()}\"")).id)
    }

    @Test
    fun `a pen pal missing a field the contract requires makes the whole list unreadable, as on iOS`() {
        // Dropping the one entry would read as an ended pairing, and a stored ETag would keep it so.
        for (field in listOf("id", "student_id", "paired_at", "allows_me", "i_allow")) {
            assertThrows(field, PenPalUnreadableException::class.java) {
                PenPalWire.list(list(penPal(), penPal(leaveOut = field)))
            }
        }
    }

    @Test
    fun `a pen pal of the wrong shape is unreadable`() {
        val wrong = listOf(
            penPal(id = "\"not-a-uuid\""),
            penPal(id = "\"$pairing/x\""),
            penPal(extra = """, "paused": "yes""""),
            penPal(extra = """, "versions": {"class_table": "a1"}"""),
            penPal().replace("\"王小明\"", "7"),
            penPal().replace("2026-12-09T01:45:00.123456+00:00", "2026-12-09T01:45:00"),
            penPal().replace("\"clubs\": true", "\"clubs\": \"true\""),
        )
        for (body in wrong) {
            assertThrows(body, PenPalUnreadableException::class.java) { PenPalWire.penPal(body) }
        }
        for (body in listOf("", "[]", "{", """{"pen_pals": {}, "version": "v1"}""", """{"pen_pals": []}""")) {
            assertThrows(body, PenPalUnreadableException::class.java) { PenPalWire.list(body) }
        }
    }

    @Test
    fun `only strict JSON reads, as iOS's parser reads it`() {
        val loose = listOf(
            """{"status":asked}""",
            """{'status':'asked'}""",
            """{"status"="asked"}""",
            """{"status":"asked";"student":null}""",
            "// a comment\n{\"status\":\"asked\"}",
            """{"status":"asked"} {}""",
            """{"status":"asked"}x""",
        )
        for (body in loose) {
            assertThrows(body, PenPalUnreadableException::class.java) { PenPalWire.codeState(body) }
        }
        assertEquals(PenPalCodeState.Status.ASKED, PenPalWire.codeState(" {\"status\": \"asked\"}\n").status)
    }

    @Test
    fun `a missing or null name reads as none`() {
        assertNull(PenPalWire.penPal(penPal(leaveOut = "name")).name)
        assertNull(PenPalWire.penPal(penPal().replace("\"王小明\"", "null")).name)
    }

    @Test
    fun `the class table tells the withdrawn courses apart, a term of them alone too, and has none where the backend sends none`() {
        val terms = PenPalWire.classTable(
            """{"terms": [{"semester": "1151", "courses": [], "withdrawn": [{"course_no": "CS3001301", "color": "#D35400"}, {"course_no": "MA1010001"}]},
               {"semester": "1142", "courses": [{"course_no": "EE1010002"}], "withdrawn": null}], "version": "a1"}""",
        ).terms

        assertEquals(listOf(listOf("CS3001301", "MA1010001"), emptyList()), terms.map { it.withdrawn })
        assertEquals(listOf(emptyList(), listOf("EE1010002")), terms.map { term -> term.courses.map { it.courseNo } })
    }

    @Test
    fun `the class table keeps a color that is null`() {
        val read = PenPalWire.classTable(
            """{"terms": [{"semester": "1151", "courses": [{"course_no": "CS3001301", "color": "#D35400"},
               {"course_no": "EE1010002", "color": null}, {"course_no": "MA1010001"}]}], "version": "a1"}""",
        )

        assertEquals(
            PenPalClassTable(
                listOf(
                    PenPalClassTable.Term(
                        "1151",
                        listOf(
                            PenPalClassTable.Course("CS3001301", "#D35400"),
                            PenPalClassTable.Course("EE1010002", null),
                            PenPalClassTable.Course("MA1010001", null),
                        ),
                    ),
                ),
                "a1",
            ),
            read,
        )
    }

    @Test
    fun `the clubs keep a color that is null`() {
        assertEquals(
            PenPalClubs(listOf(PenPalClub(93, "#2ECC71"), PenPalClub(94, null)), "b1"),
            PenPalWire.clubs("""{"clubs": [{"id": 93, "color": "#2ECC71"}, {"id": 94, "color": null}], "version": "b1"}"""),
        )
        assertThrows(PenPalUnreadableException::class.java) {
            PenPalWire.clubs("""{"clubs": [{"id": 9.5, "color": null}], "version": "b1"}""")
        }
    }

    @Test
    fun `an assignment's missing times stay missing`() {
        val read = PenPalWire.assignments(
            """{"assignments": [{"id": 4411, "semester": "1151", "course_no": "CS3001301", "title": "HW 3",
                "due_at": null, "cutoff_at": "2026-12-20T15:59:00+08:00", "description": "Read chapter 5.", "done": true}],
                "version": "c1"}""",
        )

        assertEquals(
            PenPalAssignments(
                listOf(
                    PenPalAssignment(
                        id = 4411,
                        semester = "1151",
                        courseNo = "CS3001301",
                        title = "HW 3",
                        dueAt = null,
                        cutoffAt = Instant.parse("2026-12-20T07:59:00Z"),
                        description = "Read chapter 5.",
                        done = true,
                    ),
                ),
                "c1",
            ),
            read,
        )
    }

    @Test
    fun `an issued code reads, and never prints its code`() {
        val issued = PenPalWire.issuedCode(
            """{"id": "${pairing.uppercase()}", "code": "$code", "link": "HTTPS://SHARE.TIGERDUCK.APP/PENPAL/$code",
                "expires_at": "2026-12-09T01:55:00.000001+00:00"}""",
        )

        assertEquals(
            IssuedPenPalCode(pairing, code, "HTTPS://SHARE.TIGERDUCK.APP/PENPAL/$code", Instant.parse("2026-12-09T01:55:00.000001Z")),
            issued,
        )
        assertFalse(issued.toString().contains(code))
    }

    @Test
    fun `a code's state reads each status, with its student and pen pal`() {
        val waiting = PenPalWire.codeState(
            """{"status": "waiting", "expires_at": "2026-12-09T01:55:00+00:00",
                "student": {"student_id": "B11234567", "name": null}, "pen_pal": null}""",
        )
        assertEquals(
            PenPalCodeState(
                PenPalCodeState.Status.WAITING,
                Instant.parse("2026-12-09T01:55:00Z"),
                PenPalStudent("B11234567", null),
                null,
            ),
            waiting,
        )

        val paired = PenPalWire.codeState("""{"status": "paired", "expires_at": null, "student": null, "pen_pal": ${penPal(extra = "")}}""")
        assertEquals(PenPalCodeState.Status.PAIRED, paired.status)
        assertNull(paired.expiresAt)
        assertEquals(pairing, paired.penPal?.id)

        for (status in PenPalCodeState.Status.entries) {
            assertEquals(status, PenPalWire.codeState("""{"status": "${status.wire}"}""").status)
        }
        assertThrows(PenPalUnreadableException::class.java) { PenPalWire.codeState("""{"status": "lost"}""") }
    }

    @Test
    fun `the inviter answer is the code's owner`() {
        assertEquals(
            PenPalStudent("B11300000", "陳怡君"),
            PenPalWire.inviter("""{"student": {"student_id": "B11300000", "name": "陳怡君"}}"""),
        )
    }

    @Test
    fun `a switch change names only the switch it sets`() {
        assertEquals("""{"allow":{"clubs":true}}""", PenPalWire.allowBody(PenPalAllowChange.of(PenPalShared.CLUBS, true)).toString())
        assertEquals(
            """{"allow":{"live_class_table":false}}""",
            PenPalWire.allowBody(PenPalAllowChange.of(PenPalShared.CLASS_TABLE, false)).toString(),
        )
        assertEquals(
            """{"allow":{"live_class_table":true,"clubs":false,"assignments":true}}""",
            PenPalWire.allowBody(PenPalAllowChange(liveClassTable = true, clubs = false, assignments = true)).toString(),
        )
    }

    @Test
    fun `a code goes in a body of its own`() {
        assertEquals("""{"code":"$code"}""", PenPalWire.codeBody(code).toString())
    }

    @Test
    fun `the switches and versions answer by what is shared`() {
        val allows = PenPalAllows(liveClassTable = true, clubs = false, assignments = false)
        val versions = PenPalVersions("a", "b", "c")

        assertTrue(allows[PenPalShared.CLASS_TABLE])
        assertEquals(allows.copy(assignments = true), allows.with(PenPalShared.ASSIGNMENTS, true))
        assertEquals(listOf("a", "b", "c"), PenPalShared.entries.map { versions[it] })
        assertEquals(PenPalAllowChange(assignments = false), PenPalAllowChange.of(PenPalShared.ASSIGNMENTS, false))
    }

    @Test
    fun `a student is labeled by name and ID, and nicknamed by name, else ID`() {
        assertEquals("王小明 B11234568", PenPalStudent("B11234568", "王小明").label)
        assertEquals("B11234568", PenPalStudent("B11234568", null).label)
        assertEquals("B11234568", PenPalStudent("B11234568", "").label)
        assertEquals("王小明", PenPalStudent.defaultNickname("王小明", "B11234568"))
        assertEquals("B11234568", PenPalStudent.defaultNickname("", "B11234568"))
        assertEquals("", PenPalStudent.defaultNickname(null, null))
    }

    @Test
    fun `refusals and pauses are read by their wire names`() {
        assertEquals(PenPalRefusal.TOO_MANY_CODES, PenPalRefusal.of("too_many_pen_pal_codes"))
        assertNull(PenPalRefusal.of("internal_error"))
        assertNull(PenPalRefusal.of(null))
        assertEquals(PausedBy.ME, PausedBy.of("me"))
        assertNull(PausedBy.of("Me"))
    }
}
