package kmd

import kmd.ast.Document
import kmd.block.BlockParser
import kmd.render.HtmlRenderer

/**
 * Vstupní bod knihovny.
 *
 * ```kotlin
 * val html = Markdown.toHtml("# Ahoj *světe*")   // <h1>Ahoj <em>světe</em></h1>
 * val doc = Markdown.parse(text)                 // AST pro vlastní zpracování
 * ```
 */
object Markdown {
    /** Naparsuje Markdown do AST. Parser je bezstavový – každé volání má vlastní instanci. */
    fun parse(text: String): Document = BlockParser().parse(text)

    /** Naparsuje a vykreslí do HTML. */
    fun toHtml(
        text: String,
        safe: Boolean = false,
    ): String = HtmlRenderer(safe).render(parse(text))
}
