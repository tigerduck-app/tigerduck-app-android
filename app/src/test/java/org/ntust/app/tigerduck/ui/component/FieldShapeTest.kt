package org.ntust.app.tigerduck.ui.component

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

/**
 * Every box to type in is a pill ([FieldShape]), one that grows past a line the large rounded
 * [MultilineFieldShape], and so are the What's New demos' mock fields.
 */
class FieldShapeTest {

    private fun corner(shape: androidx.compose.ui.graphics.Shape, height: Float): Float =
        (shape.createOutline(Size(300f, height), LayoutDirection.Ltr, Density(1f)) as Outline.Rounded).roundRect.topLeftCornerRadius.x

    @Test
    fun `a field is a pill, its ends as round as it is tall, and a tall one has Material's large corners`() {
        for (height in listOf(40f, 56f)) assertEquals(height / 2, corner(FieldShape, height), 0.01f)
        assertEquals(16f, corner(MultilineFieldShape, 240f), 0.01f)
    }

    /** One text field's call: where it is, which it is, and its arguments, its decoration among them. */
    private class Field(val where: String, val kind: String, val args: String, val before: String)

    /** Every call of a text field, or of a decoration box a custom field draws itself in, under [root]. */
    private fun fields(root: File): List<Field> = root.walk()
        // The app's field itself, whose callers name its shape.
        .filter { it.extension == "kt" && it.name != "TigerDuckTextField.kt" }
        .flatMap { file ->
        val text = file.readText()
        FIELD.findAll(text).mapNotNull { match ->
            val lineStart = text.lastIndexOf('\n', match.range.first) + 1
            val head = text.substring(lineStart, match.range.first).trim()
            if (head.startsWith("//") || head.startsWith("*") || head.startsWith("import") || "fun " in head) return@mapNotNull null
            var depth = 1
            var end = match.range.last + 1
            while (depth > 0) {
                when (text[end]) {
                    '(' -> depth++
                    ')' -> depth--
                }
                end++
            }
            // A decorator's call goes on into the decoration it draws around its field.
            if (match.groupValues[1] == "decorator" && text.startsWith(").Decoration {", end - 1)) {
                depth = 1
                end += ".Decoration {".length
                while (depth > 0) {
                    when (text[end]) {
                        '{' -> depth++
                        '}' -> depth--
                    }
                    end++
                }
            }
            val line = text.substring(0, match.range.first).count { it == '\n' } + 1
            val fnStart = text.lastIndexOf("fun ", match.range.first).coerceAtLeast(0)
            Field("${file.name}:$line", match.groupValues[1], text.substring(match.range.last + 1, end), text.substring(fnStart, match.range.first))
        }.toList()
    }.toList()

    @Test
    fun `every text field in the app is drawn in a shared field shape, a tall one in the large rounded one`() {
        val fields = fields(File("src/main/java/org/ntust/app/tigerduck"))
        // The ones this test was written against, so it cannot pass by finding none: the nickname of
        // an imported class table, the mail's body and recipients, a sign-in's account and password.
        val where = fields.map { it.where.substringBefore(':') }.toSet()
        for (known in listOf(
            "ClassTableImportHost.kt", "SchoolMailComposeScreen.kt", "MailRecipientTokenField.kt", "OutlinedAccountIdField.kt",
            "LoginSheet.kt", "SettingsSearchBar.kt", "LanguagePickerScreen.kt", "ServerFailureDebugScreen.kt",
        )) assertTrue("$known has no field this test sees", known in where)
        assertTrue("only ${fields.size} fields", fields.size >= 38)
        val excepted = mutableSetOf<Excepted>()
        for (field in fields) {
            // A BasicTextField drawn inside a container of its own takes the shape on that container.
            val shapes = if (field.kind == "BasicTextField" && !SHAPE.containsMatchIn(field.args)) field.before else field.args
            val exception = EXCEPTIONS.firstOrNull { it.file == field.where.substringBefore(':') && it.marker in field.args }
            if (exception != null) excepted += exception
            shapeProblem(field.args, shapes, exception != null, oneLine = field.kind in ONE_LINE)?.let { fail("${field.where}: $it") }
        }
        assertEquals("every exception names a field", EXCEPTIONS.toSet(), excepted)
    }

