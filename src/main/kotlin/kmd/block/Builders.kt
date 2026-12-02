package kmd.block

import kmd.ast.Alignment
import kmd.ast.Block
import kmd.ast.BlockQuote
import kmd.ast.CodeBlock
import kmd.ast.Document
import kmd.ast.Heading
import kmd.ast.ListBlock
import kmd.ast.ListItem
import kmd.ast.Paragraph
import kmd.ast.Table
import kmd.ast.TableCell
import kmd.ast.ThematicBreak
import kmd.inline.InlineParser
import kmd.util.Text

/** Výsledek pokusu o pokračování otevřeného bloku na novém řádku. */
internal enum class Continuation {
    /** Blok pokračuje, zpracování řádku jde dál do jeho dětí. */
    MATCHED,

    /** Blok na tomto řádku nepokračuje (pokud nejde o líné pokračování odstavce, zavře se). */
    NOT_MATCHED,

    /** Řádek byl blokem celý spotřebován (např. uzavírací ``` kódového bloku). */
    CONSUMED,
}

/**
 * Měnitelný blok používaný během první fáze. Po dočtení vstupu se celý strom převede
 * na neměnné AST metodou [build]; tehdy se teprve parsují inline prvky.
 */
internal sealed class BlockBuilder {
    var parent: BlockBuilder? = null
    val children = mutableListOf<BlockBuilder>()
    var open = true

    /** Poslední zpracovaný řádek bloku byl prázdný – rozhoduje o těsnosti seznamů. */
    var lastLineBlank = false
    var startLine = 0

    /** Hloubka zanoření (dokument = 0). */
    var depth = 0
        private set

    val lastChild: BlockBuilder? get() = children.lastOrNull()

    /** Blok přijímá řádky textu (odstavec, kód, tabulka). */
    open val acceptsLines: Boolean get() = false

    abstract fun canContain(child: BlockBuilder): Boolean

    abstract fun tryContinue(p: BlockParser): Continuation

    open fun addLine(text: String): Unit = error("${this::class.simpleName} does not accept lines")

    open fun finalize(p: BlockParser) {}

    abstract fun build(inline: InlineParser): Block?

    fun appendChild(child: BlockBuilder) {
        child.parent = this
        child.depth = depth + 1
        children.add(child)
    }

    fun unlink() {
        val siblings = parent?.children ?: return
        siblings.removeAt(indexIn(siblings))
        parent = null
    }

    fun insertAfter(sibling: BlockBuilder) {
        val siblings = parent?.children ?: error("cannot insert after a detached block")
        sibling.parent = parent
        siblings.add(indexIn(siblings) + 1, sibling)
    }

    /**
     * Pozice v seznamu sourozenců. Hledá se od konce: měněný blok je skoro vždy poslední
     * (právě uzavíraný odstavec), takže je to O(1) i u dokumentu s tisíci bloky.
     */
    private fun indexIn(siblings: List<BlockBuilder>): Int {
        for (i in siblings.indices.reversed()) if (siblings[i] === this) return i
        error("block is not a child of its parent")
    }

    protected fun buildChildren(inline: InlineParser): List<Block> = children.mapNotNull { it.build(inline) }
}

internal class DocumentBuilder : BlockBuilder() {
    override fun canContain(child: BlockBuilder) = child !is ItemBuilder

    override fun tryContinue(p: BlockParser) = Continuation.MATCHED

    override fun build(inline: InlineParser): Block = error("use buildDocument")

    fun buildDocument(inline: InlineParser) = Document(buildChildren(inline))
}

internal class BlockQuoteBuilder : BlockBuilder() {
    override fun canContain(child: BlockBuilder) = child !is ItemBuilder

    override fun tryContinue(p: BlockParser): Continuation {
        if (!p.indented && p.peek(p.nextNonspace) == '>') {
            p.advanceNextNonspace()
            p.advanceOffset(1, columns = false)
            if (Text.isSpaceOrTab(p.peek(p.offset))) p.advanceOffset(1, columns = true)
            return Continuation.MATCHED
        }
        return Continuation.NOT_MATCHED
    }

    override fun build(inline: InlineParser) = BlockQuote(buildChildren(inline))
}

