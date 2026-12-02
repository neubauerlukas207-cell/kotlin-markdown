package kmd

import kmd.ast.BlockQuote
import kmd.ast.Code
import kmd.ast.CodeBlock
import kmd.ast.Document
import kmd.ast.Emphasis
import kmd.ast.HardBreak
import kmd.ast.Heading
import kmd.ast.Image
import kmd.ast.Link
import kmd.ast.ListBlock
import kmd.ast.ListItem
import kmd.ast.Paragraph
import kmd.ast.SoftBreak
import kmd.ast.Strong
import kmd.ast.Table
import kmd.ast.TableCell
import kmd.ast.Text
import kmd.ast.ThematicBreak
import kmd.ast.Visitor
import kmd.render.AstPrinter
import kmd.render.HtmlRenderer
import kmd.render.PlainTextRenderer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class AstAndVisitorTest {
    @Test
    fun `parser builds the expected tree`() {
        val doc = Markdown.parse("# Ahoj *světe*\n\n> [odkaz](/u)  \n> `kód`\n\n1. a\n2. b\n")
        val expected =
            Document(
                listOf(
                    Heading(1, listOf(Text("Ahoj "), Emphasis(listOf(Text("světe"))))),
                    BlockQuote(
                        listOf(
                            Paragraph(
                                listOf(Link("/u", null, listOf(Text("odkaz"))), HardBreak, Code("kód")),
                            ),
                        ),
                    ),
                    ListBlock(
                        ordered = true,
                        start = 1,
                        tight = true,
                        items =
                            listOf(
                                ListItem(listOf(Paragraph(listOf(Text("a"))))),
                                ListItem(listOf(Paragraph(listOf(Text("b"))))),
                            ),
                    ),
                ),
            )
        assertEquals(expected, doc)
    }

    @Test
    fun `adjacent text nodes are merged`() {
        // `[`, `*` a `!` vznikají jako samostatné uzly; do AST se mají dostat sloučené.
        val doc = Markdown.parse("a [b * c ! d")
        assertEquals(Paragraph(listOf(Text("a [b * c ! d"))), doc.children.single())
    }

    @Test
    fun `renderer works on hand built tree`() {
        val doc =
            Document(
                listOf(
                    Heading(2, listOf(Strong(listOf(Text("<tučně>"))))),
                    CodeBlock("sh echo", "ls -la\n", fenced = true),
                    ThematicBreak,
                    Paragraph(listOf(Image("/a.png", "t", listOf(Text("a\"b"))), SoftBreak, Text("x"))),
                ),
            )
        assertEquals(
            "<h2><strong>&lt;tučně&gt;</strong></h2>\n" +
                "<pre><code class=\"language-sh\">ls -la\n</code></pre>\n" +
                "<hr />\n" +
                "<p><img src=\"/a.png\" alt=\"a&quot;b\" title=\"t\" />\nx</p>\n",
            HtmlRenderer().render(doc),
        )
    }

    @Test
    fun `heading level is validated`() {
        assertThrows(IllegalArgumentException::class.java) { Heading(7, emptyList()) }
    }

    @Test
    fun `ast printer shows structure`() {
        val printed = AstPrinter().print(Markdown.parse("- *a*\n\n```kt\nx\n```\n"))
        val expected =
            """
            Document
              List(bullet, tight=true)
                Item
                  Paragraph
                    Emphasis
                      Text "a"
              CodeBlock(info="kt", fenced=true) "x\n"

            """.trimIndent()
        assertEquals(expected, printed)
    }

    @Test
    fun `plain text renderer strips formatting`() {
        val doc = Markdown.parse("# **Tučný** `kód` a [odkaz](/x)\n\nodstavec  \ndruhý")
        assertEquals("Tučný kód a odkaz\nodstavec\ndruhý", PlainTextRenderer.render(doc))
    }

    @Test
    fun `safe mode removes dangerous urls`() {
        val doc = Markdown.parse("[x](javascript:alert(1)) ![i](data:image/png;base64,AAA) [y](https://ok)")
        val html = HtmlRenderer(safe = true).render(doc)
        assertEquals(
            "<p><a href=\"\">x</a> <img src=\"data:image/png;base64,AAA\" alt=\"i\" /> <a href=\"https://ok\">y</a></p>\n",
            html,
        )
        assertEquals(
            "<p><a href=\"javascript:alert(1)\">x</a></p>\n",
            Markdown.toHtml("[x](javascript:alert(1))"),
        )
    }

    /** Vlastní visitor – spočítá odkazy v dokumentu, aby bylo vidět, že API je použitelné zvenku. */
    private class LinkCounter : Visitor<Int> {
        override fun visitDocument(node: Document) = node.children.sumOf { it.accept(this) }

        override fun visitHeading(node: Heading) = node.children.sumOf { it.accept(this) }

        override fun visitParagraph(node: Paragraph) = node.children.sumOf { it.accept(this) }

        override fun visitBlockQuote(node: BlockQuote) = node.children.sumOf { it.accept(this) }

        override fun visitList(node: ListBlock) = node.items.sumOf { it.accept(this) }

        override fun visitListItem(node: ListItem) = node.children.sumOf { it.accept(this) }

        override fun visitCodeBlock(node: CodeBlock) = 0

        override fun visitThematicBreak(node: ThematicBreak) = 0

        override fun visitTable(node: Table) = (node.header + node.rows.flatten()).sumOf { it.accept(this) }

        override fun visitTableCell(node: TableCell) = node.children.sumOf { it.accept(this) }

        override fun visitText(node: Text) = 0

        override fun visitCode(node: Code) = 0

        override fun visitEmphasis(node: Emphasis) = node.children.sumOf { it.accept(this) }

        override fun visitStrong(node: Strong) = node.children.sumOf { it.accept(this) }

        override fun visitLink(node: Link) = 1 + node.children.sumOf { it.accept(this) }

        override fun visitImage(node: Image) = 0

        override fun visitSoftBreak(node: SoftBreak) = 0

        override fun visitHardBreak(node: HardBreak) = 0
    }

    @Test
    fun `custom visitor`() {
        val md = "[a](/1)\n\n> - *[b](/2)*\n\n| x |\n|---|\n| <https://c> |\n\n`[ne](/3)`"
        assertEquals(3, Markdown.parse(md).accept(LinkCounter()))
    }
}
