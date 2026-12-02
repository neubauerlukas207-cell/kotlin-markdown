package kmd.cli

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.Path

class MainTest {
    private class Result(
        val code: Int,
        val out: String,
        val err: String,
    )

    private fun cli(
        vararg args: String,
        stdin: String = "",
    ): Result {
        val out = ByteArrayOutputStream()
        val err = ByteArrayOutputStream()
        val code =
            run(
                arrayOf(*args),
                stdin.byteInputStream(Charsets.UTF_8),
                PrintStream(out, true, Charsets.UTF_8),
                PrintStream(err, true, Charsets.UTF_8),
            )
        return Result(code, out.toString(Charsets.UTF_8), err.toString(Charsets.UTF_8))
    }

    @Test
    fun `reads stdin and writes html`() {
        val r = cli(stdin = "# Žluťoučký kůň\n")
        assertEquals(0, r.code)
        assertEquals("<h1>Žluťoučký kůň</h1>\n", r.out)
    }

    @Test
    fun `reads file and writes output file`(
        @TempDir dir: Path,
    ) {
        val input = dir.resolve("in.md")
        val output = dir.resolve("out.html")
        Files.writeString(input, "*a*")
        val r = cli(input.toString(), "-o", output.toString())
        assertEquals(0, r.code)
        assertEquals("", r.out)
        assertEquals("<p><em>a</em></p>\n", Files.readString(output))
    }

    @Test
    fun `full page uses first heading as title`() {
        val r = cli("--full", stdin = "text\n\n## Titulek & <spol>\n")
        assertEquals(0, r.code)
        assertTrue(r.out.startsWith("<!DOCTYPE html>"), r.out)
        assertTrue("<title>Titulek &amp; &lt;spol&gt;</title>" in r.out, r.out)
        assertTrue(r.out.trimEnd().endsWith("</html>"))
    }

    @Test
    fun `ast mode prints tree`() {
        val r = cli("--ast", stdin = "> a")
        assertEquals("Document\n  BlockQuote\n    Paragraph\n      Text \"a\"\n", r.out)
    }

    @Test
    fun `missing file is an error with exit code 1`() {
        val r = cli("neexistuje.md")
        assertEquals(1, r.code)
        assertTrue("soubor neexistuje" in r.err, r.err)
    }

    @Test
    fun `unknown option is a usage error`() {
        val r = cli("--bogus")
        assertEquals(2, r.code)
        assertTrue("neznámá volba" in r.err)
        assertTrue("Použití" in r.err)
    }

    @Test
    fun `help goes to stdout`() {
        val r = cli("--help")
        assertEquals(0, r.code)
        assertTrue(r.out.startsWith("Použití"))
    }

    @Test
    fun `argument parsing`() {
        assertEquals(
            Options(input = "a.md", output = "b.html", safe = true),
            parseArgs(arrayOf("--safe", "a.md", "--output", "b.html")),
        )
        assertThrows(UsageException::class.java) { parseArgs(arrayOf("-o")) }
        assertThrows(UsageException::class.java) { parseArgs(arrayOf("a.md", "b.md")) }
        assertThrows(UsageException::class.java) { parseArgs(arrayOf("--ast", "--full")) }
    }
}