    @Test
    fun `a field is a pill only where it keeps to one line, whatever its arguments leave to the defaults`() {
        // A pill where it keeps to one line, by singleLine or by a maxLines of 1.
        assertEquals(null, shapeProblem("singleLine = true, shape = FieldShape"))
        assertEquals(null, shapeProblem("singleLine = true, maxLines = 1, shape = FieldShape"))
        assertEquals(null, shapeProblem("maxLines = 1, shape = FieldShape"))
        assertEquals(null, shapeProblem("lineLimits = TextFieldLineLimits.SingleLine, shape = FieldShape"))
        // A password field is one line, whatever its arguments.
        assertEquals(null, shapeProblem("shape = FieldShape", oneLine = true))
        // Anything else can grow, the default included, so it is the rounded box.
        for (grows in listOf("singleLine = false, shape = FieldShape", "value = v, shape = FieldShape", "maxLines = 3, shape = FieldShape")) {
            assertTrue(grows, shapeProblem(grows)?.contains("MultilineFieldShape") == true)
        }
        assertEquals(null, shapeProblem("singleLine = false, shape = MultilineFieldShape"))
        assertEquals(null, shapeProblem("minLines = 10, shape = MultilineFieldShape"))
        // One line in the rounded box only by a named exception.
        assertTrue(shapeProblem("singleLine = true, shape = MultilineFieldShape")?.contains("FieldShape") == true)
        assertEquals(null, shapeProblem("singleLine = true, shape = MultilineFieldShape", excepted = true))
        assertTrue(shapeProblem("singleLine = true")?.contains("without") == true)
    }

    /**
     * What is wrong with a field's shape, from its [args] ([shapes] where the shape is named): none
     * named, or not the one for how many lines it keeps to; null for none. A field keeps to one line
     * where `singleLine = true` or its line limits are `TextFieldLineLimits.SingleLine`, or
     * `maxLines = 1` with no more `minLines`, or where it is [oneLine] whatever its arguments, as a
     * password field is; one that leaves them to the default grows, as Material's and the app's
     * fields do.
     */
    private fun shapeProblem(args: String, shapes: String = args, excepted: Boolean = false, oneLine: Boolean = false): String? {
        if (!SHAPE.containsMatchIn(shapes)) return "a field without FieldShape or MultilineFieldShape"
        val maxLines = Regex("""\bmaxLines\s*=\s*(\d+)""").find(args)?.groupValues?.get(1)?.toInt()
        val minLines = Regex("""\bminLines\s*=\s*(\d+)""").find(args)?.groupValues?.get(1)?.toInt() ?: 1
        val keepsToOneLine = oneLine || Regex("""\bsingleLine\s*=\s*true\b|\blineLimits\s*=\s*TextFieldLineLimits\.SingleLine\b""").containsMatchIn(args) ||
            (maxLines == 1 && minLines <= 1)
        return when {
            !keepsToOneLine || excepted -> if ("MultilineFieldShape" in shapes) null else "can grow past a line, or is excepted, so MultilineFieldShape"
            Regex("""(?<!Multiline)FieldShape\b""").containsMatchIn(shapes) -> null
            else -> "keeps to one line, so a pill, FieldShape"
        }
    }

    @Test
    fun `a pill's label and text are set in past its round end, at every height, so the label's gap falls on the straight top`() {
        // Material's 56dp, and taller as a larger text size makes it.
        for (height in listOf(56f, 64f, 80f, 96f)) {
            val radius = height / 2
            // How far below the top the pill's round end is at x, from its end.
            fun dip(x: Float) = radius - kotlin.math.sqrt(radius * radius - (radius - x).coerceAtLeast(0f).let { it * it })
            for ((leading, trailing) in listOf(false to false, false to true, true to false)) {
                val padding = FieldDefaults.contentPadding(FieldShape, leading, trailing, height.dp)
                val start = padding.calculateLeftPadding(LayoutDirection.Ltr).value
                val end = padding.calculateRightPadding(LayoutDirection.Ltr).value
                // The outline's gap for a floated label opens 4dp before the label: on the straight
                // top, and never nearer the end than 28dp.
                if (!leading) assertTrue("$height start $start", dip(start - 4f) < 0.05f && start >= 28f)
                if (!trailing) assertTrue("$height end $end", dip(end - 4f) < 0.05f && end >= 28f)
                // Beside an icon, Material's own 16dp, so the icon and the text keep their places.
                if (leading) assertEquals(16f, start, 0.01f)
                if (trailing) assertEquals(16f, end, 0.01f)
            }
            // The supporting text under a pill lines up with its text.
            val text = FieldDefaults.contentPadding(FieldShape, false, false, height.dp).calculateLeftPadding(LayoutDirection.Ltr)
            assertEquals(text.value, 16f + FieldDefaults.supportingInset(FieldShape, false, height.dp).value, 0.01f)
        }
        // The rounded box keeps Material's padding: its 16dp corners clear a label 16dp in.
        assertEquals(16f, FieldDefaults.contentPadding(MultilineFieldShape, false, false, 120.dp).calculateLeftPadding(LayoutDirection.Ltr).value, 0.01f)
    }

