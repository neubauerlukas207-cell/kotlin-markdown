package kmd

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory

/**
 * Příklady ze specifikace CommonMark 0.31.2 (CC-BY-SA 4.0, viz `resources/commonmark/NOTICE.md`).
 *
 * Každý příklad je samostatný dynamický test. Výjimky v [EXCLUDED] používají surové HTML,
 * které parser záměrně escapuje místo propuštění.
 */
class CommonMarkSpecTest {
    data class Example(
        val number: Int,
        val section: String,
        val markdown: String,
        val html: String,
    )

    @TestFactory
    fun specExamples(): List<DynamicTest> =
        examples
            .filter { it.number !in EXCLUDED }
            .map { ex ->
                DynamicTest.dynamicTest("#${ex.number} ${ex.section}") {
                    assertEquals(ex.html, Markdown.toHtml(ex.markdown), "markdown:\n${ex.markdown}")
                }
            }

    @Test
    fun `excluded examples really contain raw HTML`() {
        val byNumber = examples.associateBy { it.number }
        for (n in EXCLUDED) {
            val ex = byNumber.getValue(n)
            assertTrue(HTML_TAG.containsMatchIn(ex.markdown), "example $n is excluded but has no raw HTML")
        }
    }

    @Test
    fun `covers the expected sections`() {
        val sections = examples.map { it.section }.toSet()
        assertTrue("Emphasis and strong emphasis" in sections)
        assertTrue("List items" in sections)
        assertTrue("HTML blocks" !in sections)
        assertTrue(examples.size > 550, "only ${examples.size} examples loaded")
    }

    companion object {
        private val HTML_TAG = Regex("</?[A-Za-z][A-Za-z0-9-]*[^>]*>|<!--")

        /** Příklady se surovým HTML mimo sekce HTML blocks / Raw HTML. */
        private val EXCLUDED: Set<Int> =
            setOf(21, 31, 201, 308, 309, 344, 475, 476, 477, 491, 494, 524, 536, 642, 643)

        val examples: List<Example> by lazy { load() }

        private fun load(): List<Example> {
            val text =
                CommonMarkSpecTest::class.java
                    .getResource("/commonmark/spec-0.31.2-examples.txt")!!
                    .readText(Charsets.UTF_8)
            val header = Regex("^%%% example (\\d+) \\| (.+)$")
            val result = mutableListOf<Example>()
            val lines = text.split("\n")
            var i = 0
            while (i < lines.size) {
                val m = header.find(lines[i])
                if (m == null) {
                    i++
                    continue
                }
                val md = StringBuilder()
                val html = StringBuilder()
                i++
                while (lines[i] != "%%% html") md.append(lines[i++]).append('\n')
                i++
                while (lines[i] != "%%% end") html.append(lines[i++]).append('\n')
                result.add(Example(m.groupValues[1].toInt(), m.groupValues[2], md.toString(), html.toString()))
                i++
            }
            return result
        }
    }
}
