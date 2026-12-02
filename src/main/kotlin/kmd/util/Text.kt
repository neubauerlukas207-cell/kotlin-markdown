package kmd.util

import java.util.Locale

/** Pomocné funkce pro práci s textem sdílené blokovým i inline parserem a rendererem. */
internal object Text {
    private const val ESCAPABLE = "!\"#$%&'()*+,-./:;<=>?@[\\]^_`{|}~"

    /** Znaky, které v URL zůstanou beze změny (stejná sada jako commonmark.js / mdurl). */
    private const val URL_SAFE = ";/?:@&=+$,-_.!~*'()#"

    private val entityPattern = Regex("^&(?:#[xX][0-9a-fA-F]{1,6}|#[0-9]{1,7}|[A-Za-z][A-Za-z0-9]{1,31});")

    fun isEscapable(c: Char): Boolean = ESCAPABLE.indexOf(c) >= 0

    fun isSpaceOrTab(c: Char): Boolean = c == ' ' || c == '\t'

    /** Unicode whitespace podle CommonMark: kategorie Zs, tabulátor, LF, FF, CR. */
    fun isUnicodeWhitespace(codePoint: Int): Boolean =
        codePoint == '\t'.code ||
            codePoint == '\n'.code ||
            codePoint == '\u000C'.code ||
            codePoint == '\r'.code ||
            Character.getType(codePoint) == Character.SPACE_SEPARATOR.toInt()

    /** Unicode interpunkce podle CommonMark 0.31: kategorie P* a S*. */
    fun isUnicodePunctuation(codePoint: Int): Boolean =
        when (Character.getType(codePoint).toByte()) {
            Character.CONNECTOR_PUNCTUATION,
            Character.DASH_PUNCTUATION,
            Character.START_PUNCTUATION,
            Character.END_PUNCTUATION,
            Character.INITIAL_QUOTE_PUNCTUATION,
            Character.FINAL_QUOTE_PUNCTUATION,
            Character.OTHER_PUNCTUATION,
            Character.MATH_SYMBOL,
            Character.CURRENCY_SYMBOL,
            Character.MODIFIER_SYMBOL,
            Character.OTHER_SYMBOL,
            -> true
            else -> false
        }

    fun isBlank(s: CharSequence): Boolean = s.all { it == ' ' || it == '\t' || it == '\n' || it == '\r' }

    fun escapeHtml(s: String): String {
        if (s.none { it == '&' || it == '<' || it == '>' || it == '"' }) return s
        val sb = StringBuilder(s.length + 16)
        for (c in s) {
            when (c) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    /**
     * Normalizace návěští odkazu: oříznutí, sloučení bílých znaků a case folding,
     * aby `[Foo  Bar]` a `[foo bar]` odkazovaly na stejnou definici.
     */
    fun normalizeLabel(label: String): String =
        label
            .trim()
            .replace(Regex("[ \t\r\n]+"), " ")
            .lowercase(Locale.ROOT)
            .uppercase(Locale.ROOT)

    /**
     * Zpracuje backslash escapy a entity (`\*` → `*`, `&amp;` → `&`). Používá se pro cíle
     * a titulky odkazů a info řetězce kódových bloků.
     */
    fun unescape(s: String): String {
        if (s.indexOf('\\') < 0 && s.indexOf('&') < 0) return s
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length && isEscapable(s[i + 1])) {
                sb.append(s[i + 1])
                i += 2
            } else if (c == '&') {
                val match = entityPattern.find(s.substring(i))
                val decoded = match?.let { decodeEntity(it.value) }
                if (match != null && decoded != null) {
                    sb.append(decoded)
                    i += match.value.length
                } else {
                    sb.append(c)
                    i++
                }
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }

    /** Pokusí se najít entitu na začátku [s]; vrací (dekódovaný text, délka) nebo `null`. */
    fun matchEntity(
        s: CharSequence,
        start: Int,
    ): Pair<String, Int>? {
        val end = minOf(s.length, start + 40)
        val match = entityPattern.find(s.subSequence(start, end)) ?: return null
        val decoded = decodeEntity(match.value) ?: return null
        return decoded to match.value.length
    }

    /** `&#35;`, `&#x22;` nebo pojmenovaná entita; neznámé jméno vrací `null`. */
    fun decodeEntity(entity: String): String? {
        val body = entity.substring(1, entity.length - 1)
        if (body.startsWith("#")) {
            val code =
                if (body.length > 1 && (body[1] == 'x' || body[1] == 'X')) {
                    body.substring(2).toIntOrNull(16)
                } else {
                    body.substring(1).toIntOrNull()
                } ?: return null
            val valid = code in 1..0x10FFFF && code !in 0xD800..0xDFFF
            return String(Character.toChars(if (valid) code else 0xFFFD))
        }
        return Entities.lookup(body)
    }

    /**
     * Procentuální kódování URL: znaky mimo bezpečnou sadu se zakódují jako UTF-8,
     * existující platné sekvence `%XX` zůstanou.
     */
    fun normalizeUri(uri: String): String {
        val sb = StringBuilder(uri.length + 8)
        var i = 0
        while (i < uri.length) {
            val c = uri[i]
            when {
                c == '%' && i + 2 < uri.length && isHex(uri[i + 1]) && isHex(uri[i + 2]) -> {
                    sb.append(uri, i, i + 3)
                    i += 3
                    continue
                }
                c.code < 128 && (c.isLetterOrDigit() || URL_SAFE.indexOf(c) >= 0) -> sb.append(c)
                else -> {
                    val cp = uri.codePointAt(i)
                    val bytes = String(Character.toChars(cp)).toByteArray(Charsets.UTF_8)
                    for (b in bytes) sb.append('%').append("%02X".format(b.toInt() and 0xFF))
                    i += Character.charCount(cp)
                    continue
                }
            }
            i++
        }
        return sb.toString()
    }

    private fun isHex(c: Char) = c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F'
}

/** Tabulka pojmenovaných HTML5 entit načtená líně z resource souboru. */
internal object Entities {
    private val table: Map<String, String> by lazy {
        val stream =
            Entities::class.java.getResourceAsStream("/kmd/entities.txt")
                ?: error("missing resource /kmd/entities.txt")
        stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            lines
                .filter { it.isNotBlank() }
                .associate { line ->
                    val parts = line.split(' ')
                    val text = StringBuilder()
                    for (hex in parts.drop(1)) text.appendCodePoint(hex.toInt(16))
                    parts[0] to text.toString()
                }
        }
    }

    fun lookup(name: String): String? = table[name]
}
