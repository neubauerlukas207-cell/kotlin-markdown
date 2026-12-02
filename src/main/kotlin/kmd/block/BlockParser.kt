package kmd.block

import kmd.ast.Document
import kmd.inline.InlineParser
import kmd.inline.LinkReference
import kmd.util.Text

/**
 * První fáze: rozdělí vstup na blokovou strukturu.
 *
 * Postupuje po řádcích podle strategie popsané v dodatku specifikace CommonMark:
 * 1. projde otevřené bloky od kořene a zkusí, jestli na řádku pokračují,
 * 2. hledá začátky nových bloků (citace, seznam, nadpis, kód, …),
 * 3. zbytek řádku přidá jako text do posledního bloku – případně jako *líné pokračování* odstavce.
 *
 * Inline obsah se zatím jen sbírá jako text; parsuje se až ve druhé fázi, kdy jsou známé
 * všechny definice odkazů.
 */
internal class BlockParser {
    private val document = DocumentBuilder()
    private val references = LinkedHashMap<String, LinkReference>()
    val inline = InlineParser(references)

    private var tip: BlockBuilder = document
    private var oldTip: BlockBuilder = document
    private var lastMatchedContainer: BlockBuilder = document
    private var allClosed = true

    // Stav aktuálního řádku. Sloupce se počítají s tabulátory po 4 znacích.
    var line = ""
        private set
    private var lineNumber = 0
    var offset = 0
        private set
    var column = 0
        private set
    var nextNonspace = 0
        private set
    private var nextNonspaceColumn = 0
    var indent = 0
        private set
    var indented = false
        private set
    var blank = false
        private set
    private var partiallyConsumedTab = false

    private val blockStarts: List<(BlockBuilder) -> Start> =
        listOf(
            ::startBlockQuote,
            ::startAtxHeading,
            ::startFencedCode,
            ::startSetextHeading,
            ::startTable,
            ::startThematicBreak,
            ::startListItem,
            ::startIndentedCode,
        )

    private enum class Start { NONE, CONTAINER, LEAF }

    fun parse(input: String): Document {
        val text = input.replace('\u0000', '�')
        val lines = text.split(LINE_BREAK).toMutableList()
        if (text.endsWith('\n') || text.endsWith('\r')) lines.removeAt(lines.size - 1)
        for (l in lines) incorporateLine(l)
        while (tip !== document) finalize(tip)
        finalize(document)
        return document.buildDocument(inline)
    }

    fun peek(pos: Int): Char = if (pos < line.length) line[pos] else EOL

    private fun incorporateLine(ln: String) {
        line = ln
        lineNumber++
        offset = 0
        column = 0
        blank = false
        partiallyConsumedTab = false
        oldTip = tip

        // 1) Které otevřené bloky na tomto řádku pokračují?
        var container: BlockBuilder = document
        while (true) {
            val last = container.lastChild
            if (last == null || !last.open) break
            container = last
            findNextNonspace()
            when (container.tryContinue(this)) {
                Continuation.MATCHED -> {}
                Continuation.NOT_MATCHED -> {
                    container = container.parent!!
                    break
                }
                Continuation.CONSUMED -> return
            }
        }
        allClosed = container === oldTip
        lastMatchedContainer = container

        // 2) Začínají na řádku nové bloky?
        var matchedLeaf = container.acceptsLines && container !is ParagraphBuilder && container !is TableBuilder
        while (!matchedLeaf) {
            findNextNonspace()
            var result = Start.NONE
            for (start in blockStarts) {
                result = start(container)
                if (result != Start.NONE) break
            }
            when (result) {
                Start.CONTAINER -> container = tip
                Start.LEAF -> {
                    container = tip
                    matchedLeaf = true
                }
                Start.NONE -> {
                    advanceNextNonspace()
                    break
                }
            }
        }

        // 3) Zbytek řádku je text.
        if (!allClosed && !blank && tip is ParagraphBuilder) {
            // Líné pokračování odstavce, např. řádek bez `>` uvnitř citace.
            addLine()
            return
        }
        closeUnmatchedBlocks()
        if (blank) container.lastChild?.lastLineBlank = true
        val lastLineBlank =
            blank &&
                !(
                    container is BlockQuoteBuilder ||
                        (container is CodeBlockBuilder && container.fenced) ||
                        (container is ItemBuilder && container.children.isEmpty() && container.startLine == lineNumber)
                )
        var cont: BlockBuilder? = container
        while (cont != null) {
            cont.lastLineBlank = lastLineBlank
            cont = cont.parent
        }

        if (container.acceptsLines) {
            addLine()
        } else if (offset < line.length && !blank) {
            addChild(ParagraphBuilder())
            advanceNextNonspace()
            addLine()
        }
    }

    fun finalize(block: BlockBuilder) {
        val above = block.parent
        block.open = false
        block.finalize(this)
        tip = above ?: document
    }

    private fun addChild(block: BlockBuilder): BlockBuilder {
        while (!tip.canContain(block)) finalize(tip)
        tip.appendChild(block)
        block.startLine = lineNumber
        tip = block
        return block
    }

