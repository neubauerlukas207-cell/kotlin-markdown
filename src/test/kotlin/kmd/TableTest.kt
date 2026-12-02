package kmd

import kmd.ast.Alignment
import kmd.ast.Code
import kmd.ast.Paragraph
import kmd.ast.Table
import kmd.ast.Text
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Tabulky podle GitHub Flavored Markdown (vlastní případy). */
class TableTest {
    @Test
    fun `basic table with alignment`() {
        val md =
            """
            | Jazyk | Rok | Hodnocení |
            |:------|:---:|----------:|
            | Kotlin | 2011 | **10** |
            """.trimIndent()
        val expected =
            """
            <table>
            <thead>
            <tr>
            <th align="left">Jazyk</th>
            <th align="center">Rok</th>
            <th align="right">Hodnocení</th>
            </tr>
            </thead>
            <tbody>
            <tr>
            <td align="left">Kotlin</td>
            <td align="center">2011</td>
            <td align="right"><strong>10</strong></td>
            </tr>
            </tbody>
            </table>

            """.trimIndent()
        assertEquals(expected, Markdown.toHtml(md))
    }

    @Test
    fun `header only table has no tbody`() {
        assertEquals(
            "<table>\n<thead>\n<tr>\n<th>a</th>\n</tr>\n</thead>\n</table>\n",
            Markdown.toHtml("| a |\n| --- |\n"),
        )
    }

    @Test
    fun `outer pipes are optional`() {
        val table = Markdown.parse("a | b\n--|--\n1 | 2\n").children.single() as Table
        assertEquals(listOf(Alignment.NONE, Alignment.NONE), table.alignments)
        assertEquals(listOf(Text("1")), table.rows[0][0].children)
        assertEquals(listOf(Text("2")), table.rows[0][1].children)
    }

    @Test
    fun `rows are padded or truncated to header width`() {
        val table = Markdown.parse("| a | b |\n|---|---|\n| 1 |\n| 1 | 2 | 3 |\n").children.single() as Table
        assertEquals(2, table.rows[0].size)
        assertTrue(table.rows[0][1].children.isEmpty())
        assertEquals(2, table.rows[1].size)
    }

    @Test
    fun `escaped pipe stays inside cell even in code`() {
        val table = Markdown.parse("| a |\n|---|\n| `x \\| y` |\n").children.single() as Table
        assertEquals(listOf(Code("x | y")), table.rows[0][0].children)
    }

    @Test
    fun `header and delimiter column count must match`() {
        assertEquals("<p>| a | b |\n| --- |</p>\n", Markdown.toHtml("| a | b |\n| --- |\n"))
    }

    @Test
    fun `delimiter row without pipe is a setext heading`() {
        assertEquals("<h2>a</h2>\n", Markdown.toHtml("a\n---\n"))
    }

    @Test
    fun `preceding paragraph lines stay a paragraph`() {
        val doc = Markdown.parse("úvod\n| a |\n|---|\n| 1 |\n")
        assertEquals(2, doc.children.size)
        assertEquals(Paragraph(listOf(Text("úvod"))), doc.children[0])
        assertTrue(doc.children[1] is Table)
    }

    @Test
    fun `table ends at blank line or another block`() {
        val doc = Markdown.parse("| a |\n|---|\n| 1 |\ntext\n\npo\n")
        val table = doc.children[0] as Table
        assertEquals(2, table.rows.size, "line without pipe is still a row")
        assertEquals(Paragraph(listOf(Text("po"))), doc.children[1])

        val html = Markdown.toHtml("| a |\n|---|\n> citace\n")
        assertTrue(html.endsWith("</table>\n<blockquote>\n<p>citace</p>\n</blockquote>\n"), html)
    }

    @Test
    fun `table inside list item`() {
        val html = Markdown.toHtml("- | a |\n  |---|\n  | 1 |\n")
        assertTrue(html.startsWith("<ul>\n<li>\n<table>"), html)
        assertTrue(html.endsWith("</table>\n</li>\n</ul>\n"), html)
    }
}