/** Údaje o značce seznamu; [markerOffset] + [padding] je odsazení obsahu položky. */
internal data class ListData(
    val ordered: Boolean,
    val bulletChar: Char,
    val start: Int,
    val delimiter: Char,
    var padding: Int,
    val markerOffset: Int,
) {
    fun matches(other: ListData) =
        ordered == other.ordered && bulletChar == other.bulletChar && delimiter == other.delimiter
}

internal class ListBuilder(
    val data: ListData,
) : BlockBuilder() {
    var tight = true

    override fun canContain(child: BlockBuilder) = child is ItemBuilder

    override fun tryContinue(p: BlockParser) = Continuation.MATCHED

    override fun finalize(p: BlockParser) {
        tight = true
        outer@ for ((i, item) in children.withIndex()) {
            val lastItem = i == children.lastIndex
            if (endsWithBlankLine(item) && !lastItem) {
                tight = false
                break
            }
            for ((j, sub) in item.children.withIndex()) {
                if (endsWithBlankLine(sub) && (!lastItem || j != item.children.lastIndex)) {
                    tight = false
                    break@outer
                }
            }
        }
    }

    private fun endsWithBlankLine(block: BlockBuilder): Boolean {
        var b: BlockBuilder? = block
        while (b != null) {
            if (b.lastLineBlank) return true
            b = if (b is ListBuilder || b is ItemBuilder) b.lastChild else null
        }
        return false
    }

    override fun build(inline: InlineParser): Block =
        ListBlock(
            ordered = data.ordered,
            start = data.start,
            tight = tight,
            items = children.map { (it as ItemBuilder).buildItem(inline) },
        )
}

internal class ItemBuilder(
    val data: ListData,
) : BlockBuilder() {
    override fun canContain(child: BlockBuilder) = child !is ItemBuilder

    override fun tryContinue(p: BlockParser): Continuation {
        if (p.blank) {
            // Položka smí začínat nejvýš jedním prázdným řádkem.
            if (children.isEmpty()) return Continuation.NOT_MATCHED
            p.advanceNextNonspace()
        } else if (p.indent >= data.markerOffset + data.padding) {
            p.advanceOffset(data.markerOffset + data.padding, columns = true)
        } else {
            return Continuation.NOT_MATCHED
        }
        return Continuation.MATCHED
    }

    override fun build(inline: InlineParser): Block = error("items are built by their list")

    fun buildItem(inline: InlineParser) = ListItem(buildChildren(inline))
}

internal class ParagraphBuilder : BlockBuilder() {
    val lines = mutableListOf<String>()

    /** Obsah po odebrání definic odkazů; nastaví se při uzavření. */
    var content = ""

    override val acceptsLines get() = true

    override fun canContain(child: BlockBuilder) = false

    override fun tryContinue(p: BlockParser) = if (p.blank) Continuation.NOT_MATCHED else Continuation.MATCHED

    override fun addLine(text: String) {
        lines.add(text)
    }

    /** Odebere ze začátku odstavce definice odkazů `[label]: url "title"` a vrátí zbytek. */
    fun extractReferences(p: BlockParser): String {
        val text = lines.joinToString("\n")
        var start = 0
        while (start < text.length && text[start] == '[') {
            val end = p.inline.parseReference(text, start)
            if (end < 0) break
            start = end
        }
        return text.substring(start)
    }

    override fun finalize(p: BlockParser) {
        content = extractReferences(p)
        if (Text.isBlank(content)) unlink()
    }

    override fun build(inline: InlineParser) = Paragraph(inline.parse(content.trim()))
}

internal class HeadingBuilder(
    val level: Int,
    val content: String,
) : BlockBuilder() {
    override fun canContain(child: BlockBuilder) = false

    override fun tryContinue(p: BlockParser) = Continuation.NOT_MATCHED

    override fun build(inline: InlineParser) = Heading(level, inline.parse(content.trim()))
}

internal class ThematicBreakBuilder : BlockBuilder() {
    override fun canContain(child: BlockBuilder) = false

    override fun tryContinue(p: BlockParser) = Continuation.NOT_MATCHED

    override fun build(inline: InlineParser) = ThematicBreak
}

