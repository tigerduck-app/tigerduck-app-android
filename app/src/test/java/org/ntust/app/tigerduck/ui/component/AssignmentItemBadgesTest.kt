package org.ntust.app.tigerduck.ui.component

import org.junit.Assert.assertEquals
import org.junit.Test
import org.ntust.app.tigerduck.data.model.AssignmentStatus

class AssignmentItemBadgesTest {

    @Test
    fun `overdue assignment marked completed shows overdue once above marked completed`() {
        assertEquals(
            listOf(AssignmentBadge.OVERDUE, AssignmentBadge.MARKED_COMPLETED),
            resolveAssignmentBadges(
                status = AssignmentStatus.OVERDUE_ACCEPTABLE,
                markedCompleted = true,
                isIgnored = false,
            ),
        )
    }

    @Test
    fun `overdue assignment ignored shows overdue once above ignored`() {
        assertEquals(
            listOf(AssignmentBadge.OVERDUE, AssignmentBadge.IGNORED),
            resolveAssignmentBadges(
                status = AssignmentStatus.OVERDUE_ACCEPTABLE,
                markedCompleted = false,
                isIgnored = true,
            ),
        )
    }

    @Test
    fun `overdue rejected assignment marked completed shows overdue rejected once`() {
        assertEquals(
            listOf(AssignmentBadge.OVERDUE_REJECTED, AssignmentBadge.MARKED_COMPLETED),
            resolveAssignmentBadges(
                status = AssignmentStatus.OVERDUE_REJECTED,
                markedCompleted = true,
                isIgnored = false,
            ),
        )
    }

    @Test
    fun `overdue rejected assignment ignored shows overdue rejected once`() {
        assertEquals(
            listOf(AssignmentBadge.OVERDUE_REJECTED, AssignmentBadge.IGNORED),
            resolveAssignmentBadges(
                status = AssignmentStatus.OVERDUE_REJECTED,
                markedCompleted = false,
                isIgnored = true,
            ),
        )
    }

    @Test
    fun `overdue without local marks shows single overdue badge`() {
        assertEquals(
            listOf(AssignmentBadge.OVERDUE),
            resolveAssignmentBadges(AssignmentStatus.OVERDUE_ACCEPTABLE, markedCompleted = false, isIgnored = false),
        )
        assertEquals(
            listOf(AssignmentBadge.OVERDUE_REJECTED),
            resolveAssignmentBadges(AssignmentStatus.OVERDUE_REJECTED, markedCompleted = false, isIgnored = false),
        )
    }

    @Test
    fun `pending assignment shows only local mark when set`() {
        assertEquals(
            emptyList<AssignmentBadge>(),
            resolveAssignmentBadges(AssignmentStatus.PENDING, markedCompleted = false, isIgnored = false),
        )
        assertEquals(
            listOf(AssignmentBadge.MARKED_COMPLETED),
            resolveAssignmentBadges(AssignmentStatus.PENDING, markedCompleted = true, isIgnored = false),
        )
        assertEquals(
            listOf(AssignmentBadge.IGNORED),
            resolveAssignmentBadges(AssignmentStatus.PENDING, markedCompleted = false, isIgnored = true),
        )
    }

    @Test
    fun `submitted assignment stacks local mark above moodle badge without duplicates`() {
        assertEquals(
            listOf(AssignmentBadge.SUBMITTED),
            resolveAssignmentBadges(AssignmentStatus.SUBMITTED, markedCompleted = false, isIgnored = false),
        )
        assertEquals(
            listOf(AssignmentBadge.MARKED_COMPLETED, AssignmentBadge.SUBMITTED),
            resolveAssignmentBadges(AssignmentStatus.SUBMITTED, markedCompleted = true, isIgnored = false),
        )
        assertEquals(
            listOf(AssignmentBadge.IGNORED, AssignmentBadge.SUBMITTED),
            resolveAssignmentBadges(AssignmentStatus.SUBMITTED, markedCompleted = false, isIgnored = true),
        )
        assertEquals(
            listOf(AssignmentBadge.MARKED_COMPLETED, AssignmentBadge.SUBMITTED_LATE),
            resolveAssignmentBadges(AssignmentStatus.SUBMITTED_LATE, markedCompleted = true, isIgnored = false),
        )
        assertEquals(
            listOf(AssignmentBadge.IGNORED, AssignmentBadge.SUBMITTED_LATE),
            resolveAssignmentBadges(AssignmentStatus.SUBMITTED_LATE, markedCompleted = false, isIgnored = true),
        )
    }
}
