# Ukázkový dokument

Tento soubor slouží jako **smoke test** v CI a jako *ukázka* toho, co parser umí.
Obsahuje `inline kód`, [odkaz](https://commonmark.org "CommonMark") a autolink <https://spec.commonmark.org>.

## Seznamy

1. První krok
2. Druhý krok
   - vnořená položka s _důrazem_
   - další položka
3. Třetí krok

## Tabulka

| Fáze   | Vstup   | Výstup        |
|:-------|:-------:|--------------:|
| bloky  | řádky   | strom bloků   |
| inline | text    | **inline uzly** |

## Kód

```kotlin
fun main() = println(Markdown.toHtml("# Ahoj"))
```

> Citace s líným
pokračováním a escapovaným \*hvězdičkami\*.

---

Surové HTML se nepropouští: <script>alert(1)</script>
