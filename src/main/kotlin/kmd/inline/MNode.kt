package kmd.inline

import kmd.ast.Code
import kmd.ast.Emphasis
import kmd.ast.HardBreak
import kmd.ast.Image
import kmd.ast.Inline
import kmd.ast.Link
import kmd.ast.SoftBreak
import kmd.ast.Strong
import kmd.ast.Text

/**
 * Měnitelný inline uzel s obousměrně propojenými sourozenci. Algoritmus pro důraz a odkazy
 * potřebuje přesouvat úseky sourozenců pod nový uzel, což se se spojovým seznamem dělá snadno.
 */
internal class MNode(
    val kind: Kind,
    var literal: String = "",
) {
    enum class Kind { ROOT, TEXT, CODE, EMPHASIS, STRONG, LINK, IMAGE, SOFT_BREAK, HARD_BREAK }

    var destination = ""
    var title: String? = null

    /** Hloubka podstromu (list = 0); hlídá se kvůli patologicky zanořenému vstupu. */
    var depth = 0
        private set

    var parent: MNode? = null
        private set
    var firstChild: MNode? = null
        private set
    var lastChild: MNode? = null
        private set
    var prev: MNode? = null
        private set
    var next: MNode? = null
        private set

    fun appendChild(child: MNode) {
        child.unlink()
        child.parent = this
        val last = lastChild
        if (last == null) {
            firstChild = child
        } else {
            last.next = child
            child.prev = last
        }
        lastChild = child
        if (child.depth + 1 > depth) depth = child.depth + 1
    }

    fun recomputeDepth() {
        depth = children().maxOfOrNull { it.depth + 1 } ?: 0
    }

    fun insertAfter(sibling: MNode) {
        sibling.unlink()
        sibling.next = next
        next?.prev = sibling
        sibling.prev = this
        next = sibling
        sibling.parent = parent
        if (sibling.next == null) parent?.lastChild = sibling
    }

    fun unlink() {
        val p = prev
        val n = next
        if (p != null) p.next = n else parent?.firstChild = n
        if (n != null) n.prev = p else parent?.lastChild = p
        parent = null
        prev = null
        next = null
    }

    private fun children(): List<MNode> {
        val out = mutableListOf<MNode>()
        var c = firstChild
        while (c != null) {
            out.add(c)
            c = c.next
        }
        return out
    }

    /** Převede děti na neměnné AST; sousední textové uzly sloučí a prázdné vynechá. */
    fun toAst(): List<Inline> {
        val out = mutableListOf<Inline>()
        val pending = StringBuilder()

        fun flush() {
            if (pending.isNotEmpty()) out.add(Text(pending.toString()))
            pending.clear()
        }
        for (c in children()) {
            when (c.kind) {
                Kind.TEXT -> pending.append(c.literal)
                Kind.CODE -> {
                    flush()
                    out.add(Code(c.literal))
                }
                Kind.EMPHASIS -> {
                    flush()
                    out.add(Emphasis(c.toAst()))
                }
                Kind.STRONG -> {
                    flush()
                    out.add(Strong(c.toAst()))
                }
                Kind.LINK -> {
                    flush()
                    out.add(Link(c.destination, c.title, c.toAst()))
                }
                Kind.IMAGE -> {
                    flush()
                    out.add(Image(c.destination, c.title, c.toAst()))
                }
                Kind.SOFT_BREAK -> {
                    flush()
                    out.add(SoftBreak)
                }
                Kind.HARD_BREAK -> {
                    flush()
                    out.add(HardBreak)
                }
                Kind.ROOT -> error("nested root")
            }
        }
        flush()
        return out
    }
}