    private fun closeUnmatchedBlocks() {
        if (allClosed) return
        while (oldTip !== lastMatchedContainer) {
            val parent = oldTip.parent!!
            finalize(oldTip)
            oldTip = parent
        }
        allClosed = true
    }

    private fun addLine() {
        if (partiallyConsumedTab) {
            // Tabulátor byl napůl spotřebován odsazením – zbytek doplníme mezerami.
            offset++
            val charsToTab = 4 - column % 4
            tip.addLine(" ".repeat(charsToTab) + line.substring(offset))
        } else {
            tip.addLine(line.substring(offset))
        }
    }

    private fun findNextNonspace() {
        var i = offset
        var cols = column
        while (i < line.length) {
            val c = line[i]
            if (c == ' ') {
                i++
                cols++
            } else if (c == '\t') {
                i++
                cols += 4 - cols % 4
            } else {
                break
            }
        }
        blank = i >= line.length
        nextNonspace = i
        nextNonspaceColumn = cols
        indent = nextNonspaceColumn - column
        indented = indent >= CODE_INDENT
    }

    fun advanceNextNonspace() {
        offset = nextNonspace
        column = nextNonspaceColumn
        partiallyConsumedTab = false
    }

    /**
     * Posune se o [count] znaků, nebo – když [columns] – o [count] sloupců. Tabulátor se
     * pak může spotřebovat jen částečně (např. odsazení položky seznamu o 2 uvnitř tabu).
     */
    fun advanceOffset(
        count: Int,
        columns: Boolean,
    ) {
        var remaining = count
        while (remaining > 0 && offset < line.length) {
            val c = line[offset]
            if (c == '\t') {
                val charsToTab = 4 - column % 4
                if (columns) {
                    partiallyConsumedTab = charsToTab > remaining
                    val advance = minOf(remaining, charsToTab)
                    column += advance
                    offset += if (partiallyConsumedTab) 0 else 1
                    remaining -= advance
                } else {
                    partiallyConsumedTab = false
                    column += charsToTab
                    offset++
                    remaining--
                }
            } else {
                partiallyConsumedTab = false
                offset++
                column++
                remaining--
            }
        }
    }

    private fun rest() = line.substring(nextNonspace)

    // ---- začátky bloků ----

    private fun startBlockQuote(container: BlockBuilder): Start {
        if (indented || peek(nextNonspace) != '>' || container.depth >= MAX_NESTING) return Start.NONE
        advanceNextNonspace()
        advanceOffset(1, columns = false)
        if (Text.isSpaceOrTab(peek(offset))) advanceOffset(1, columns = true)
        closeUnmatchedBlocks()
        addChild(BlockQuoteBuilder())
        return Start.CONTAINER
    }

    private fun startAtxHeading(container: BlockBuilder): Start {
        if (indented) return Start.NONE
        val match = ATX_HEADING.find(rest()) ?: return Start.NONE
        advanceNextNonspace()
        advanceOffset(match.value.length, columns = false)
        closeUnmatchedBlocks()
        val content =
            line
                .substring(offset)
                .replace(ATX_CLOSING_ONLY, "")
                .replace(ATX_CLOSING, "")
        addChild(HeadingBuilder(match.value.trim().length, content))
        advanceOffset(line.length - offset, columns = false)
        return Start.LEAF
    }

    private fun startFencedCode(container: BlockBuilder): Start {
        if (indented) return Start.NONE
        val match = OPENING_FENCE.find(rest()) ?: return Start.NONE
        val fenceLength = match.value.length
        closeUnmatchedBlocks()
        addChild(
            CodeBlockBuilder(
                fenced = true,
                fenceChar = match.value[0],
                fenceLength = fenceLength,
                fenceOffset = indent,
            ),
        )
        advanceNextNonspace()
        advanceOffset(fenceLength, columns = false)
        return Start.LEAF
    }

    private fun startSetextHeading(container: BlockBuilder): Start {
        if (indented || container !is ParagraphBuilder) return Start.NONE
        val match = SETEXT_UNDERLINE.find(rest()) ?: return Start.NONE
        closeUnmatchedBlocks()
        // Definice odkazů na začátku odstavce do nadpisu nepatří.
        val content = container.extractReferences(this)
        if (content.isEmpty()) return Start.NONE
        val heading = HeadingBuilder(if (match.value[0] == '=') 1 else 2, content)
        heading.startLine = container.startLine
        container.insertAfter(heading)
        container.unlink()
        tip = heading
        advanceOffset(line.length - offset, columns = false)
        return Start.LEAF
    }

    private fun startTable(container: BlockBuilder): Start {
        if (indented || container !is ParagraphBuilder || container.lines.isEmpty()) return Start.NONE
        val alignments = TableBuilder.parseDelimiterRow(rest()) ?: return Start.NONE
        val headerLine = container.lines.last()
        val header = TableBuilder.splitRow(headerLine)
        if (header.size != alignments.size) return Start.NONE
        closeUnmatchedBlocks()
        // Řádky odstavce nad hlavičkou zůstanou odstavcem (prázdný se při uzavření odstraní).
        container.lines.removeAt(container.lines.size - 1)
        addChild(TableBuilder(alignments, header))
        advanceOffset(line.length - offset, columns = false)
        return Start.LEAF
    }

