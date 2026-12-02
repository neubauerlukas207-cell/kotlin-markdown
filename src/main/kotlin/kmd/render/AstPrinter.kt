package kmd.render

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
import kmd.ast.Node
import kmd.ast.Paragraph
import kmd.ast.SoftBreak
import kmd.ast.Strong
import kmd.ast.Table
import kmd.ast.TableCell
import kmd.ast.Text
import kmd.ast.ThematicBreak
import kmd.ast.Visitor

/** Vypíše strom jako odsazený text – užitečné pro ladění parseru (`kmd --ast`). */
class AstPrinter : Visitor<Unit> {
    private val out = StringBuilder()
    private var depth = 0

    fun print(node: Node): String {
        out.clear()
        depth = 0
        node.accept(this)
        return out.toString()
    }

    private fun line(text: String) {
        repeat(depth) { out.append("  ") }
        out.append(text).append('\n')
    }

    private fun nested(
        label: String,
        children: List<Node>,
    ) {
        line(label)
        depth++
        children.forEach { it.accept(this) }
        depth--
    }

    private fun quote(s: String) =
        "\"" +
            s
                .replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\t", "\\t") + "\""

    override fun visitDocument(node: Document) = nested("Document", node.children)

    override fun visitHeading(node: Heading) = nested("Heading(level=${node.level})", node.children)

    override fun visitParagraph(node: Paragraph) = nested("Paragraph", node.children)

    override fun visitBlockQuote(node: BlockQuote) = nested("BlockQuote", node.children)

    override fun visitList(node: ListBlock) {
        val kind = if (node.ordered) "ordered, start=${node.start}" else "bullet"
        nested("List($kind, tight=${node.tight})", node.items)
    }

    override fun visitListItem(node: ListItem) = nested("Item", node.children)

    override fun visitCodeBlock(node: CodeBlock) {
        val info = node.info?.let { "info=${quote(it)}, " } ?: ""
        line("CodeBlock(${info}fenced=${node.fenced}) ${quote(node.literal)}")
    }

    override fun visitThematicBreak(node: ThematicBreak) = line("ThematicBreak")

    override fun visitTable(node: Table) {
        line("Table(${node.alignments.joinToString { it.name.lowercase() }})")
        depth++
        nested("Header", node.header)
        node.rows.forEach { nested("Row", it) }
        depth--
    }

    override fun visitTableCell(node: TableCell) = nested("Cell", node.children)

    override fun visitText(node: Text) = line("Text ${quote(node.literal)}")

    override fun visitCode(node: Code) = line("Code ${quote(node.literal)}")

    override fun visitEmphasis(node: Emphasis) = nested("Emphasis", node.children)

    override fun visitStrong(node: Strong) = nested("Strong", node.children)

    override fun visitLink(node: Link) {
        val title = node.title?.let { ", title=${quote(it)}" } ?: ""
        nested("Link(${quote(node.destination)}$title)", node.children)
    }

    override fun visitImage(node: Image) {
        val title = node.title?.let { ", title=${quote(it)}" } ?: ""
        nested("Image(${quote(node.destination)}$title)", node.children)
    }

    override fun visitSoftBreak(node: SoftBreak) = line("SoftBreak")

    override fun visitHardBreak(node: HardBreak) = line("HardBreak")
}