internal class CodeBlockBuilder(
    val fenced: Boolean,
    val fenceChar: Char = ' ',
    val fenceLength: Int = 0,
    val fenceOffset: Int = 0,
) : BlockBuilder() {
    private val lines = mutableListOf<String>()
    private var info: String? = null
    private var literal = ""

    override val acceptsLines get() = true

    override fun canContain(child: BlockBuilder) = false

    override fun tryContinue(p: BlockParser): Continuation = if (fenced) continueFenced(p) else continueIndented(p)

    private fun continueFenced(p: BlockParser): Continuation {
        val rest = p.line.substring(p.nextNonspace)
        val closing =
            if (p.indent <= 3 && p.peek(p.nextNonspace) == fenceChar) CLOSING_FENCE.find(rest)?.value else null
        if (closing != null && closing.length >= fenceLength) {
            p.finalize(this)
            return Continuation.CONSUMED
        }
        // Odebere nejvýš tolik mezer, kolik měla otevírací značka.
        var i = fenceOffset
        while (i > 0 && Text.isSpaceOrTab(p.peek(p.offset))) {
            p.advanceOffset(1, columns = true)
            i--
        }
        return Continuation.MATCHED
    }

    private fun continueIndented(p: BlockParser): Continuation {
        when {
            p.indent >= 4 -> p.advanceOffset(4, columns = true)
            p.blank -> p.advanceNextNonspace()
            else -> return Continuation.NOT_MATCHED
        }
        return Continuation.MATCHED
    }

    override fun addLine(text: String) {
        lines.add(text)
    }

    override fun finalize(p: BlockParser) {
        if (fenced) {
            info = Text.unescape(lines.first().trim())
            literal = lines.drop(1).joinToString("") { it + "\n" }
        } else {
            // Koncové prázdné řádky do odsazeného kódu nepatří.
            var end = lines.size
            while (end > 0 && lines[end - 1].all { it == ' ' }) end--
            literal = lines.subList(0, end).joinToString("") { it + "\n" }
        }
    }

    override fun build(inline: InlineParser) = CodeBlock(info?.ifEmpty { null }, literal, fenced)

    companion object {
        val CLOSING_FENCE = Regex("^(?:`{3,}|~{3,})(?=[ \t]*$)")
    }
}

/** Tabulka GFM: hlavička a zarovnání jsou známé při založení, další řádky přibývají. */
internal class TableBuilder(
    private val alignments: List<Alignment>,
    private val header: List<String>,
) : BlockBuilder() {
    private val rows = mutableListOf<List<String>>()

    override val acceptsLines get() = true

    override fun canContain(child: BlockBuilder) = false

    override fun tryContinue(p: BlockParser) = if (p.blank) Continuation.NOT_MATCHED else Continuation.MATCHED

    override fun addLine(text: String) {
        if (Text.isBlank(text)) return
        rows.add(splitRow(text))
    }

    override fun build(inline: InlineParser): Block {
        fun cells(raw: List<String>) = List(alignments.size) { i -> TableCell(inline.parse(raw.getOrElse(i) { "" })) }
        return Table(alignments, cells(header), rows.map { cells(it) })
    }

    companion object {
        private val DELIMITER_CELL = Regex("^:?-+:?$")

        /** Rozdělí řádek tabulky na buňky podle neescapovaných `|`. */
        fun splitRow(line: String): List<String> {
            var s = line.trim()
            if (s.startsWith("|")) s = s.substring(1)
            if (s.endsWith("|") && !s.endsWith("\\|")) s = s.substring(0, s.length - 1)
            val cells = mutableListOf<String>()
            val cell = StringBuilder()
            var i = 0
            while (i < s.length) {
                val c = s[i]
                if (c == '\\' && i + 1 < s.length && s[i + 1] == '|') {
                    cell.append('|')
                    i += 2
                    continue
                }
                if (c == '|') {
                    cells.add(cell.toString().trim())
                    cell.clear()
                } else {
                    cell.append(c)
                }
                i++
            }
            cells.add(cell.toString().trim())
            return cells
        }

        /** Oddělovací řádek `| :--- | ---: |`; vrací zarovnání sloupců, nebo `null`. */
        fun parseDelimiterRow(line: String): List<Alignment>? {
            if ('|' !in line) return null
            val cells = splitRow(line)
            if (cells.any { !DELIMITER_CELL.matches(it) }) return null
            return cells.map {
                val left = it.startsWith(":")
                val right = it.endsWith(":")
                when {
                    left && right -> Alignment.CENTER
                    left -> Alignment.LEFT
                    right -> Alignment.RIGHT
                    else -> Alignment.NONE
                }
            }
        }
    }
}
