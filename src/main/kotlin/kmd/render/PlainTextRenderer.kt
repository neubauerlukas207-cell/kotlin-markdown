package kmd.render

import kmd.ast.BlockQuote
import kmd.ast.Code
import kmd.ast.CodeBlock
import kmd.ast.Document
import kmd.ast.Emphasis
import kmd.ast.HardBreak
import kmd.ast.Heading
import kmd.ast.Image
import kmd.ast.Inline
import kmd.ast.Link
import kmd.ast.ListBlock
import kmd.ast.ListItem
import kmd.ast.Node
import kmd.ast.Paragraph
import kmd.ast.SoftBreak
import kmd.ast.Strong
import kmd.ast.Table
import kmd.ast.TableCell
import kmd.ast.Text
import kmd.ast.ThematicBreak
import kmd.ast.Visitor

/**
 * Převede strom na prostý text bez formátování. Používá se pro `alt` obrázků
 * a pro titulek HTML stránky v CLI.
 */
object PlainTextRenderer : Visitor<String> {
    fun render(node: Node): String = node.accept(this)

    fun inlines(nodes: List<Inline>): String = nodes.joinToString("") { it.accept(this) }

    private fun blocks(nodes: List<Node>): String = nodes.joinToString("\n") { it.accept(this) }

    override fun visitDocument(node: Document) = blocks(node.children)

    override fun visitHeading(node: Heading) = inlines(node.children)

    override fun visitParagraph(node: Paragraph) = inlines(node.children)

    override fun visitBlockQuote(node: BlockQuote) = blocks(node.children)

    override fun visitList(node: ListBlock) = blocks(node.items)

    override fun visitListItem(node: ListItem) = blocks(node.children)

    override fun visitCodeBlock(node: CodeBlock) = node.literal.removeSuffix("\n")

    override fun visitThematicBreak(node: ThematicBreak) = ""

    override fun visitTable(node: Table) =
        (listOf(node.header) + node.rows).joinToString("\n") { row -> row.joinToString("\t") { it.accept(this) } }

    override fun visitTableCell(node: TableCell) = inlines(node.children)

    override fun visitText(node: Text) = node.literal

    override fun visitCode(node: Code) = node.literal

    override fun visitEmphasis(node: Emphasis) = inlines(node.children)

    override fun visitStrong(node: Strong) = inlines(node.children)

    override fun visitLink(node: Link) = inlines(node.children)

    override fun visitImage(node: Image) = inlines(node.children)

    override fun visitSoftBreak(node: SoftBreak) = "\n"

    override fun visitHardBreak(node: HardBreak) = "\n"
}
