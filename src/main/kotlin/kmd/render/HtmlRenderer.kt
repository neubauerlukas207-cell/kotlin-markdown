package kmd.render

import kmd.ast.Alignment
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
import kmd.ast.Paragraph
import kmd.ast.SoftBreak
import kmd.ast.Strong
import kmd.ast.Table
import kmd.ast.TableCell
import kmd.ast.Text
import kmd.ast.ThematicBreak
import kmd.ast.Visitor
import kmd.util.Text as TextUtil

/**
 * Vykreslí AST do HTML ve stejném tvaru jako referenční implementace CommonMark
 * (`<hr />`, `<br />`, zalomení řádků mezi bloky).
 *
 * Surové HTML ve vstupu se nikdy nepropouští – parser ho bere jako text, takže se escapuje.
 * S [safe] se navíc zahodí odkazy na `javascript:`, `vbscript:`, `file:` a `data:` (kromě obrázků).
 */
class HtmlRenderer(
    private val safe: Boolean = false,
) : Visitor<Unit> {
    private val out = StringBuilder()
    private val tightLists = ArrayDeque<Boolean>()

    fun render(document: Document): String {
        out.clear()
        tightLists.clear()
        document.accept(this)
        return out.toString()
    }

    private fun cr() {
        if (out.isNotEmpty() && out.last() != '\n') out.append('\n')
    }

    private fun inlines(nodes: List<Inline>) = nodes.forEach { it.accept(this) }

    private fun esc(s: String) = TextUtil.escapeHtml(s)

    override fun visitDocument(node: Document) {
        node.children.forEach { it.accept(this) }
    }

    override fun visitHeading(node: Heading) {
        cr()
        out.append("<h").append(node.level).append('>')
        inlines(node.children)
        out.append("</h").append(node.level).append('>')
        cr()
    }

    override fun visitParagraph(node: Paragraph) {
        cr()
        out.append("<p>")
        inlines(node.children)
        out.append("</p>")
        cr()
    }

    override fun visitBlockQuote(node: BlockQuote) {
        cr()
        out.append("<blockquote>")
        cr()
        node.children.forEach { it.accept(this) }
        cr()
        out.append("</blockquote>")
        cr()
    }

    override fun visitList(node: ListBlock) {
        val tag = if (node.ordered) "ol" else "ul"
        cr()
        out.append('<').append(tag)
        if (node.ordered && node.start != 1) out.append(" start=\"").append(node.start).append('"')
        out.append('>')
        cr()
        tightLists.addLast(node.tight)
        node.items.forEach { it.accept(this) }
        tightLists.removeLast()
        out.append("</").append(tag).append('>')
        cr()
    }

    override fun visitListItem(node: ListItem) {
        val tight = tightLists.lastOrNull() ?: false
        out.append("<li>")
        for (child in node.children) {
            // V těsném seznamu se odstavce vykreslí bez <p>.
            if (tight && child is Paragraph) inlines(child.children) else child.accept(this)
        }
        out.append("</li>")
        cr()
    }

    override fun visitCodeBlock(node: CodeBlock) {
        cr()
        out.append("<pre><code")
        val language =
            node.info
                ?.split(' ', '\t')
                ?.firstOrNull()
                ?.takeIf { it.isNotEmpty() }
        if (language != null) out.append(" class=\"language-").append(esc(language)).append('"')
        out.append('>').append(esc(node.literal)).append("</code></pre>")
        cr()
    }

    override fun visitThematicBreak(node: ThematicBreak) {
        cr()
        out.append("<hr />")
        cr()
    }

    override fun visitTable(node: Table) {
        fun row(
            cells: List<TableCell>,
            tag: String,
        ) {
            out.append("<tr>\n")
            for ((i, cell) in cells.withIndex()) {
                out.append('<').append(tag)
                when (node.alignments[i]) {
                    Alignment.LEFT -> out.append(" align=\"left\"")
                    Alignment.CENTER -> out.append(" align=\"center\"")
                    Alignment.RIGHT -> out.append(" align=\"right\"")
                    Alignment.NONE -> {}
                }
                out.append('>')
                cell.accept(this)
                out.append("</").append(tag).append(">\n")
            }
            out.append("</tr>\n")
        }
        cr()
        out.append("<table>\n<thead>\n")
        row(node.header, "th")
        out.append("</thead>\n")
        if (node.rows.isNotEmpty()) {
            out.append("<tbody>\n")
            node.rows.forEach { row(it, "td") }
            out.append("</tbody>\n")
        }
        out.append("</table>\n")
    }

    override fun visitTableCell(node: TableCell) = inlines(node.children)

    override fun visitText(node: Text) {
        out.append(esc(node.literal))
    }

    override fun visitCode(node: Code) {
        out.append("<code>").append(esc(node.literal)).append("</code>")
    }

    override fun visitEmphasis(node: Emphasis) {
        out.append("<em>")
        inlines(node.children)
        out.append("</em>")
    }

    override fun visitStrong(node: Strong) {
        out.append("<strong>")
        inlines(node.children)
        out.append("</strong>")
    }

    override fun visitLink(node: Link) {
        out.append("<a href=\"").append(esc(url(node.destination, image = false))).append('"')
        if (!node.title.isNullOrEmpty()) out.append(" title=\"").append(esc(node.title)).append('"')
        out.append('>')
        inlines(node.children)
        out.append("</a>")
    }

    override fun visitImage(node: Image) {
        out.append("<img src=\"").append(esc(url(node.destination, image = true))).append('"')
        out.append(" alt=\"").append(esc(PlainTextRenderer.inlines(node.children))).append('"')
        if (!node.title.isNullOrEmpty()) out.append(" title=\"").append(esc(node.title)).append('"')
        out.append(" />")
    }

    override fun visitSoftBreak(node: SoftBreak) {
        out.append('\n')
    }

    override fun visitHardBreak(node: HardBreak) {
        out.append("<br />\n")
    }

    private fun url(
        destination: String,
        image: Boolean,
    ): String {
        if (!safe) return destination
        val lower = destination.lowercase()
        val safeImage = image && SAFE_DATA_IMAGE.containsMatchIn(lower)
        return if (UNSAFE_PROTOCOL.containsMatchIn(lower) && !safeImage) "" else destination
    }

    private companion object {
        val UNSAFE_PROTOCOL = Regex("^(?:javascript|vbscript|file|data):")
        val SAFE_DATA_IMAGE = Regex("^data:image/(?:png|gif|jpeg|webp);")
    }
}
