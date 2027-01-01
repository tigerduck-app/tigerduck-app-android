package org.ntust.app.tigerduck.network.moodle

import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.ast.getTextInNode
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.parser.CancellationToken
import org.intellij.markdown.parser.MarkdownParser
import org.junit.Assert.assertEquals
import org.junit.Test

/** Moodle's bold and italics, which the renderer's own parser must find, whatever stands at their edges. */
class MoodleEmphasisTest {

    /** [html] becomes [markdown], in which the renderer finds [styled], each `b:` or `i:` and its source. */
    private fun check(html: String, markdown: String, vararg styled: String) {
        val written = MoodleHtmlText.markdown(html)
        assertEquals(html, markdown, written)
        assertEquals(html, styled.toList(), styledIn(written))
    }

    private fun styledIn(markdown: CharSequence): List<String> {
        val found = mutableListOf<String>()
        fun visit(node: ASTNode) {
            val text = node.getTextInNode(markdown).toString()
            when (node.type) {
                MarkdownElementTypes.STRONG -> found += "b:" + text.removeSurrounding("**")
                MarkdownElementTypes.EMPH -> found += "i:" + text.removeSurrounding("*")
            }
            node.children.forEach(::visit)
        }
        visit(MarkdownParser(GFMFlavourDescriptor(), true, CancellationToken.NonCancellable).buildMarkdownTreeFromString(markdown))
        return found
    }

    @Test
    fun `punctuation at an edge beside a letter or digit is spaced off it`() {
        check("<p><strong>注意：</strong>請帶筆</p>", "**注意：** 請帶筆", "b:注意：")
        check("<p>請看<b>「附件」</b>說明</p>", "請看 **「附件」** 說明", "b:「附件」")
        check("<p><b>Deadline:</b>10/31</p>", "**Deadline:** 10/31", "b:Deadline:")
        check("<p>see<b>(a)</b>now</p>", "see **(a)** now", "b:(a)")
        check("<p><em>注意：</em>請</p>", "*注意：* 請", "i:注意：")
        check("<p>x<i>\"y\"</i>z</p>", "x *\"y\"* z", "i:\"y\"")
        check("<p><span><b>注意：</b></span><span>請</span></p>", "**注意：** 請", "b:注意：")
        check("<p><b>[1]</b>見</p>", "**\\[1\\]** 見", "b:\\[1\\]")
        check("<p><i>a</i><b>（b）</b></p>", "*a* **（b）**", "i:a", "b:（b）")
    }

    @Test
    fun `marks that already work gain no space`() {
        check("<p>請<b>務必</b>出席</p>", "請**務必**出席", "b:務必")
        check("<p><b>重點</b>：時間</p>", "**重點**：時間", "b:重點")
        check("<p>（<b>免費</b>）</p>", "（**免費**）", "b:免費")
        check("<p><b>注意：</b>「請」</p>", "**注意：**「請」", "b:注意：")
        check("<p><b>Note:</b> read</p><p><b>End.</b></p>", "**Note:** read\n\n**End.**", "b:Note:", "b:End.")
        check("<p>un<i>believ</i>able</p>", "un*believ*able", "i:believ")
    }

    @Test
    fun `white space at an edge goes outside the marks`() {
        check("<p><strong>Deadline:&nbsp;</strong>10/31</p>", "**Deadline:**\u00A010/31", "b:Deadline:")
        check("<p>a<b>&nbsp; b</b></p>", "a\u00A0 **b**", "b:b")
        check("<p><strong>Title<br></strong>Text</p>", "**Title**  \nText", "b:Title")
        check("<p>a<b><br>b</b></p>", "a  \n**b**", "b:b")
        check("<p><strong>Title<br></strong></p>", "**Title**", "b:Title")
        check("<ul><li><b>Title:<br></b>text</li></ul>", "- **Title:**  \n  text", "b:Title:")
        check("<p><i><b>a </b></i>b</p>", "***a*** b", "i:**a**", "b:a")
    }

    @Test
    fun `a line that starts after a bold line break is still escaped`() {
        check("<p><b>Bring:<br></b>- a pen</p>", "**Bring:**  \n\\- a pen", "b:Bring:")
    }

    @Test
    fun `bold and italics within each other both show`() {
        check("<p><i>a <b>b</b></i></p>", "*a **b***", "i:a **b**", "b:b")
        check("<p><i><b>注意：</b>請</i>看</p>", "***注意：** 請*看", "i:**注意：** 請", "b:注意：")
        check("<p><b>請<i>「看」</i></b>這</p>", "**請 *「看」*** 這", "b:請 *「看」*", "i:「看」")
        check("<p><b><i>注意：</i></b>請</p>", "***注意：*** 請", "i:**注意：**", "b:注意：")
    }

    @Test
    fun `marks that meet or repeat do not run together`() {
        check("<p><b>注意</b><b>事項</b></p>", "**注意事項**", "b:注意事項")
        check("<p><b><i>a</i></b><b><i>b</i></b></p>", "***ab***", "i:**ab**", "b:ab")
        check("<p><strong>a <b>b</b> c</strong></p>", "**a b c**", "b:a b c")
        check("<p><b>a</b><i>b</i></p>", "**a** *b*", "b:a", "i:b")
    }

    @Test
    fun `empty marks write nothing`() {
        check("<p>a<b></b>b<i> </i>c<b><br></b>d</p>", "ab c  \nd")
        check("<p>a<b>&nbsp;</b>b<b><i></i></b></p>", "a\u00A0b")
    }

    @Test
    fun `marks around and inside links show, and the link's address stays`() {
        val url = "https://example.com/a**b**：c"
        check("<p><b><a href=\"https://example.com/a\">文件</a></b>請看</p>", "**[文件](https://example.com/a)** 請看", "b:[文件](https://example.com/a)")
        check("<p>請看<a href=\"https://example.com/a\"><b>文件：</b></a>請</p>", "請看[**文件：**](https://example.com/a)請", "b:文件：")
        check("<p><b>見<a href=\"https://example.com/a\"><b>文件</b></a></b></p>", "**見[文件](https://example.com/a)**", "b:見[文件](https://example.com/a)")
        assertEquals("[x]($url)", MoodleHtmlText.markdown("<a href=\"$url\">x</a>"))
    }

    @Test
    fun `code stays as it is, with marks around it`() {
        check("<p>用<code>**a：**b</code>寫</p>", "用`**a：**b`寫")
        check("<p><b><code>x</code></b>請</p>", "**`x`** 請", "b:`x`")
        check("<pre>**注意：**請</pre>", "```\n**注意：**請\n```")
    }

    @Test
    fun `typed asterisks beside marks stay text`() {
        check("<p>*<b>必填</b>*</p>", "\\***必填**\\*", "b:必填")
        check("<p><b>*必填*</b>欄</p>", "**\\*必填**\\*欄", "b:\\*必填")
        check("<p><i><b>姓名* </b></i>：</p>", "***姓名***\\* ：", "i:**姓名**", "b:姓名")
        check("<p><b>*</b>必填</p>", "\\*必填")
    }

    @Test
    fun `table cells and headings are fixed up too`() {
        assertEquals(
            "**時間：** 十點 · b",
            MoodleHtmlText.markdown("<table><tr><td><b>時間：<br></b>十點</td><td>b</td></tr></table>", style = MoodleHtmlText.Style.PAGE_TEXT),
        )
        check("<h3><b>公告：</b>停課</h3>", "### **公告：** 停課", "b:公告：")
    }
}
