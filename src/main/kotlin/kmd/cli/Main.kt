package kmd.cli

import kmd.Markdown
import kmd.ast.Heading
import kmd.render.AstPrinter
import kmd.render.HtmlRenderer
import kmd.render.PlainTextRenderer
import kmd.util.Text
import java.io.IOException
import java.io.InputStream
import java.io.PrintStream
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import kotlin.system.exitProcess

private const val USAGE = """Použití: kmd [volby] [soubor.md]

Převede Markdown (CommonMark + tabulky GFM) do HTML. Bez souboru čte standardní vstup.

Volby:
  -o, --output SOUBOR  zapíše výstup do souboru místo na standardní výstup
      --full           vytvoří celou HTML stránku (titulek podle prvního nadpisu)
      --ast            místo HTML vypíše syntaktický strom
      --safe           zahodí odkazy javascript:, vbscript:, file: a data:
  -h, --help           zobrazí tuto nápovědu
"""

/** Rozparsované argumenty příkazové řádky. */
internal data class Options(
    val input: String? = null,
    val output: String? = null,
    val full: Boolean = false,
    val ast: Boolean = false,
    val safe: Boolean = false,
    val help: Boolean = false,
)

internal class UsageException(
    message: String,
) : Exception(message)

internal fun parseArgs(args: Array<String>): Options {
    var options = Options()
    var i = 0
    while (i < args.size) {
        when (val arg = args[i]) {
            "-h", "--help" -> options = options.copy(help = true)
            "--full" -> options = options.copy(full = true)
            "--ast" -> options = options.copy(ast = true)
            "--safe" -> options = options.copy(safe = true)
            "-o", "--output" -> {
                if (i + 1 >= args.size) throw UsageException("volba $arg potřebuje jméno souboru")
                options = options.copy(output = args[++i])
            }
            else -> {
                if (arg.startsWith("-") && arg != "-") throw UsageException("neznámá volba: $arg")
                if (options.input != null) throw UsageException("lze zadat jen jeden vstupní soubor")
                options = options.copy(input = arg)
            }
        }
        i++
    }
    if (options.ast && options.full) throw UsageException("--ast a --full nelze kombinovat")
    return options
}

/** Celý běh CLI; vrací návratový kód. Oddělené od [main] kvůli testům. */
internal fun run(
    args: Array<String>,
    stdin: InputStream,
    stdout: PrintStream,
    stderr: PrintStream,
): Int {
    val options =
        try {
            parseArgs(args)
        } catch (e: UsageException) {
            stderr.println("kmd: ${e.message}")
            stderr.print(USAGE)
            return 2
        }
    if (options.help) {
        stdout.print(USAGE)
        return 0
    }
    return try {
        val source =
            if (options.input == null || options.input == "-") {
                stdin.readBytes().toString(Charsets.UTF_8)
            } else {
                Files.readString(Path.of(options.input))
            }
        val document = Markdown.parse(source)
        val result =
            when {
                options.ast -> AstPrinter().print(document)
                options.full -> {
                    val title =
                        document.children
                            .filterIsInstance<Heading>()
                            .firstOrNull()
                            ?.let { PlainTextRenderer.render(it) } ?: options.input ?: "Dokument"
                    page(title, HtmlRenderer(options.safe).render(document))
                }
                else -> HtmlRenderer(options.safe).render(document)
            }
        if (options.output != null) {
            Files.writeString(Path.of(options.output), result)
        } else {
            stdout.print(result)
            stdout.flush()
        }
        0
    } catch (e: NoSuchFileException) {
        stderr.println("kmd: soubor neexistuje: ${e.file}")
        1
    } catch (e: IOException) {
        stderr.println("kmd: chyba při čtení/zápisu: ${e.message}")
        1
    }
}

private fun page(
    title: String,
    body: String,
): String =
    """
    |<!DOCTYPE html>
    |<html lang="cs">
    |<head>
    |<meta charset="utf-8">
    |<meta name="viewport" content="width=device-width, initial-scale=1">
    |<title>${Text.escapeHtml(title)}</title>
    |</head>
    |<body>
    |
    """.trimMargin() + body + "</body>\n</html>\n"

fun main(args: Array<String>) {
    val stdout = PrintStream(System.out, true, Charsets.UTF_8)
    val stderr = PrintStream(System.err, true, Charsets.UTF_8)
    exitProcess(run(args, System.`in`, stdout, stderr))
}