    @Test
    fun `a pill is as tall as Material's 56dp, or its text's line and padding at a larger text size`() {
        assertEquals(56f, FieldDefaults.pillHeight(24.dp).value, 0.01f)
        assertEquals(64f, FieldDefaults.pillHeight(32.dp).value, 0.01f)
        assertEquals(80f, FieldDefaults.pillHeight(48.dp).value, 0.01f)
        assertEquals(56f, FieldDefaults.pillHeight(16.dp).value, 0.01f)
    }

    @Test
    fun `every outlined field is the app's, which sets its label in, and a pill drawn by hand passes the same padding`() {
        val field = File("src/main/java/org/ntust/app/tigerduck/ui/component/TigerDuckTextField.kt").readText()
        assertTrue("TigerDuckTextField sets its label and text in", "FieldDefaults.contentPadding(shape" in field)
        val fields = fields(File("src/main/java/org/ntust/app/tigerduck"))
        for (field in fields) {
            assertTrue(
                "${field.where}: an OutlinedTextField, whose label's gap falls on a pill's curve; use TigerDuckTextField",
                field.kind != "OutlinedTextField",
            )
            if (field.kind in DECORATIONS && Regex("""(?<!Multiline)FieldShape\b""").containsMatchIn(field.args)) {
                assertTrue("${field.where}: a pill without FieldDefaults.contentPadding", "FieldDefaults.contentPadding" in field.args)
            }
        }
    }

    /** A one-line field that takes the rounded box on purpose: its [file], a [marker] in its arguments, and why. */
    private data class Excepted(val file: String, val marker: String, val why: String)

    @Test
    fun `the What's New demos draw their mock fields in the shape`() {
        val prompt = Regex("""R\.string\.\w*search_prompt|R\.string\.action_search\)""")
        val mocks = File("src/main/java/org/ntust/app/tigerduck/ui/screen/whatsnew").walk()
            .filter { it.extension == "kt" && prompt.containsMatchIn(it.readText()) }.toList()
        assertEquals(setOf("SettingsSearchPages.kt", "InformationSystemPages.kt", "ClubPages.kt"), mocks.map { it.name }.toSet())
        val shaped = Regex("""\bFieldShape\b|\bfieldOutline\(""")
        mocks.forEach { assertTrue("${it.name} draws a field without FieldShape", shaped.containsMatchIn(it.readText())) }
    }

    private companion object {
        val EXCEPTIONS = listOf(
            Excepted("MailRecipientTokenField.kt", "RecipientBubble", "its bubbles wrap onto more lines as recipients are added"),
            Excepted("SchoolMailComposeScreen.kt", "R.string.school_mail_subject", "consistency within the page: one box shape for the compose page"),
        )
        val FIELD = Regex(
            """\b(OutlinedTextField|TextField|BasicTextField|OutlinedSecureTextField|SecureTextField|DecorationBox|decorator|TigerDuckTextField|TigerDuckSecureTextField)\s*\(""",
        )

        /** The field kinds that are one line whatever their arguments say. */
        val ONE_LINE = setOf("SecureTextField", "OutlinedSecureTextField", "TigerDuckSecureTextField")

        /** A field's outline and label drawn around a text field of its own. */
        val DECORATIONS = setOf("DecorationBox", "decorator")
        val SHAPE = Regex("""\b(Multiline)?FieldShape\b""")
    }
}
