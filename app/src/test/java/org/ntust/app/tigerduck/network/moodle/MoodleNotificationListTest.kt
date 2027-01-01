package org.ntust.app.tigerduck.network.moodle

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.ntust.app.tigerduck.network.MoodleWebserviceError
import org.ntust.app.tigerduck.network.moodle.MoodleNotification.Subject

class MoodleNotificationListTest {
    private fun parse(json: String) = MoodleNotificationList.parse(JsonParser.parseString(json))

    @Test
    fun `posts and grades are read, with ids as numbers or digits, and everything else is left out`() {
        val list = parse(
            """{"notifications": [
              {"id": 5, "component": "mod_forum", "contexturlname": "A &amp; B", "timecreated": 12, "read": false,
               "customdata": "{\"courseid\":7,\"instance\":501,\"discussionid\":30,\"postid\":31}"},
              {"id": 4, "component": "mod_forum", "customdata": "{\"instance\":\"502\",\"discussionid\":\"20\"}", "read": true},
              {"id": 3, "component": "mod_assign", "customdata": "{\"instance\":9,\"cmid\":90,\"messagetype\":\"feedbackavailable\"}"},
              {"id": 8, "component": "mod_assign", "customdata": "{\"instance\":9,\"cmid\":90,\"messagetype\":\"gradingstudentsubmission\"}"},
              {"id": 2, "component": "mod_forum", "customdata": null},
              {"id": 1, "component": "mod_forum", "customdata": "{\"instance\":501}"},
              {"id": 6, "component": "mod_forum", "customdata": "not json"},
              {"id": 7, "component": "mod_quiz", "customdata": "{\"instance\":501,\"discussionid\":30}"}
            ], "unreadcount": 0}""",
        )
        assertEquals(
            listOf(
                MoodleNotification(5, Subject.Discussion(30, forumId = 501), 7, "A & B", 12_000, isRead = false),
                MoodleNotification(4, Subject.Discussion(20, forumId = 502), null, "", 0, isRead = true),
                MoodleNotification(3, Subject.Graded(9, cmid = 90), null, "", 0, isRead = false),
            ),
            list,
        )
    }

    @Test
    fun `an answer that is no list is a failure, not an empty one`() {
        assertThrows(MoodleWebserviceError.MalformedResponse::class.java) { parse("{}") }
        assertEquals(emptyList<MoodleNotification>(), parse("""{"notifications": []}"""))
    }
}
