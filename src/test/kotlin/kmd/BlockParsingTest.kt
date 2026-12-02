package kmd

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

class BlockParsingTest {
    private fun html(md: String) = Markdown.toHtml(md)

    @Nested
    inner class Headings {
        @Test
        fun `atx heading levels and closing hashes`() {
            assertEquals("<h1>Nadpis</h1>\n<h3>Třetí</h3>\n", html("# Nadpis #\n### Třetí ###   \n"))
        }

        @Test
        fun `seven hashes is a paragraph`() {
            assertEquals("<p>####### moc</p>\n", html("####### moc"))
        }

        @Test
        fun `hash without space is not a heading`() {
            assertEquals("<p>#tag</p>\n", html("#tag"))
        }

        @Test
        fun `setext heading takes the whole paragraph`() {
            assertEquals("<h1>první\ndruhý</h1>\n", html("první\ndruhý\n===\n"))
            assertEquals("<h2>Pod</h2>\n", html("Pod\n---\n"))
        }

        @Test
        fun `dashes after blank line are a thematic break`() {
            assertEquals("<p>text</p>\n<hr />\n", html("text\n\n---\n"))
        }
    }

    @Nested
    inner class CodeBlocks {
        @Test
        fun `fenced code keeps content verbatim and escapes html`() {
            val md = "```kotlin\nval x = a < b && c\n\n  odsazení\n```\n"
            assertEquals(
                "<pre><code class=\"language-kotlin\">val x = a &lt; b &amp;&amp; c\n\n  odsazení\n</code></pre>\n",
                html(md),
            )
        }

        @Test
        fun `closing fence must be at least as long as opening`() {
            assertEquals("<pre><code>a\n```\nb\n</code></pre>\n", html("````\na\n```\nb\n````\n"))
        }

        @Test
        fun `unclosed fence runs to end of document`() {
            assertEquals("<pre><code>kód\n\n</code></pre>\n", html("```\nkód\n\n"))
        }

        @Test
        fun `fence indentation is removed from content`() {
            assertEquals("<pre><code>a\n b\nc\n</code></pre>\n", html("  ```\n  a\n   b\nc\n  ```\n"))
        }

        @Test
        fun `indented code drops trailing blank lines`() {
            assertEquals("<pre><code>a\n\nb\n</code></pre>\n", html("    a\n\n    b\n\n\n"))
        }

        @Test
        fun `indented code cannot interrupt a paragraph`() {
            assertEquals("<p>text\npokračování</p>\n", html("text\n    pokračování\n"))
        }
    }

    @Nested
    inner class Quotes {
        @Test
        fun `lazy continuation stays in the quote`() {
            assertEquals("<blockquote>\n<p>a\nb</p>\n</blockquote>\n", html("> a\nb\n"))
        }

        @Test
        fun `blank line ends the quote`() {
            assertEquals(
                "<blockquote>\n<p>a</p>\n</blockquote>\n<p>b</p>\n",
                html("> a\n\nb\n"),
            )
        }

        @Test
        fun `nested quotes`() {
            assertEquals(
                "<blockquote>\n<blockquote>\n<p>hluboko</p>\n</blockquote>\n</blockquote>\n",
                html(">> hluboko\n"),
            )
        }
    }

    @Nested
    inner class Lists {
        @Test
        fun `tight bullet list`() {
            assertEquals("<ul>\n<li>a</li>\n<li>b</li>\n</ul>\n", html("- a\n- b\n"))
        }

        @Test
        fun `blank line between items makes the list loose`() {
            assertEquals("<ul>\n<li>\n<p>a</p>\n</li>\n<li>\n<p>b</p>\n</li>\n</ul>\n", html("- a\n\n- b\n"))
        }

        @Test
        fun `ordered list keeps start number`() {
            assertEquals("<ol start=\"3\">\n<li>tři</li>\n<li>čtyři</li>\n</ol>\n", html("3. tři\n4. čtyři\n"))
        }

        @Test
        fun `changing the bullet starts a new list`() {
            assertEquals("<ul>\n<li>a</li>\n</ul>\n<ul>\n<li>b</li>\n</ul>\n", html("- a\n* b\n"))
        }

        @Test
        fun `nested lists by content indentation`() {
            val md = "1. jedna\n   - vnořená\n     - hlubší\n2. dva\n"
            val expected =
                "<ol>\n<li>jedna\n<ul>\n<li>vnořená\n<ul>\n<li>hlubší</li>\n</ul>\n</li>\n</ul>\n</li>\n" +
                    "<li>dva</li>\n</ol>\n"
            assertEquals(expected, html(md))
        }

        @Test
        fun `insufficient indentation does not nest`() {
            assertEquals("<ul>\n<li>a</li>\n<li>b</li>\n</ul>\n", html("- a\n - b\n"))
        }

        @Test
        fun `only list starting with 1 can interrupt a paragraph`() {
            assertEquals("<p>rok\n2024. byl dobrý</p>\n", html("rok\n2024. byl dobrý\n"))
            assertEquals("<p>text</p>\n<ol>\n<li>bod</li>\n</ol>\n", html("text\n1. bod\n"))
        }

        @Test
        fun `code block inside list item`() {
            val md = "- položka\n\n      kód\n"
            assertEquals("<ul>\n<li>\n<p>položka</p>\n<pre><code>kód\n</code></pre>\n</li>\n</ul>\n", html(md))
        }

        @Test
        fun `tab after marker counts as indentation`() {
            assertEquals("<ul>\n<li>a\n<ul>\n<li>b</li>\n</ul>\n</li>\n</ul>\n", html("-\ta\n\t- b\n"))
        }
    }

    @Nested
    inner class References {
        @Test
        fun `definition is removed and can be used before it is defined`() {
            assertEquals(
                "<p><a href=\"/kde\" title=\"Titulek\">odkaz</a></p>\n",
                html("[odkaz]\n\n[ODKAZ]: /kde \"Titulek\"\n"),
            )
        }

        @Test
        fun `first definition wins`() {
            assertEquals("<p><a href=\"/prvni\">x</a></p>\n", html("[x]: /prvni\n[x]: /druha\n\n[x]\n"))
        }

        @Test
        fun `undefined reference stays as text`() {
            assertEquals("<p>[nic]</p>\n", html("[nic]\n"))
        }
    }

    @Test
    fun `crlf and cr line endings are normalized`() {
        assertEquals("<h1>a</h1>\n<p>b\nc</p>\n", html("# a\r\nb\rc\r\n"))
    }

    @Test
    fun `empty and blank input produce empty output`() {
        assertEquals("", html(""))
        assertEquals("", html("\n  \n\t\n"))
    }

    @Test
    fun `null character is replaced`() {
        assertEquals("<p>a�b</p>\n", html("a\u0000b"))
    }
}
