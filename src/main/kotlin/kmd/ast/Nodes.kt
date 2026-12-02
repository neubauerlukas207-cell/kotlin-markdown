package kmd.ast

/**
 * Výsledný strom dokumentu. Uzly jsou neměnné; průchod se dělá přes [Visitor].
 *
 * Bloky ([Block]) tvoří strukturu dokumentu, inline uzly ([Inline]) obsah odstavců,
 * nadpisů a buněk tabulky.
 */
sealed interface Node {
    fun <R> accept(visitor: Visitor<R>): R
}

sealed interface Block : Node

sealed interface Inline : Node

data class Document(
    val children: List<Block>,
) : Node {
    override fun <R> accept(visitor: Visitor<R>) = visitor.visitDocument(this)
}

data class Heading(
    val level: Int,
    val children: List<Inline>,
) : Block {
    init {
        require(level in 1..6) { "level must be 1..6, got $level" }
    }

    override fun <R> accept(visitor: Visitor<R>) = visitor.visitHeading(this)
}

data class Paragraph(
    val children: List<Inline>,
) : Block {
    override fun <R> accept(visitor: Visitor<R>) = visitor.visitParagraph(this)
}

data class BlockQuote(
    val children: List<Block>,
) : Block {
    override fun <R> accept(visitor: Visitor<R>) = visitor.visitBlockQuote(this)
}

/**
 * Seznam. [start] má smysl jen u číslovaného seznamu. Těsný ([tight]) seznam se vykresluje
 * bez `<p>` kolem odstavců v položkách.
 */
data class ListBlock(
    val ordered: Boolean,
    val start: Int,
    val tight: Boolean,
    val items: List<ListItem>,
) : Block {
    override fun <R> accept(visitor: Visitor<R>) = visitor.visitList(this)
}

data class ListItem(
    val children: List<Block>,
) : Node {
    override fun <R> accept(visitor: Visitor<R>) = visitor.visitListItem(this)
}

/** Kódový blok; [info] je info řetězec za otevírací značkou (u odsazeného bloku `null`). */
data class CodeBlock(
    val info: String?,
    val literal: String,
    val fenced: Boolean,
) : Block {
    override fun <R> accept(visitor: Visitor<R>) = visitor.visitCodeBlock(this)
}

data object ThematicBreak : Block {
    override fun <R> accept(visitor: Visitor<R>) = visitor.visitThematicBreak(this)
}

enum class Alignment { NONE, LEFT, CENTER, RIGHT }

/** Tabulka podle GFM. Každý řádek má přesně tolik buněk, kolik je sloupců v hlavičce. */
data class Table(
    val alignments: List<Alignment>,
    val header: List<TableCell>,
    val rows: List<List<TableCell>>,
) : Block {
    override fun <R> accept(visitor: Visitor<R>) = visitor.visitTable(this)
}

data class TableCell(
    val children: List<Inline>,
) : Node {
    override fun <R> accept(visitor: Visitor<R>) = visitor.visitTableCell(this)
}

data class Text(
    val literal: String,
) : Inline {
    override fun <R> accept(visitor: Visitor<R>) = visitor.visitText(this)
}

data class Code(
    val literal: String,
) : Inline {
    override fun <R> accept(visitor: Visitor<R>) = visitor.visitCode(this)
}

data class Emphasis(
    val children: List<Inline>,
) : Inline {
    override fun <R> accept(visitor: Visitor<R>) = visitor.visitEmphasis(this)
}

data class Strong(
    val children: List<Inline>,
) : Inline {
    override fun <R> accept(visitor: Visitor<R>) = visitor.visitStrong(this)
}

data class Link(
    val destination: String,
    val title: String?,
    val children: List<Inline>,
) : Inline {
    override fun <R> accept(visitor: Visitor<R>) = visitor.visitLink(this)
}

/** Obrázek; [children] tvoří popisek (alt), který se vykresluje jako prostý text. */
data class Image(
    val destination: String,
    val title: String?,
    val children: List<Inline>,
) : Inline {
    override fun <R> accept(visitor: Visitor<R>) = visitor.visitImage(this)
}

data object SoftBreak : Inline {
    override fun <R> accept(visitor: Visitor<R>) = visitor.visitSoftBreak(this)
}

data object HardBreak : Inline {
    override fun <R> accept(visitor: Visitor<R>) = visitor.visitHardBreak(this)
}

interface Visitor<R> {
    fun visitDocument(node: Document): R

    fun visitHeading(node: Heading): R

    fun visitParagraph(node: Paragraph): R

    fun visitBlockQuote(node: BlockQuote): R

    fun visitList(node: ListBlock): R

    fun visitListItem(node: ListItem): R

    fun visitCodeBlock(node: CodeBlock): R

    fun visitThematicBreak(node: ThematicBreak): R

    fun visitTable(node: Table): R

    fun visitTableCell(node: TableCell): R

    fun visitText(node: Text): R

    fun visitCode(node: Code): R

    fun visitEmphasis(node: Emphasis): R

    fun visitStrong(node: Strong): R

    fun visitLink(node: Link): R

    fun visitImage(node: Image): R

    fun visitSoftBreak(node: SoftBreak): R

    fun visitHardBreak(node: HardBreak): R
}
