package kmd

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource

class InlineParsingTest {
    /** Vykreslí jeden odstavec a vrátí jen jeho vnitřek. */
    private fun inline(md: String): String {
        val out = Markdown.toHtml(md)
        require(out.startsWith("<p>") && out.endsWith("</p>\n")) { "not a single paragraph: $out" }
        return out.removePrefix("<p>").removeSuffix("</p>\n")
    }

    @Nested
    inner class EmphasisRules {
        @ParameterizedTest(name = "{0} → {1}")
        @CsvSource(
            delimiter = '|',
            quoteCharacter = '\u0000',
            value = [
                "*a*            | <em>a</em>",
                "**a**          | <strong>a</strong>",
                "***a***        | <em><strong>a</strong></em>",
                "_a_            | <em>a</em>",
                "*a *           | *a *",
                "a * b *        | a * b *",
                "snake_case_var | snake_case_var",
                "in*tra*word    | in<em>tra</em>word",
                "in_tra_word    | in_tra_word",
                "*a **b** c*    | <em>a <strong>b</strong> c</em>",
                "**a *b* c**    | <strong>a <em>b</em> c</strong>",
                "*foo**bar*     | <em>foo**bar</em>",
                "**foo*         | *<em>foo</em>",
                "*foo**         | <em>foo</em>*",
                "*a _b* c_      | <em>a _b</em> c_",
                "__a__b         | __a__b",
                "**\"x\"**      | <strong>&quot;x&quot;</strong>",
            ],
        )
        fun `delimiter runs`(
            md: String,
            expected: String,
        ) {
            assertEquals(expected, inline(md))
        }

        @Test
        fun `punctuation affects flanking`() {
            // Za `*` je interpunkce a před ním písmeno → není left-flanking, nic se neotevře.
            assertEquals("a*&quot;foo&quot;*", inline("a*\"foo\"*"))
            assertEquals("<em>(<strong>foo</strong>)</em>", inline("*(**foo**)*"))
        }

        @Test
        fun `unicode whitespace and punctuation`() {
            assertEquals("* a *", inline("* a *"))
            assertEquals("<em>€</em>", inline("*€*"))
        }
    }

    @Nested
    inner class CodeSpans {
        @Test
        fun `backtick strings must match in length`() {
            assertEquals("<code>a``b</code>", inline("```a``b```"))
            assertEquals("``nezavřeno", inline("``nezavřeno"))
        }

        @Test
        fun `one surrounding space is stripped`() {
            assertEquals("<code>`x`</code>", inline("`` `x` ``"))
            assertEquals("<code>  </code>", inline("`  `"))
        }

        @Test
        fun `code span has priority over emphasis and escapes html`() {
            assertEquals("*<code>*&lt;b&gt;</code>", inline("*`*<b>`"))
        }

        @Test
        fun `newlines inside become spaces`() {
            assertEquals("<code>a b</code>", inline("`a\nb`"))
        }
    }

    @Nested
    inner class Links {
        @Test
        fun `inline link with title`() {
            assertEquals("<a href=\"/url\" title=\"t\">text</a>", inline("[text](/url \"t\")"))
        }

        @Test
        fun `destination in angle brackets may contain spaces`() {
            assertEquals("<a href=\"/m%C3%A1%20soubor\">x</a>", inline("[x](</má soubor>)"))
        }

        @Test
        fun `balanced parentheses in destination`() {
            assertEquals("<a href=\"/wiki/A_(b)\">w</a>", inline("[w](/wiki/A_(b))"))
        }

        @Test
        fun `links cannot be nested but images can contain links`() {
            assertEquals("[a <a href=\"/v\">b</a>](/out)", inline("[a [b](/v)](/out)"))
            assertEquals(
                "<a href=\"/odkaz\"><img src=\"/obr.png\" alt=\"logo\" /></a>",
                inline("[![logo](/obr.png)](/odkaz)"),
            )
        }

        @Test
        fun `emphasis does not cross link boundary`() {
            assertEquals("*<a href=\"/u\">foo*</a>", inline("*[foo*](/u)"))
        }

        @Test
        fun `image alt is plain text`() {
            assertEquals(
                "<img src=\"/a.png\" alt=\"Hlavní obrázek\" title=\"T\" />",
                inline("![*Hlavní* `obrázek`](/a.png 'T')"),
            )
        }

        @Test
        fun `autolinks`() {
            assertEquals(
                "<a href=\"https://example.com/a?b=c\">https://example.com/a?b=c</a>",
                inline("<https://example.com/a?b=c>"),
            )
            assertEquals("<a href=\"mailto:info@example.com\">info@example.com</a>", inline("<info@example.com>"))
            assertEquals("&lt;not a link&gt;", inline("<not a link>"))
        }

        @Test
        fun `collapsed and shortcut references`() {
            val md = "[Foo][] a [foo] a [x][foo]\n\n[foo]: /f\n"
            assertEquals(
                "<p><a href=\"/f\">Foo</a> a <a href=\"/f\">foo</a> a <a href=\"/f\">x</a></p>\n",
                Markdown.toHtml(md),
            )
        }
    }

    @Nested
    inner class EscapesAndEntities {
        @Test
        fun `backslash escapes punctuation only`() {
            assertEquals("*a* \\b", inline("\\*a\\* \\b"))
        }

        @Test
        fun `entities are decoded and re-escaped`() {
            assertEquals("© &amp; Ď ¾ &amp;neexistuje;", inline("&copy; &amp; &Dcaron; &frac34; &neexistuje;"))
            assertEquals("# Ӓ �", inline("&#35; &#x4D2; &#0;"))
        }

        @Test
        fun `raw html is escaped not passed through`() {
            assertEquals("&lt;script&gt;alert(1)&lt;/script&gt;", inline("<script>alert(1)</script>"))
        }
    }

    @Nested
    inner class LineBreaks {
        @Test
        fun `two trailing spaces make a hard break`() {
            assertEquals("a<br />\nb", inline("a  \nb"))
        }

        @Test
        fun `backslash at line end makes a hard break`() {
            assertEquals("a<br />\nb", inline("a\\\nb"))
        }

        @Test
        fun `single trailing space is a soft break`() {
            assertEquals("a\nb", inline("a \nb"))
        }

        @Test
        fun `trailing spaces at end of paragraph are dropped`() {
            assertEquals("a", inline("a   "))
        }
    }
}
