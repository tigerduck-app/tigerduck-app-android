package org.ntust.app.tigerduck.mail.mime

import org.junit.Assert.assertEquals
import org.junit.Test

class EncodedWordsTest {
    @Test
    fun `base64 UTF-8 word`() {
        assertEquals("中文", EncodedWords.decode("=?UTF-8?B?5Lit5paH?="))
    }

    @Test
    fun `Q-encoded big5 word decodes through Big5-HKSCS`() {
        assertEquals("中文", EncodedWords.decode("=?big5?Q?=A4=A4=A4=E5?="))
    }

    @Test
    fun `whitespace between adjacent words is dropped and plain text is kept`() {
        assertEquals("中文", EncodedWords.decode("=?UTF-8?B?5Lit?= =?UTF-8?B?5paH?="))
        assertEquals("Re: 中文 test", EncodedWords.decode("Re: =?UTF-8?B?5Lit5paH?= test"))
    }

    @Test
    fun `folded headers are unfolded and underscores are spaces in Q`() {
        assertEquals("a b c", EncodedWords.decode("=?UTF-8?Q?a_b?=\r\n c"))
    }

    @Test
    fun `a us-ascii word carrying UTF-8 decodes as UTF-8`() {
        // "中文" in UTF-8, labeled us-ascii the way Mail2000 does.
        assertEquals("中文", EncodedWords.decode("=?us-ascii?B?5Lit5paH?="))
        assertEquals("中文", EncodedWords.decode("=?US-ASCII?Q?=E4=B8=AD=E6=96=87?="))
    }

    @Test
    fun `a broken word is left as written`() {
        assertEquals("=?UTF-8?B?@@@?=", EncodedWords.decode("=?UTF-8?B?@@@?="))
    }

    @Test
    fun `a character split between two words is put together again`() {
        // "單一簽入" and "若為本人", each cut inside a character, as the school's sign-in notices are.
        assertEquals("單一簽入", EncodedWords.decode("=?utf-8?B?5Zau5LiA57A=?= =?utf-8?B?veWFpQ==?="))
        assertEquals("若為本人", EncodedWords.decode("=?utf-8?Q?=E8=8B=A5=E7=82=BA=E6=9C?=\r\n =?UTF-8?Q?=AC=E4=BA=BA?="))
        // One half in each of the two encodings, and a Big5 character in two halves.
        assertEquals("單一簽入", EncodedWords.decode("=?utf-8?B?5Zau5LiA57A=?= =?utf-8?Q?=BD=E5=85=A5?="))
        assertEquals("中文", EncodedWords.decode("=?big5?B?pKSk?= =?big5?B?5Q==?="))
    }

    @Test
    fun `words that each say their own byte order are read by it, and one that says none by the last`() {
        assertEquals("AB", EncodedWords.decode("=?UTF-16?Q?=FE=FF=00=41?= =?UTF-16?Q?=FF=FE=42=00?="))
        assertEquals("AB", EncodedWords.decode("=?UTF-16?Q?=FF=FE=41=00=42?= =?UTF-16?Q?=00?="))
    }

    @Test
    fun `words of two charsets, and words with text between them, stay apart`() {
        assertEquals("中文中文", EncodedWords.decode("=?big5?B?pKSk5Q==?= =?UTF-8?B?5Lit5paH?="))
        assertEquals("中 - 文", EncodedWords.decode("=?UTF-8?B?5Lit?= - =?UTF-8?B?5paH?="))
        // Each of them in Japanese starts in ASCII and ends in it.
        assertEquals("日本", EncodedWords.decode("=?ISO-2022-JP?B?GyRCRnwbKEI=?= =?ISO-2022-JP?B?GyRCS1wbKEI=?="))
    }

    @Test
    fun `a broken word between two others leaves them as they are`() {
        assertEquals("中=?UTF-8?B?@@@?=文", EncodedWords.decode("=?UTF-8?B?5Lit?= =?UTF-8?B?@@@?= =?UTF-8?B?5paH?="))
    }
}