    private fun startThematicBreak(container: BlockBuilder): Start {
        if (indented || !isThematicBreak(rest())) return Start.NONE
        closeUnmatchedBlocks()
        addChild(ThematicBreakBuilder())
        advanceOffset(line.length - offset, columns = false)
        return Start.LEAF
    }

    private fun startListItem(container: BlockBuilder): Start {
        if (indented && container !is ListBuilder) return Start.NONE
        if (container.depth + (if (container is ListBuilder) 1 else 2) > MAX_NESTING) return Start.NONE
        val data = parseListMarker(container) ?: return Start.NONE
        closeUnmatchedBlocks()
        val currentTip = tip
        if (currentTip !is ListBuilder || !currentTip.data.matches(data)) {
            addChild(ListBuilder(data))
        }
        addChild(ItemBuilder(data))
        return Start.CONTAINER
    }

    private fun startIndentedCode(container: BlockBuilder): Start {
        if (!indented || tip is ParagraphBuilder || blank) return Start.NONE
        advanceOffset(CODE_INDENT, columns = true)
        closeUnmatchedBlocks()
        addChild(CodeBlockBuilder(fenced = false))
        return Start.LEAF
    }

    /**
     * Aspoň tři stejné znaky `*`, `-` nebo `_`, mezi nimi jen mezery a tabulátory.
     * Ručně místo regexu – skupina s opakováním v Javě rekurzí přeteče na dlouhé řadě hvězdiček.
     */
    private fun isThematicBreak(s: String): Boolean {
        val c = s.firstOrNull() ?: return false
        if (c != '*' && c != '-' && c != '_') return false
        var count = 0
        for (ch in s) {
            when (ch) {
                c -> count++
                ' ', '\t' -> {}
                else -> return false
            }
        }
        return count >= 3
    }

    private fun parseListMarker(container: BlockBuilder): ListData? {
        if (indent >= CODE_INDENT) return null
        val rest = rest()
        val markerLength: Int
        val ordered: Boolean
        var start = 1
        var bulletChar = ' '
        var delimiter = ' '
        val bullet = BULLET_MARKER.find(rest)
        val ord = ORDERED_MARKER.find(rest)
        if (bullet != null) {
            ordered = false
            bulletChar = bullet.value[0]
            markerLength = 1
        } else if (ord != null && (container !is ParagraphBuilder || ord.groupValues[1] == "1")) {
            // Číslovaný seznam smí přerušit odstavec jen když začíná jedničkou.
            ordered = true
            start = ord.groupValues[1].toInt()
            delimiter = ord.groupValues[2][0]
            markerLength = ord.value.length
        } else {
            return null
        }

        val afterMarker = peek(nextNonspace + markerLength)
        if (afterMarker != EOL && afterMarker != ' ' && afterMarker != '\t') return null
        // Prázdná položka nesmí přerušit odstavec.
        if (container is ParagraphBuilder && Text.isBlank(line.substring(nextNonspace + markerLength))) return null

        val data = ListData(ordered, bulletChar, start, delimiter, padding = 0, markerOffset = indent)
        advanceNextNonspace()
        advanceOffset(markerLength, columns = true)
        val spacesStartCol = column
        val spacesStartOffset = offset
        do {
            advanceOffset(1, columns = true)
        } while (column - spacesStartCol < 5 && Text.isSpaceOrTab(peek(offset)))
        val blankItem = peek(offset) == EOL
        val spacesAfterMarker = column - spacesStartCol
        if (spacesAfterMarker >= 5 || spacesAfterMarker < 1 || blankItem) {
            // Obsah odsazený o 5+ mezer je odsazený kód – položce patří jen jedna mezera.
            data.padding = markerLength + 1
            column = spacesStartCol
            offset = spacesStartOffset
            if (Text.isSpaceOrTab(peek(offset))) advanceOffset(1, columns = true)
        } else {
            data.padding = markerLength + spacesAfterMarker
        }
        return data
    }

    companion object {
        const val EOL = '\n'
        private const val CODE_INDENT = 4

        /**
         * Nejvyšší hloubka zanoření kontejnerů. Hlubší `>` nebo seznamy se berou jako text –
         * jinak by patologický vstup (tisíce `>`) přetekl zásobník při rekurzivním průchodu.
         */
        const val MAX_NESTING = 100
        private val LINE_BREAK = Regex("\r\n|\r|\n")
        private val ATX_HEADING = Regex("^#{1,6}(?:[ \t]+|$)")
        private val ATX_CLOSING_ONLY = Regex("^[ \t]*#+[ \t]*$")
        private val ATX_CLOSING = Regex("[ \t]+#+[ \t]*$")
        private val OPENING_FENCE = Regex("^`{3,}(?!.*`)|^~{3,}")
        private val SETEXT_UNDERLINE = Regex("^(?:=+|-+)[ \t]*$")
        private val BULLET_MARKER = Regex("^[*+-]")
        private val ORDERED_MARKER = Regex("^(\\d{1,9})([.)])")
    }
}
