package org.ntust.app.tigerduck.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceLanguagesTest {

    @Test
    fun `a file's language is its name's, whatever the case`() {
        for ((name, language) in listOf(
            "main.c" to "c", "lib.RS" to "rust", "Makefile" to "makefile", "GNUmakefile" to "makefile", "Dockerfile" to "dockerfile",
            "notes.ipynb" to "json", "a.b.cpp" to "cpp", "data.xml" to "xml", "x.c++" to "cpp",
        )) {
            assertEquals(name, language, SourceLanguages.named(name))
        }
        for (name in listOf("readme.txt", "output", "data.zzzq", "slides.pdf", "c", "")) assertNull(name, SourceLanguages.named(name))
    }

    @Test
    fun `no web page or drawing is a language`() {
        for (extension in listOf("html", "htm", "xhtml", "xht", "xhtm", "shtml", "shtm", "mht", "mhtml", "webarchive", "svg", "svgz")) {
            assertNull(extension, SourceLanguages.named("page.$extension"))
        }
    }

    @Test
    fun `a dot m file is matlab unless it imports like objective-c`() {
        assertEquals("matlab", SourceLanguages.of("plot.m", "x = linspace(0, 1);\nplot(x)\n"))
        assertEquals("objectivec", SourceLanguages.of("App.m", "#import <Foundation/Foundation.h>\n@implementation A\n@end\n"))
        assertEquals("python", SourceLanguages.of("a.py", "#include"))
    }

    @Test
    fun `every language has a grammar`() {
        assertTrue(SourceLanguages.all.size > 45)
        assertEquals(emptyList<String>(), SourceLanguages.all.filter { !CodeHighlighter.knows(it) })
        assertFalse(CodeHighlighter.knows("html"))
    }
}
