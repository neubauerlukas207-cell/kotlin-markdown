package kmd.inline

import kmd.ast.Inline
import kmd.util.Text
import java.util.regex.Pattern

/** Definice odkazu `[label]: destination "title"`. */
data class LinkReference(
    val destination: String,
    val title: String?,
)

/**
 * Druhá fáze: parsuje inline obsah odstavců, nadpisů a buněk tabulky.
 *
 * Text prochází zleva doprava. Kód, autolinky, escapy a entity se rozpoznají hned; `*`, `_`
 * a `[` se uloží jako textové uzly na zásobník oddělovačů/závorek. Při `]` se hledá cíl odkazu
 * a na konci (nebo uvnitř odkazu) se oddělovače spárují podle pravidel pro *delimiter runs*.
 */
class InlineParser(
    private val references: MutableMap<String, LinkReference>,
) {
    private var subject = ""
    private var pos = 0
    private var delimiters: Delimiter? = null
    private var brackets: Bracket? = null

    private class Delimiter(
        val node: MNode,
        val char: Char,
        var count: Int,
        val originalCount: Int,
        val canOpen: Boolean,
        val canClose: Boolean,
        var previous: Delimiter?,
        var next: Delimiter? = null,
    )

    private class Bracket(
        val node: MNode,
        val previous: Bracket?,
        val previousDelimiter: Delimiter?,
        /** Pozice hned za `[`. */
        val index: Int,
        val image: Boolean,
        var active: Boolean = true,
        var bracketAfter: Boolean = false,
    )

    /** Naparsuje inline obsah a vrátí uzly AST. */
    fun parse(content: String): List<Inline> {
        subject = content
        pos = 0
        delimiters = null
        brackets = null
        val root = MNode(MNode.Kind.ROOT)
        while (pos < subject.length) parseInline(root)
        processEmphasis(null)
        return root.toAst()
    }

    private fun peek(at: Int = pos): Char = if (at < subject.length) subject[at] else '\u0000'

    private fun matchAt(pattern: Pattern): String? {
        val m = pattern.matcher(subject).region(pos, subject.length)
        if (!m.lookingAt()) return null
        pos = m.end()
        return m.group()
    }

    private fun parseInline(block: MNode) {
        when (subject[pos]) {
            '\n' -> parseNewline(block)
            '\\' -> parseBackslash(block)
            '`' -> parseBackticks(block)
            '*', '_' -> handleDelimiters(subject[pos], block)
            '[' -> parseOpenBracket(block)
            '!' -> parseBang(block)
            ']' -> parseCloseBracket(block)
            '<' -> if (!parseAutolink(block)) appendText(block, consume(1))
            '&' -> parseEntity(block)
            else -> parseString(block)
        }
    }

    private fun consume(n: Int): String {
        val s = subject.substring(pos, pos + n)
        pos += n
        return s
    }

    private fun appendText(
        block: MNode,
        s: String,
    ): MNode = MNode(MNode.Kind.TEXT, s).also { block.appendChild(it) }

    private fun parseString(block: MNode) {
        val start = pos
        while (pos < subject.length && subject[pos] !in SPECIAL) pos++
        appendText(block, subject.substring(start, pos))
    }

    private fun parseNewline(block: MNode) {
        pos++
        val last = block.lastChild
        if (last != null && last.kind == MNode.Kind.TEXT && last.literal.endsWith(' ')) {
            // Dvě a více mezer na konci řádku = tvrdé zalomení.
            val hard = last.literal.endsWith("  ")
            last.literal = last.literal.trimEnd(' ')
            block.appendChild(MNode(if (hard) MNode.Kind.HARD_BREAK else MNode.Kind.SOFT_BREAK))
        } else {
            block.appendChild(MNode(MNode.Kind.SOFT_BREAK))
        }
        while (peek() == ' ') pos++
    }

    private fun parseBackslash(block: MNode) {
        pos++
        val c = peek()
        when {
            c == '\n' -> {
                pos++
                block.appendChild(MNode(MNode.Kind.HARD_BREAK))
            }
            pos < subject.length && Text.isEscapable(c) -> appendText(block, consume(1))
            else -> appendText(block, "\\")
        }
    }

    private fun parseBackticks(block: MNode) {
        val start = pos
        while (peek() == '`') pos++
        val ticks = pos - start
        val afterOpen = pos
        var i = pos
        while (i < subject.length) {
            if (subject[i] != '`') {
                i++
                continue
            }
            val runStart = i
            while (i < subject.length && subject[i] == '`') i++
            if (i - runStart == ticks) {
                var contents = subject.substring(afterOpen, runStart).replace('\n', ' ')
                if (contents.length >= 2 &&
                    contents[0] == ' ' &&
                    contents.last() == ' ' &&
                    contents.any { it != ' ' }
                ) {
                    contents = contents.substring(1, contents.length - 1)
                }
                pos = i
                block.appendChild(MNode(MNode.Kind.CODE, contents))
                return
            }
        }
        // Bez uzavírací sekvence stejné délky jsou backticky obyčejný text.
        pos = afterOpen
        appendText(block, "`".repeat(ticks))
    }

    private fun parseAutolink(block: MNode): Boolean {
        matchAt(EMAIL_AUTOLINK)?.let {
            val address = it.substring(1, it.length - 1)
            block.appendChild(link("mailto:" + Text.normalizeUri(address), address))
            return true
        }
        matchAt(URI_AUTOLINK)?.let {
            val uri = it.substring(1, it.length - 1)
            block.appendChild(link(Text.normalizeUri(uri), uri))
            return true
        }
        return false
    }

    private fun link(
        destination: String,
        text: String,
    ) = MNode(MNode.Kind.LINK).apply {
        this.destination = destination
        appendChild(MNode(MNode.Kind.TEXT, text))
    }

    private fun parseEntity(block: MNode) {
        val match = Text.matchEntity(subject, pos)
        if (match != null) {
            pos += match.second
            appendText(block, match.first)
        } else {
            appendText(block, consume(1))
        }
    }

    // ---- důraz ----

    private class DelimiterRun(
        val count: Int,
        val canOpen: Boolean,
        val canClose: Boolean,
    )

    /**
     * Zjistí délku běhu `*`/`_` a jestli je left-/right-flanking. U `_` navíc platí, že
     * uvnitř slova nemůže otevírat ani zavírat (`snake_case_name` zůstane textem).
     */
    private fun scanDelimiters(c: Char): DelimiterRun {
        val start = pos
        var end = pos
        while (end < subject.length && subject[end] == c) end++
        val before = if (start == 0) '\n'.code else subject.codePointBefore(start)
        val after = if (end >= subject.length) '\n'.code else subject.codePointAt(end)

        val afterWhitespace = Text.isUnicodeWhitespace(after)
        val afterPunctuation = Text.isUnicodePunctuation(after)
        val beforeWhitespace = Text.isUnicodeWhitespace(before)
        val beforePunctuation = Text.isUnicodePunctuation(before)

        val leftFlanking = !afterWhitespace && (!afterPunctuation || beforeWhitespace || beforePunctuation)
        val rightFlanking = !beforeWhitespace && (!beforePunctuation || afterWhitespace || afterPunctuation)
        val canOpen: Boolean
        val canClose: Boolean
        if (c == '_') {
            canOpen = leftFlanking && (!rightFlanking || beforePunctuation)
            canClose = rightFlanking && (!leftFlanking || afterPunctuation)
        } else {
            canOpen = leftFlanking
            canClose = rightFlanking
        }
        return DelimiterRun(end - start, canOpen, canClose)
    }

    private fun handleDelimiters(
        c: Char,
        block: MNode,
    ) {
        val run = scanDelimiters(c)
        val node = appendText(block, consume(run.count))
        if (run.canOpen || run.canClose) {
            val d = Delimiter(node, c, run.count, run.count, run.canOpen, run.canClose, previous = delimiters)
            delimiters?.next = d
            delimiters = d
        }
    }

    private fun removeDelimiter(d: Delimiter) {
        d.previous?.next = d.next
        if (d.next == null) delimiters = d.previous else d.next!!.previous = d.previous
    }

    /** Spáruje otevírací a zavírací oddělovače nad [stackBottom] a vytvoří uzly důrazu. */
    private fun processEmphasis(stackBottom: Delimiter?) {
        // Pro každý znak, schopnost otevírat a délku mod 3 si pamatujeme, kam až nemá smysl hledat.
        val openersBottom = HashMap<Int, Delimiter?>()

        fun bottomKey(d: Delimiter) = (if (d.char == '_') 0 else 6) + (if (d.canOpen) 3 else 0) + d.originalCount % 3

        var closer = delimiters
        while (closer != null && closer.previous !== stackBottom) closer = closer.previous

        while (closer != null) {
            if (!closer.canClose) {
                closer = closer.next
                continue
            }
            val key = bottomKey(closer)
            val bottom = if (openersBottom.containsKey(key)) openersBottom[key] else stackBottom
            var opener = closer.previous
            var found = false
            while (opener != null && opener !== stackBottom && opener !== bottom) {
                // Pravidlo „násobku 3“: *foo**bar* se nespáruje jako ** uvnitř *.
                val oddMatch =
                    (closer.canOpen || opener.canClose) &&
                        closer.originalCount % 3 != 0 &&
                        (opener.originalCount + closer.originalCount) % 3 == 0
                if (opener.char == closer.char && opener.canOpen && !oddMatch) {
                    found = true
                    break
                }
                opener = opener.previous
            }

            val oldCloser: Delimiter = closer
            if (found && opener != null) {
                val use = if (closer.count >= 2 && opener.count >= 2) 2 else 1
                val openerNode = opener.node
                val closerNode = closer.node
                opener.count -= use
                closer.count -= use
                openerNode.literal = openerNode.literal.dropLast(use)
                closerNode.literal = closerNode.literal.dropLast(use)

                val emphasis = MNode(if (use == 1) MNode.Kind.EMPHASIS else MNode.Kind.STRONG)
                var tmp = openerNode.next
                while (tmp != null && tmp !== closerNode) {
                    val next = tmp.next
                    tmp.unlink()
                    emphasis.appendChild(tmp)
                    tmp = next
                }
                openerNode.insertAfter(emphasis)

                // Oddělovače mezi párem už nic neotevřou.
                var between = closer.previous
                while (between != null && between !== opener) {
                    val prev = between.previous
                    removeDelimiter(between)
                    between = prev
                }
                if (opener.count == 0) {
                    openerNode.unlink()
                    removeDelimiter(opener)
                }
                if (closer.count == 0) {
                    closerNode.unlink()
                    val next = closer.next
                    removeDelimiter(closer)
                    closer = next
                }
            } else {
                closer = closer.next
                openersBottom[key] = oldCloser.previous
                if (!oldCloser.canOpen) removeDelimiter(oldCloser)
            }
        }

        while (delimiters != null && delimiters !== stackBottom) removeDelimiter(delimiters!!)
    }

    // ---- odkazy a obrázky ----

    private fun addBracket(
        node: MNode,
        index: Int,
        image: Boolean,
    ) {
        brackets?.bracketAfter = true
        brackets = Bracket(node, brackets, delimiters, index, image)
    }

    private fun parseOpenBracket(block: MNode) {
        pos++
        addBracket(appendText(block, "["), pos, image = false)
    }

    private fun parseBang(block: MNode) {
        pos++
        if (peek() == '[') {
            pos++
            addBracket(appendText(block, "!["), pos, image = true)
        } else {
            appendText(block, "!")
        }
    }

    private fun parseCloseBracket(block: MNode) {
        val closePos = pos
        pos++
        val opener = brackets
        if (opener == null) {
            appendText(block, "]")
            return
        }
        if (!opener.active) {
            appendText(block, "]")
            brackets = opener.previous
            return
        }

        var destination: String? = null
        var title: String? = null
        var matched = false
        val afterClose = pos

        // Inline odkaz: [text](cíl "titulek")
        if (peek() == '(') {
            pos++
            skipSpacesAndNewline()
            val dest = parseLinkDestination()
            if (dest != null) {
                val beforeTitle = pos
                skipSpacesAndNewline()
                // Titulek musí být od cíle oddělený mezerou.
                val t = if (pos > beforeTitle) parseLinkTitle() else null
                skipSpacesAndNewline()
                if (peek() == ')') {
                    pos++
                    destination = dest
                    title = t
                    matched = true
                }
            }
            if (!matched) pos = afterClose
        }

        // Odkaz přes referenci: [text][label], [text][] nebo [text]
        if (!matched) {
            val beforeLabel = pos
            val n = parseLinkLabel()
            val label =
                when {
                    n > 2 -> subject.substring(beforeLabel + 1, beforeLabel + n - 1)
                    !opener.bracketAfter -> subject.substring(opener.index, closePos)
                    else -> null
                }
            if (n == 0) pos = afterClose
            val ref = label?.let { references[Text.normalizeLabel(it)] }
            if (ref != null) {
                destination = ref.destination
                title = ref.title
                matched = true
            }
        }

        if (!matched) {
            brackets = opener.previous
            pos = afterClose
            appendText(block, "]")
            return
        }

        val node = MNode(if (opener.image) MNode.Kind.IMAGE else MNode.Kind.LINK)
        node.destination = destination!!
        node.title = title
        var tmp = opener.node.next
        while (tmp != null) {
            val next = tmp.next
            tmp.unlink()
            node.appendChild(tmp)
            tmp = next
        }
        block.appendChild(node)
        processEmphasis(opener.previousDelimiter)
        brackets = opener.previous
        opener.node.unlink()

        // Odkaz nesmí obsahovat jiný odkaz – starší otevírací `[` už nejsou aktivní.
        if (!opener.image) {
            var b = brackets
            while (b != null) {
                if (!b.image) b.active = false
                b = b.previous
            }
        }
    }

    private fun skipSpacesAndNewline() {
        while (peek() == ' ' || peek() == '\t') pos++
        if (peek() == '\n') pos++
        while (peek() == ' ' || peek() == '\t') pos++
    }

    /** `[label]` – vrací délku včetně závorek, nebo 0. Návěští má nejvýš 999 znaků. */
    private fun parseLinkLabel(): Int {
        if (peek() != '[') return 0
        var i = pos + 1
        while (i < subject.length) {
            when (subject[i]) {
                '\\' -> i += if (i + 1 < subject.length) 2 else 1
                '[' -> return 0
                ']' -> {
                    if (i - pos - 1 > 999) return 0
                    val len = i + 1 - pos
                    pos = i + 1
                    return len
                }
                else -> i++
            }
        }
        return 0
    }

    private fun parseLinkDestination(): String? {
        if (peek() == '<') {
            var i = pos + 1
            while (i < subject.length) {
                when (subject[i]) {
                    '\\' -> i += if (i + 1 < subject.length && subject[i + 1] != '\n') 2 else 1
                    '<', '\n' -> return null
                    '>' -> {
                        val raw = subject.substring(pos + 1, i)
                        pos = i + 1
                        return Text.normalizeUri(Text.unescape(raw))
                    }
                    else -> i++
                }
            }
            return null
        }
        val start = pos
        var parens = 0
        while (pos < subject.length) {
            val c = subject[pos]
            when {
                c == '\\' && pos + 1 < subject.length && Text.isEscapable(subject[pos + 1]) -> pos += 2
                c == '(' -> {
                    pos++
                    parens++
                }
                c == ')' -> {
                    if (parens < 1) break
                    pos++
                    parens--
                }
                c.code <= 0x20 -> break
                else -> pos++
            }
        }
        if (pos == start && peek() != ')') return null
        if (parens != 0) {
            pos = start
            return null
        }
        return Text.normalizeUri(Text.unescape(subject.substring(start, pos)))
    }

    private fun parseLinkTitle(): String? {
        val open = peek()
        val close =
            when (open) {
                '"' -> '"'
                '\'' -> '\''
                '(' -> ')'
                else -> return null
            }
        var i = pos + 1
        while (i < subject.length) {
            val c = subject[i]
            when {
                c == '\\' && i + 1 < subject.length -> i += 2
                c == close -> {
                    val raw = subject.substring(pos + 1, i)
                    pos = i + 1
                    return Text.unescape(raw)
                }
                open == '(' && c == '(' -> return null
                else -> i++
            }
        }
        return null
    }

    /**
     * Zkusí na začátku [s] přečíst definici odkazu a uložit ji. Vrací počet spotřebovaných
     * znaků (0 = nejde o definici). První definice daného návěští vyhrává.
     */
    fun parseReference(s: String): Int {
        subject = s
        pos = 0
        val labelLength = parseLinkLabel()
        if (labelLength == 0) return 0
        val rawLabel = subject.substring(1, labelLength - 1)
        if (peek() != ':') return 0
        pos++
        skipSpacesAndNewline()
        val destination = parseLinkDestination() ?: return 0
        if (destination.isEmpty() && subject[pos - 1] != '>') return 0

        val beforeTitle = pos
        skipSpacesAndNewline()
        var title: String? = if (pos != beforeTitle) parseLinkTitle() else null
        if (title == null) pos = beforeTitle

        var atLineEnd = skipToLineEnd()
        if (!atLineEnd && title != null) {
            // Titulek, za kterým něco je, neplatí – zkusíme definici bez něj.
            title = null
            pos = beforeTitle
            atLineEnd = skipToLineEnd()
        }
        if (!atLineEnd) return 0

        val normalized = Text.normalizeLabel(rawLabel)
        if (normalized.isEmpty()) return 0
        references.putIfAbsent(normalized, LinkReference(destination, title))
        return pos
    }

    private fun skipToLineEnd(): Boolean {
        var i = pos
        while (i < subject.length && (subject[i] == ' ' || subject[i] == '\t')) i++
        if (i < subject.length && subject[i] != '\n') return false
        pos = if (i < subject.length) i + 1 else i
        return true
    }

    companion object {
        private const val SPECIAL = "\n\\`*_[]!<&"
        private val URI_AUTOLINK = Pattern.compile("<[A-Za-z][A-Za-z0-9.+-]{1,31}:[^<>\\x00-\\x20]*>")
        private val EMAIL_AUTOLINK =
            Pattern.compile(
                "<[a-zA-Z0-9.!#$%&'*+/=?^_`{|}~-]+@[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?" +
                    "(?:\\.[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?)*>",
            )
    }
}
