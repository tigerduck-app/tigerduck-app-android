package org.ntust.app.tigerduck.ui.component

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import org.ntust.app.tigerduck.apphome.Greeting
import java.text.Normalizer

/**
 * A person's own picture, or a colored circle with the end of their name, as the iPhone's
 * `PersonAvatar` (tigerduck-app#1342). The circle is gray, with a figure, for one whose name nobody
 * gave. [studentId] picks the color, so a person has the same one on every page and on both phones.
 */
@Composable
internal fun PersonAvatar(name: String?, studentId: String?, size: Dp, picture: ImageBitmap? = null, modifier: Modifier = Modifier) {
    val circle = modifier.size(size).clip(CircleShape)
    if (picture != null) return Image(picture, contentDescription = null, circle, contentScale = ContentScale.Crop)
    val initials = name?.let { PersonInitials.of(it, short = size < PersonInitials.TWO_CHARACTER_SIZE) }
    val color = if (initials == null) NAMELESS else PersonInitials.color(name, studentId)
    Box(
        circle.background(Brush.verticalGradient(listOf(lerp(color, Color.White, 0.18f), color))).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        if (initials == null) {
            Icon(Icons.Filled.Person, contentDescription = null, Modifier.size(size * 0.6f), tint = Color.White)
        } else {
            Text(
                initials,
                fontSize = avatarLetterSize(size, if (initials.codePointCount(0, initials.length) > 1) 0.36f else 0.5f, LocalDensity.current),
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}

/** What stands for a person without a picture: a character or two of their name, and a color. */
internal object PersonInitials {
    /** Under this, two characters are too small to read. */
    val TWO_CHARACTER_SIZE = 30.dp

    /** The iPhone's `personColors` (`TigerDuckTheme.swift`). */
    private val COLORS = listOf(0xFF3498DB, 0xFFE67E22, 0xFF27AE60, 0xFF9B59B6, 0xFFFF6B6B, 0xFF16A085)

    /** The same on every page, however each spells the name. */
    fun color(name: String, studentId: String?): Color =
        Color(COLORS[(Greeting.fnv1a((studentId ?: name).uppercase()) % COLORS.size.toUInt()).toInt()])

    /**
     * The last two characters of a Chinese name, which are the given name, or the first letters of
     * the first and last words of another; the [short] form is the first character alone. Null for a
     * name of neither.
     */
    fun of(name: String, short: Boolean): String? {
        // A letter and the accents on it as one character, however the name was typed.
        val whole = Normalizer.normalize(name, Normalizer.Form.NFC)
        val characters = whole.codePoints().toArray()
        val ideographs = characters.filter(Character::isIdeographic)
        if (ideographs.isNotEmpty()) return (if (short) ideographs.take(1) else ideographs.takeLast(2)).joinToString("", transform = ::character)
        val words = whole.split(NEITHER_LETTER_NOR_DIGIT).filter { it.isNotEmpty() }
        val first = words.firstOrNull() ?: return null
        val letters = if (short || words.size == 1) listOf(first) else listOf(first, words.last())
        return letters.joinToString("") { character(it.codePointAt(0)) }.uppercase()
    }

    /** [codePoint] as text, without `Character.toString(int)`, which Android has from 13 on. */
    private fun character(codePoint: Int): String = String(Character.toChars(codePoint))

    private val NEITHER_LETTER_NOR_DIGIT = Regex("[^\\p{L}\\p{M}\\p{N}]+")
}

/**
 * The initials' size in an avatar of [size]: [part] of the circle, which does not grow with the
 * font size, so a large font does not push the letters out of it.
 */
internal fun avatarLetterSize(size: Dp, part: Float, density: Density): TextUnit = with(density) { (size * part).toSp() }

private val NAMELESS = Color(0xFF8E8E93)
