# kotlin-markdown

[![CI](https://github.com/neubauerlukas207-cell/kotlin-markdown/actions/workflows/ci.yml/badge.svg)](https://github.com/neubauerlukas207-cell/kotlin-markdown/actions/workflows/ci.yml)

Parser Markdownu do HTML v Kotlinu **bez jediné závislosti**. Implementuje CommonMark (kromě surového HTML) a tabulky z GitHub Flavored Markdown. Projde **573 z 588 příkladů specifikace CommonMark 0.31.2** v podporovaných sekcích; zbylých 15 obsahuje surové HTML, které parser záměrně escapuje.

```markdown
## Nákup

1. *mléko* a `chléb`
2. [obchod][1] – **ne**_zapomenout_

| Položka | Cena |
|:--------|-----:|
| sýr     | 59 Kč |

[1]: https://example.com "Otevřeno"
```

`kmd nakup.md` vypíše:

```html
<h2>Nákup</h2>
<ol>
<li><em>mléko</em> a <code>chléb</code></li>
<li><a href="https://example.com" title="Otevřeno">obchod</a> – <strong>ne</strong><em>zapomenout</em></li>
</ol>
<table>
<thead>
<tr>
<th align="left">Položka</th>
<th align="right">Cena</th>
</tr>
</thead>
<tbody>
<tr>
<td align="left">sýr</td>
<td align="right">59 Kč</td>
</tr>
</tbody>
</table>
```

```
$ echo '***silně* zdůrazněno**' | kmd --ast
Document
  Paragraph
    Strong
      Emphasis
        Text "silně"
      Text " zdůrazněno"
```

## Jak to funguje

```
 text ──► BlockParser ──► strom bloků ──► InlineParser ──► AST ──► Visitor ──► HTML / text / výpis stromu
          (po řádcích)    + definice       (po znacích)    (neměnné
                            odkazů                          data třídy)
```

Parsuje se ve dvou fázích, stejně jako v referenční implementaci. Inline obsah se nedá zpracovat hned, protože odkaz `[text][ref]` může odkazovat na definici, která je až na konci dokumentu.

**1. Bloky** (`block/BlockParser.kt`, `block/Builders.kt`) – každý řádek projde tři kroky:

1. Otevřené bloky od kořene zkusí, jestli na řádku pokračují: citace chce `>`, položka seznamu dostatečné odsazení, odstavec neprázdný řádek. Odsazení se počítá ve sloupcích s tabulátorem po 4 – tabulátor se umí spotřebovat i *napůl* (např. když položka seznamu potřebuje jen 2 sloupce).
2. Na zbytku řádku se hledají začátky nových bloků: citace, nadpis ATX, ohraničený kód, podtržení Setext, tabulka, horizontální čára, položka seznamu, odsazený kód.
3. Zbytek je text. Když předchozí krok neuzavřel všechny bloky, ale posledním je odstavec, jde o *líné pokračování* (`> a` a na dalším řádku `b` bez `>`).

Uzavřený odstavec odebere ze svého začátku definice odkazů. Seznam při uzavření zjistí, jestli je *těsný* (žádné prázdné řádky mezi položkami ani mezi bloky v položce) – podle toho se odstavce v položkách vykreslí bez `<p>`.

**2. Inline prvky** (`inline/InlineParser.kt`) – text se čte zleva doprava:

- kód v backticích, autolinky, escapy a entity (celá tabulka HTML5, 2125 jmen) se rozpoznají hned,
- `*` a `_` se uloží na zásobník oddělovačů s informací, jestli běh může otevírat/zavírat (*left-/right-flanking* podle Unicode bílých znaků a interpunkce; `_` navíc nesmí uvnitř slova, takže `snake_case` zůstane textem),
- `[` a `![` jdou na zásobník závorek; při `]` se hledá inline cíl `(url "titulek")` nebo reference `[label]`, `[]`, `[text]`,
- párování důrazu běží na konci a uvnitř každého nalezeného odkazu. Hledá se nejbližší otevírací oddělovač stejného znaku, s pravidlem „násobku 3“ (`*foo**bar*` je jeden `<em>`) a s pamětí, kam až nemá smysl hledat, aby to bylo lineární.

Inline uzly se během parsování drží jako obousměrně propojený seznam (`MNode`) – vytvoření `<em>` znamená přesunout úsek sourozenců pod nový uzel. Do AST se převedou až na konci, přitom se sloučí sousední textové uzly.

**3. AST a visitor** (`ast/Nodes.kt`, `render/`) – neměnné `data class`/`data object` uzly, rozhraní `Visitor<R>` a tři implementace: `HtmlRenderer`, `PlainTextRenderer` (alt text obrázků, titulek stránky) a `AstPrinter`.

| Soubor | Co dělá |
|---|---|
| `Markdown.kt` | API knihovny: `Markdown.parse(text)`, `Markdown.toHtml(text)` |
| `block/BlockParser.kt` | stav řádku (offset, sloupec, odsazení), začátky bloků, značky seznamů |
| `block/Builders.kt` | měnitelné bloky během parsování, pokračování bloků, těsnost seznamů, tabulky |
| `inline/InlineParser.kt` | inline prvky, delimiter runs, odkazy a definice odkazů |
| `util/Text.kt` | escapování HTML, normalizace návěští a URL, entity |
| `render/HtmlRenderer.kt` | HTML ve stejném tvaru jako `commonmark.js`, volitelně bez nebezpečných URL |
| `cli/Main.kt` | příkazová řádka |

### Odolnost

Parser má limity proti vstupům, na kterých naivní implementace padají nebo běží kvadraticky: zanoření bloků i inline uzlů nejvýš 100 úrovní (jinak by rekurzivní průchod přetekl zásobník), nejvýš 32 úrovní závorek v cíli odkazu, předpočítané pozice backticků pro kód a ruční parsování tam, kde by Java regex s opakovanou skupinou přetekl. Testy to hlídají s časovým limitem (20 000× `>`, 40 000× `*` kolem slova, 100 000 neuzavřených `[`, 50 000 definic odkazů, …).

## Spuštění

Potřeba je jen JDK 21 – Gradle se stáhne sám přes wrapper.

```bash
./gradlew build                                   # testy, ktlint a build/libs/kmd.jar
java -jar build/libs/kmd.jar README.md            # HTML na standardní výstup
java -jar build/libs/kmd.jar --full -o out.html examples/ukazka.md   # celá HTML stránka
echo '*ahoj*' | java -jar build/libs/kmd.jar      # čte i standardní vstup
java -jar build/libs/kmd.jar --ast soubor.md      # výpis syntaktického stromu
java -jar build/libs/kmd.jar --safe soubor.md     # zahodí odkazy javascript:, data:, …
./gradlew installDist                             # spouštěcí skript build/install/kmd/bin/kmd
```

Jako knihovna:

```kotlin
val html = Markdown.toHtml("# Ahoj *světe*")      // <h1>Ahoj <em>světe</em></h1>

val doc: Document = Markdown.parse(text)
val nadpisy = doc.children.filterIsInstance<Heading>().map { PlainTextRenderer.render(it) }
```

Výkon: 4,8 MB Markdownu (příklady ze specifikace zopakované dokola) převede CLI za ~2 s včetně startu JVM.

## Testy

**676 testů** (JUnit 5), běží v CI při každém pushi:

- **Specifikace CommonMark 0.31.2** – každý příklad z podporovaných sekcí je samostatný test (573). Vynechané jsou sekce *HTML blocks* a *Raw HTML* a 15 dalších příkladů se surovým HTML; zvláštní test hlídá, že každý vynechaný příklad HTML opravdu obsahuje.
- **Bloky a inline prvky** – vlastní případy pro nadpisy, kód, citace, vnořené seznamy, těsnost, definice odkazů, pravidla pro důraz (parametrizované), kód, odkazy, obrázky, autolinky, entity, zalomení.
- **Tabulky GFM** – zarovnání, chybějící a přebývající buňky, `\|` v buňce i v kódu, nesouhlasný počet sloupců, konec tabulky, tabulka v seznamu.
- **AST a visitor** – očekávaný strom pro ukázkový dokument, vlastní visitor, renderer nad ručně postaveným stromem, bezpečný režim.
- **Patologické vstupy** – s časovým limitem 10 s.
- **CLI** – vstup ze souboru i stdin, `-o`, `--full`, `--ast`, návratové kódy chyb.
- **Smoke test v CI** – CLI převede `examples/ukazka.md` a výstup se kontroluje `grep`em.

Že testy něco hlídají, jsem ověřil zanesenými chybami (vypnuté pravidlo násobku 3, `_` jako `*`, seznamy vždy těsné, prázdná položka smí přerušit odstavec) – pokaždé selhaly.

Příklady ze specifikace v `src/test/resources/commonmark/` jsou pod licencí CC-BY-SA 4.0 (autor specifikace John MacFarlane), viz `NOTICE.md` ve stejné složce.

## Omezení

- Surové HTML (bloky i inline značky) se nepropouští, ale escapuje – výstup je tak bezpečný pro vložení do stránky. Odkazy na `javascript:` apod. ruší až volba `--safe`.
- Z GFM jsou jen tabulky; chybí přeškrtnutí, seznamy úkolů a automatické odkazy bez `<…>`.
- Žádné zdrojové pozice v AST a žádný zpětný převod do Markdownu.

Další kroky: přeškrtnutí a seznamy úkolů (rozšíření inline parseru o `~` a položky o `[ ]`), zdrojové pozice pro chybová hlášení a renderer zpět do Markdownu pro formátování souborů.

## Licence

MIT – viz [LICENSE](LICENSE). Příklady ze specifikace CommonMark v testech jsou pod CC-BY-SA 4.0.
