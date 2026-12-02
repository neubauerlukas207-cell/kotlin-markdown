package kmd

import kmd.ast.BlockQuote
import kmd.ast.Emphasis
import kmd.ast.Inline
import kmd.ast.Paragraph
import kmd.ast.Strong
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import java.util.concurrent.TimeUnit

/**
 * Vstupy, na kterých naivní parsery padají na přetečení zásobníku nebo běží kvadraticky.
 * Každý test má časový limit; výstup musí zůstat rozumný.
 */
@Timeout(value = 10, unit = TimeUnit.SECONDS)
class PathologicalInputTest {
    @Test
    fun `thousands of nested block quotes are capped`() {
        val doc = Markdown.parse(">".repeat(20_000) + " a")
        var depth = 0
        var block: Any = doc.children.single()
        while (block is BlockQuote) {
            depth++
            block = block.children.single()
        }
        assertTrue(depth in 90..100, "depth $depth")
        assertTrue(block is Paragraph)
        Markdown.toHtml(">".repeat(20_000) + " a")
    }

    @Test
    fun `deeply nested lists do not overflow`() {
        val md = (0 until 3_000).joinToString("") { "  ".repeat(it) + "- a\n" }
        val html = Markdown.toHtml(md)
        assertTrue(html.startsWith("<ul>\n<li>a\n<ul>"))
    }

    @Test
    fun `deeply nested emphasis is capped`() {
        val n = 40_000
        val doc = Markdown.parse("*".repeat(n) + "a" + "*".repeat(n))
        var depth = 0
        var nodes: List<Inline> = (doc.children.single() as Paragraph).children
        while (true) {
            val wrapper = nodes.firstOrNull { it is Emphasis || it is Strong } ?: break
            depth++
            nodes = if (wrapper is Strong) wrapper.children else (wrapper as Emphasis).children
        }
        assertTrue(depth in 90..100, "depth $depth")
    }

    @Test
    fun `nested images are capped`() {
        val n = 20_000
        val html = Markdown.toHtml("![".repeat(n) + "a" + "](u)".repeat(n))
        assertTrue(html.startsWith("<p>"))
    }

    @Test
    fun `many unmatched openers stay linear`() {
        val n = 100_000
        assertEquals("<p>${"[".repeat(n)}a${"]".repeat(n)}</p>\n", Markdown.toHtml("[".repeat(n) + "a" + "]".repeat(n)))
        assertEquals("<p>${"[a".repeat(n)}</p>\n", Markdown.toHtml("[a".repeat(n)))
        Markdown.toHtml("*a _b ".repeat(n))
        Markdown.toHtml("[a](b".repeat(n))
        Markdown.toHtml((1..2_000).joinToString("") { "`".repeat(it) + "a" })
    }

    @Test
    fun `unclosed titles and parentheses in destinations stay linear`() {
        val n = 50_000
        Markdown.toHtml("[a](b \"" + "x[a](b ".repeat(n))
        Markdown.toHtml("[a](b(".repeat(n))
        // Zanoření závorek do 32 úrovní se ještě podporuje.
        val nested = "(".repeat(32) + ")".repeat(32)
        assertEquals("<p><a href=\"$nested\">a</a></p>\n", Markdown.toHtml("[a]($nested)"))
    }

    @Test
    fun `very long email autolink`() {
        val domain = "a.".repeat(50_000) + "cz"
        assertEquals(
            "<p><a href=\"mailto:x@$domain\">x@$domain</a></p>\n",
            Markdown.toHtml("<x@$domain>"),
        )
        assertEquals("<p>&lt;x@$domain</p>\n", Markdown.toHtml("<x@$domain"))
    }

    @Test
    fun `many reference definitions`() {
        val md = (1..50_000).joinToString("") { "[r$it]: /u$it\n" } + "[r49999]\n"
        assertEquals("<p><a href=\"/u49999\">r49999</a></p>\n", Markdown.toHtml(md))
    }
}
