package com.hatsyrei.maidnative.ui.markdown

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.unit.em

/**
 * Approximates LaTeX math as styled Unicode text (#11), so models' `$\rightarrow$`,
 * `$x^2$` or `$\frac{1}{2}$` read as →, x² and ½ instead of raw source.
 *
 * This is not a typesetter: symbols, scripts, fonts and accents map to Unicode,
 * while layout constructs (fractions, roots, matrices, cases) are linearised
 * (`(a+b)/2`, `√(x+1)`, `(1, 2; 3, 4)`). Unknown commands are kept verbatim so
 * nothing is silently lost, and malformed input falls back to its source.
 *
 * @param display `$$…$$` math: `\\` and multi-row environments break lines.
 */
fun latexToAnnotatedString(latex: String, display: Boolean = false): AnnotatedString =
    try {
        LatexParser(latex, display, level = 0).parseAll()
    } catch (_: RuntimeException) {
        AnnotatedString(latex)
    }

/** Body of a parsed `INLINE_MATH`/`BLOCK_MATH` node: drops the `$`/`$$` and protective backticks. */
internal fun mathNodeBody(source: String): String {
    val n = minOf(source.takeWhile { it == '$' }.length, source.takeLastWhile { it == '$' }.length)
    if (source.length < 2 * n) return source
    val body = source.substring(n, source.length - n)
    val unquoted = if (body.length >= 2 && body.first() == '`' && body.last() == '`') {
        body.substring(1, body.length - 1)
    } else {
        body
    }
    return unquoted.trim()
}

/**
 * Plain text (not markdown) with `$…$` / `$$…$$` math converted, for the reasoning
 * block. Inline math follows Pandoc's rules so prices survive: the opening `$`
 * can't be followed by whitespace, and the closing `$` can't follow whitespace or
 * precede a digit, and inline math stays on one line.
 */
fun textWithMath(text: String): AnnotatedString {
    if ('$' !in text) return AnnotatedString(text)
    return buildAnnotatedString {
        var copied = 0
        var i = 0
        while (i < text.length) {
            when (text[i]) {
                '\\' -> i += 2
                '$' -> {
                    val display = text.startsWith("$$", i)
                    val delimiter = if (display) 2 else 1
                    val end = mathEnd(text, i, display)
                    if (end < 0) {
                        i += delimiter
                    } else {
                        append(text.substring(copied, i))
                        append(latexToAnnotatedString(text.substring(i + delimiter, end - delimiter).trim(), display))
                        i = end
                        copied = i
                    }
                }
                else -> i++
            }
        }
        append(text.substring(copied))
    }
}

/**
 * [text] cut at its blank lines, never inside math, so [textWithMath] converts
 * each piece exactly as it would that stretch of the whole: a growing trace then
 * re-converts and re-lays out only its last piece. Every piece but the last keeps
 * the first newline of its blank line, so the pieces stacked read as the whole.
 */
fun mathParagraphs(text: String): List<String> {
    if ("\n\n" !in text) return listOf(text)
    val pieces = ArrayList<String>()
    var from = 0
    var i = 0
    // The same walk as textWithMath, so a cut lands only where it would be outside math.
    while (i < text.length) {
        when (text[i]) {
            '\\' -> i += 2
            '$' -> {
                val display = text.startsWith("$$", i)
                val end = mathEnd(text, i, display)
                i = if (end < 0) i + if (display) 2 else 1 else end
            }
            '\n' -> if (text.startsWith("\n", i + 1)) {
                pieces += text.substring(from, i + 1)
                i += 2
                from = i
            } else {
                i++
            }
            else -> i++
        }
    }
    pieces += text.substring(from)
    return pieces
}

/** Past the closing delimiter of the math [text] opens at [i], or -1 when it is never closed. */
private fun mathEnd(text: String, i: Int, display: Boolean): Int {
    val delimiter = if (display) 2 else 1
    val start = i + delimiter
    val end = if (display) closingDisplayMath(text, start) else closingInlineMath(text, start)
    return if (end < 0) -1 else end + delimiter
}

private fun closingInlineMath(text: String, start: Int): Int {
    if (start >= text.length || text[start].isWhitespace()) return -1
    var j = start
    while (j < text.length) {
        when (text[j]) {
            '\n' -> return -1
            '\\' -> j++
            '$' -> if (!text[j - 1].isWhitespace() && text.getOrNull(j + 1)?.isDigit() != true) return j
        }
        j++
    }
    return -1
}

private fun closingDisplayMath(text: String, start: Int): Int {
    val end = text.indexOf("$$", start)
    return if (end > start && text.substring(start, end).isNotBlank()) end else -1
}

private const val MAX_NESTING = 32

private val SuperscriptStyle = SpanStyle(baselineShift = BaselineShift.Superscript, fontSize = 0.75.em)

// Lines keep the paragraph's fixed line height, so a span lowered past the line's
// bottom is clipped on the last line. BaselineShift.Subscript (half the ascent)
// drops a descender below it; a quarter stays inside, like a typeset subscript.
private val SubscriptStyle = SpanStyle(baselineShift = BaselineShift(-0.25f), fontSize = 0.75.em)
private val BoldStyle = SpanStyle(fontWeight = FontWeight.Bold)
private val ItalicStyle = SpanStyle(fontStyle = FontStyle.Italic)

/** Appends text while collapsing source whitespace, the way math mode ignores it. */
private class Out {
    private val builder = AnnotatedString.Builder()
    private var last = ' '

    fun text(s: String) {
        if (s.isEmpty()) return
        builder.append(s)
        last = s.last()
    }

    fun append(a: AnnotatedString) {
        if (a.isEmpty()) return
        builder.append(a)
        last = a.text.last()
    }

    fun styled(style: SpanStyle, a: AnnotatedString) {
        if (a.isEmpty()) return
        builder.pushStyle(style)
        builder.append(a)
        builder.pop()
        last = a.text.last()
    }

    fun space() {
        if (!last.isWhitespace()) text(" ")
    }

    /** Relations, arrows and binary operators, which TeX spaces whatever the source says. */
    fun spaced(s: String) {
        space()
        text(s)
        text(" ")
    }

    fun build(): AnnotatedString {
        val a = builder.toAnnotatedString()
        val end = a.text.trimEnd().length
        return if (end < a.length) a.subSequence(0, end) else a
    }
}

private class LatexParser(private val src: String, private val display: Boolean, private var level: Int) {
    private var pos = 0

    fun parseAll(): AnnotatedString = Out().also { sequence(it, closing = false) }.build()

    private fun sequence(out: Out, closing: Boolean) {
        check(++level <= MAX_NESTING) { "LaTeX nested too deeply" }
        while (pos < src.length) {
            val c = src[pos]
            when (c) {
                '\\' -> command(out)
                '^', '_' -> {
                    pos++
                    script(out, arg(), superscript = c == '^')
                }
                '{' -> {
                    pos++
                    sequence(out, closing = true)
                }
                '}' -> {
                    pos++
                    if (closing) break
                }
                else -> {
                    literal(out, c)
                    pos++
                }
            }
        }
        level--
    }

    private fun literal(out: Out, c: Char) = when {
        c == '~' -> out.text("\u00A0")
        c == '\'' -> out.text("′")
        c == '-' -> out.text("−")
        c == '&' || c.isWhitespace() -> out.space()
        else -> out.text(c.toString())
    }

    private fun skipSpaces() {
        while (pos < src.length && src[pos].isWhitespace()) pos++
    }

    /** One argument: a braced group, a command, or a single character. */
    private fun arg(): AnnotatedString {
        skipSpaces()
        if (pos >= src.length) return AnnotatedString("")
        // Commands nest through their arguments too (`\sqrt\sqrt…`), not just through braces.
        check(++level <= MAX_NESTING) { "LaTeX nested too deeply" }
        val out = Out()
        when (src[pos]) {
            '{' -> {
                pos++
                sequence(out, closing = true)
            }
            '\\' -> command(out)
            else -> {
                literal(out, src[pos])
                pos++
            }
        }
        level--
        return out.build()
    }

    /** A braced group's source, unparsed (or a single character when unbraced). */
    private fun rawGroup(): String {
        skipSpaces()
        if (pos >= src.length) return ""
        if (src[pos] != '{') return src[pos++].toString()
        var depth = 0
        val start = pos + 1
        while (pos < src.length) {
            when (src[pos]) {
                '\\' -> pos++
                '{' -> depth++
                '}' -> if (--depth == 0) return src.substring(start, pos++)
            }
            pos++
        }
        return src.substring(start)
    }

    /** `[…]` after `\sqrt`, parsed; null when absent. */
    private fun optionalArg(): AnnotatedString? {
        skipSpaces()
        if (src.getOrNull(pos) != '[') return null
        val end = src.indexOf(']', pos)
        if (end < 0) return null
        val raw = src.substring(pos + 1, end)
        pos = end + 1
        return nested(raw)
    }

    private fun nested(source: String): AnnotatedString =
        LatexParser(source, display, level + 1).parseAll()

    private fun command(out: Out) {
        pos++
        if (pos >= src.length) return out.text("\\")
        val first = src[pos]
        if (!first.isLetter()) {
            pos++
            return when (first) {
                ',' -> out.text("\u2009")
                ':', '>', ';', ' ' -> out.text(" ")
                '!' -> Unit
                '\\' -> if (display) out.text("\n") else out.space()
                '|' -> out.text("‖")
                else -> out.text(first.toString())
            }
        }
        val start = pos
        while (pos < src.length && src[pos].isLetter()) pos++
        val name = src.substring(start, pos)

        SPACED[name]?.let { return out.spaced(it) }
        SYMBOLS[name]?.let { return out.text(it) }
        SPACING[name]?.let { return out.text(it) }
        ACCENTS[name]?.let { return out.append(accent(arg(), it)) }
        if (name in FUNCTIONS) return out.text(name)
        if (name in IGNORED) {
            // `\left.` / `\right.` are invisible delimiters.
            if (name in SIZED_DELIMITERS) {
                skipSpaces()
                if (src.getOrNull(pos) == '.') pos++
            }
            return
        }
        when (name) {
            "frac", "dfrac", "tfrac", "cfrac" -> fraction(out, arg(), arg())
            "binom", "dbinom", "tbinom" -> {
                val n = arg()
                val k = arg()
                out.text("C(")
                out.append(n)
                out.text(", ")
                out.append(k)
                out.text(")")
            }
            "sqrt" -> {
                val index = optionalArg()
                val radicand = arg()
                if (index != null) script(out, index, superscript = true)
                out.text("√")
                wrapped(out, radicand)
            }
            "text", "textrm", "textnormal", "textup", "textsf", "texttt", "mbox", "hbox" ->
                out.text(unescapeText(rawGroup()))
            "textbf" -> out.styled(BoldStyle, AnnotatedString(unescapeText(rawGroup())))
            "textit", "emph" -> out.styled(ItalicStyle, AnnotatedString(unescapeText(rawGroup())))
            "operatorname" -> {
                if (src.getOrNull(pos) == '*') pos++
                out.append(arg())
            }
            "mathrm", "mathsf", "mathtt", "mathnormal", "boxed", "fbox", "overbrace", "underbrace", "substack" ->
                out.append(arg())
            "mathbf", "boldsymbol", "bm", "pmb" -> out.styled(BoldStyle, arg())
            "mathit" -> out.styled(ItalicStyle, arg())
            "mathbb", "Bbb", "mathbbm" -> out.append(alphabet(arg(), DOUBLE_STRUCK))
            "mathcal", "mathscr" -> out.append(alphabet(arg(), SCRIPT))
            "mathfrak" -> out.append(alphabet(arg(), FRAKTUR))
            "not" -> {
                out.append(arg())
                out.text("\u0338")
            }
            "overset", "stackrel" -> {
                val over = arg()
                out.append(arg())
                script(out, over, superscript = true)
            }
            "underset" -> {
                val under = arg()
                out.append(arg())
                script(out, under, superscript = false)
            }
            "xrightarrow", "xleftarrow" -> {
                optionalArg()
                val label = arg()
                out.space()
                out.text(if (name == "xrightarrow") "→" else "←")
                script(out, label, superscript = true)
                out.text(" ")
            }
            "pmod" -> {
                out.text(" (mod ")
                out.append(arg())
                out.text(")")
            }
            "bmod", "mod" -> out.spaced("mod")
            "textcolor" -> {
                rawGroup()
                out.append(arg())
            }
            "color", "label", "tag", "phantom", "vphantom", "hphantom" -> rawGroup()
            "hspace" -> {
                rawGroup()
                out.space()
            }
            "begin" -> environment(out, rawGroup())
            "end" -> rawGroup()
            else -> out.text("\\$name")
        }
    }

    private fun script(out: Out, a: AnnotatedString, superscript: Boolean) {
        if (a.isEmpty()) return
        if (a.spanStyles.isEmpty()) {
            val text = a.text
            when {
                superscript && text == "∘" -> return out.text("°")
                superscript && text.all { it == '′' } -> return out.text(text)
            }
            mapAll(text, if (superscript) SUPERSCRIPTS else SUBSCRIPTS)?.let { return out.text(it) }
        }
        out.styled(if (superscript) SuperscriptStyle else SubscriptStyle, a)
    }

    private fun fraction(out: Out, numerator: AnnotatedString, denominator: AnnotatedString) {
        if (numerator.spanStyles.isEmpty() && denominator.spanStyles.isEmpty()) {
            val n = numerator.text
            val d = denominator.text
            VULGAR_FRACTIONS["$n/$d"]?.let { return out.text(it) }
            if (n.isNotEmpty() && d.isNotEmpty() && n.all(Char::isDigit) && d.all(Char::isDigit)) {
                return out.text(mapAll(n, SUPERSCRIPTS) + "⁄" + mapAll(d, SUBSCRIPTS))
            }
        }
        wrapped(out, numerator)
        out.text("/")
        wrapped(out, denominator)
    }

    /** Parenthesises anything that isn't a single term, so linearised `a+b/2` keeps its meaning. */
    private fun wrapped(out: Out, a: AnnotatedString) {
        val t = a.text
        val atomic = t.isNotEmpty() &&
            ((t.first() == '(' && t.last() == ')') || t.none { it.isWhitespace() || it in OPERATOR_CHARS })
        if (atomic) {
            out.append(a)
        } else {
            out.text("(")
            out.append(a)
            out.text(")")
        }
    }

    private fun environment(out: Out, name: String) {
        var body = environmentBody(name)
        val base = name.removeSuffix("*")
        // Column specs such as `{cc|l}` are layout, not content.
        if (base == "array" || base == "alignat" || base == "subarray") {
            val spec = LatexParser(body, display, level + 1)
            spec.rawGroup()
            body = body.substring(spec.pos)
        }
        val rows = splitTopLevel(body.replace("\\hline", ""), "\\\\")
            .map { it.trim().replace(ROW_SPACING, "").trim() }
            .filter { it.isNotEmpty() }
            .map { row -> splitTopLevel(row, "&").map { nested(it.trim()) } }

        val brackets = MATRIX_BRACKETS[base]
        val rowSeparator = if (display && brackets == null) "\n" else "; "
        val cellSeparator = if (brackets != null || base.endsWith("cases")) ", " else " "
        when {
            brackets != null -> out.text(brackets.first)
            base.endsWith("cases") -> out.text("{ ")
        }
        rows.forEachIndexed { r, cells ->
            if (r > 0) out.text(rowSeparator)
            cells.forEachIndexed { c, cell ->
                if (c > 0) out.text(cellSeparator)
                out.append(cell)
            }
        }
        if (brackets != null) out.text(brackets.second)
    }

    /** Source up to the matching `\end{name}`, honouring nested environments of the same name. */
    private fun environmentBody(name: String): String {
        val open = "\\begin{$name}"
        val close = "\\end{$name}"
        var depth = 1
        var i = pos
        while (true) {
            val nextClose = src.indexOf(close, i)
            if (nextClose < 0) return src.substring(pos).also { pos = src.length }
            val nextOpen = src.indexOf(open, i)
            if (nextOpen in 0 until nextClose) {
                depth++
                i = nextOpen + open.length
            } else {
                i = nextClose + close.length
                if (--depth == 0) return src.substring(pos, nextClose).also { pos = i }
            }
        }
    }
}

/** Splits on [separator] outside braces and nested environments. */
private fun splitTopLevel(s: String, separator: String): List<String> {
    val parts = mutableListOf<String>()
    var depth = 0
    var start = 0
    var i = 0
    while (i < s.length) {
        when {
            depth == 0 && s.startsWith(separator, i) -> {
                parts += s.substring(start, i)
                i += separator.length
                start = i
                continue
            }
            s.startsWith("\\begin", i) -> depth++
            s.startsWith("\\end", i) -> depth--
            s[i] == '\\' -> i++
            s[i] == '{' -> depth++
            s[i] == '}' -> depth--
        }
        i++
    }
    parts += s.substring(start)
    return parts
}

private fun unescapeText(s: String): String =
    s.replace(TEXT_ESCAPE) { it.groupValues[1] }.replace('~', '\u00A0')

private fun mapAll(text: String, map: Map<Char, Char>): String? = buildString {
    for (ch in text) {
        if (ch == ' ') continue
        append(map[ch] ?: return null)
    }
}

private fun accent(a: AnnotatedString, mark: String): AnnotatedString {
    if (a.spanStyles.isNotEmpty()) return a + AnnotatedString(mark)
    return AnnotatedString(buildString { for (ch in a.text) { append(ch); if (!ch.isWhitespace()) append(mark) } })
}

private class Alphabet(val upper: Int, val lower: Int, val digits: Int?, val exceptions: Map<Char, Char>)

private fun alphabet(a: AnnotatedString, alphabet: Alphabet): AnnotatedString {
    if (a.spanStyles.isNotEmpty()) return a
    return AnnotatedString(
        buildString {
            for (ch in a.text) {
                val exception = alphabet.exceptions[ch]
                when {
                    exception != null -> append(exception)
                    ch in 'A'..'Z' -> appendCodePoint(alphabet.upper + (ch - 'A'))
                    ch in 'a'..'z' -> appendCodePoint(alphabet.lower + (ch - 'a'))
                    alphabet.digits != null && ch in '0'..'9' -> appendCodePoint(alphabet.digits + (ch - '0'))
                    else -> append(ch)
                }
            }
        },
    )
}

// Mathematical Alphanumeric Symbols; letters that predate the block live in Letterlike Symbols.
private val DOUBLE_STRUCK = Alphabet(
    0x1D538, 0x1D552, 0x1D7D8,
    mapOf('C' to 'ℂ', 'H' to 'ℍ', 'N' to 'ℕ', 'P' to 'ℙ', 'Q' to 'ℚ', 'R' to 'ℝ', 'Z' to 'ℤ'),
)
private val SCRIPT = Alphabet(
    0x1D49C, 0x1D4B6, null,
    mapOf(
        'B' to 'ℬ', 'E' to 'ℰ', 'F' to 'ℱ', 'H' to 'ℋ', 'I' to 'ℐ', 'L' to 'ℒ', 'M' to 'ℳ', 'R' to 'ℛ',
        'e' to 'ℯ', 'g' to 'ℊ', 'o' to 'ℴ',
    ),
)
private val FRAKTUR = Alphabet(
    0x1D504, 0x1D51E, null,
    mapOf('C' to 'ℭ', 'H' to 'ℌ', 'I' to 'ℑ', 'R' to 'ℜ', 'Z' to 'ℨ'),
)

// Only characters fonts render consistently; anything else falls back to a shifted span.
private val SUPERSCRIPTS: Map<Char, Char> =
    ("0123456789+−-=()niT".zip("⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁻⁼⁽⁾ⁿⁱᵀ")).toMap()
private val SUBSCRIPTS: Map<Char, Char> =
    ("0123456789+−-=()".zip("₀₁₂₃₄₅₆₇₈₉₊₋₋₌₍₎")).toMap()

private val VULGAR_FRACTIONS = mapOf(
    "1/2" to "½", "1/3" to "⅓", "2/3" to "⅔", "1/4" to "¼", "3/4" to "¾",
    "1/5" to "⅕", "1/6" to "⅙", "1/8" to "⅛", "3/8" to "⅜", "5/8" to "⅝", "7/8" to "⅞",
)

private const val OPERATOR_CHARS = "+−-±∓×÷·/=<>≤≥≠,;"

private val ROW_SPACING = Regex("^\\[[^\\]]*]")
private val TEXT_ESCAPE = Regex("\\\\([{}%$&#_ ])")

private val MATRIX_BRACKETS = mapOf(
    "matrix" to ("" to ""), "smallmatrix" to ("" to ""),
    "pmatrix" to ("(" to ")"), "bmatrix" to ("[" to "]"), "Bmatrix" to ("{" to "}"),
    "vmatrix" to ("|" to "|"), "Vmatrix" to ("‖" to "‖"),
)

private val ACCENTS = mapOf(
    "hat" to "\u0302", "widehat" to "\u0302", "check" to "\u030C", "tilde" to "\u0303",
    "widetilde" to "\u0303", "acute" to "\u0301", "grave" to "\u0300", "dot" to "\u0307",
    "ddot" to "\u0308", "breve" to "\u0306", "bar" to "\u0304", "overline" to "\u0305",
    "vec" to "\u20D7", "overrightarrow" to "\u20D7", "underline" to "\u0332", "mathring" to "\u030A",
)

private val SPACING = mapOf(
    "quad" to "\u2003", "qquad" to "\u2003\u2003", "enspace" to "\u2002",
    "thinspace" to "\u2009", "space" to " ", "negthinspace" to "",
)

private val SIZED_DELIMITERS = setOf(
    "left", "right", "middle", "big", "Big", "bigg", "Bigg", "bigl", "bigr", "Bigl", "Bigr",
    "biggl", "biggr", "Biggl", "Biggr", "bigm", "Bigm",
)

private val IGNORED = SIZED_DELIMITERS + setOf(
    "displaystyle", "textstyle", "scriptstyle", "scriptscriptstyle", "limits", "nolimits",
    "nonumber", "notag", "centering",
)

private val FUNCTIONS = setOf(
    "sin", "cos", "tan", "cot", "sec", "csc", "arcsin", "arccos", "arctan", "sinh", "cosh", "tanh",
    "coth", "log", "ln", "lg", "exp", "lim", "liminf", "limsup", "max", "min", "sup", "inf", "det",
    "dim", "ker", "deg", "gcd", "arg", "hom", "Pr",
)

/** Relations, arrows and binary operators: rendered with a space either side. */
private val SPACED = mapOf(
    // Relations
    "le" to "≤", "leq" to "≤", "ge" to "≥", "geq" to "≥", "leqslant" to "⩽", "geqslant" to "⩾",
    "ne" to "≠", "neq" to "≠", "approx" to "≈", "approxeq" to "≊", "equiv" to "≡", "sim" to "∼",
    "simeq" to "≃", "cong" to "≅", "propto" to "∝", "ll" to "≪", "gg" to "≫", "in" to "∈",
    "notin" to "∉", "ni" to "∋", "subset" to "⊂", "subseteq" to "⊆", "supset" to "⊃",
    "supseteq" to "⊇", "subsetneq" to "⊊", "supsetneq" to "⊋", "perp" to "⊥", "parallel" to "∥",
    "mid" to "∣", "nmid" to "∤", "models" to "⊨", "vdash" to "⊢", "dashv" to "⊣", "prec" to "≺",
    "succ" to "≻", "preceq" to "⪯", "succeq" to "⪰", "asymp" to "≍", "doteq" to "≐",
    "triangleq" to "≜", "coloneqq" to "≔", "lesssim" to "≲", "gtrsim" to "≳", "nleq" to "≰",
    "ngeq" to "≱", "sqsubseteq" to "⊑", "sqsupseteq" to "⊒",
    // Arrows
    "to" to "→", "rightarrow" to "→", "gets" to "←", "leftarrow" to "←", "leftrightarrow" to "↔",
    "Rightarrow" to "⇒", "Leftarrow" to "⇐", "Leftrightarrow" to "⇔", "implies" to "⟹",
    "impliedby" to "⟸", "iff" to "⟺", "longrightarrow" to "⟶", "longleftarrow" to "⟵",
    "longleftrightarrow" to "⟷", "Longrightarrow" to "⟹", "Longleftarrow" to "⟸",
    "Longleftrightarrow" to "⟺", "mapsto" to "↦", "longmapsto" to "⟼", "uparrow" to "↑",
    "downarrow" to "↓", "updownarrow" to "↕", "Uparrow" to "⇑", "Downarrow" to "⇓",
    "nearrow" to "↗", "searrow" to "↘", "swarrow" to "↙", "nwarrow" to "↖",
    "hookrightarrow" to "↪", "hookleftarrow" to "↩", "rightleftharpoons" to "⇌",
    "leftrightharpoons" to "⇋", "rightharpoonup" to "⇀", "leadsto" to "⇝",
    "rightsquigarrow" to "⇝", "twoheadrightarrow" to "↠",
    // Binary operators
    "times" to "×", "div" to "÷", "pm" to "±", "mp" to "∓", "cdot" to "·", "circ" to "∘",
    "bullet" to "•", "ast" to "∗", "star" to "⋆", "oplus" to "⊕", "ominus" to "⊖",
    "otimes" to "⊗", "odot" to "⊙", "cup" to "∪", "cap" to "∩", "setminus" to "∖",
    "wedge" to "∧", "land" to "∧", "vee" to "∨", "lor" to "∨", "sqcup" to "⊔", "sqcap" to "⊓",
    "uplus" to "⊎", "diamond" to "⋄", "triangleleft" to "◁", "triangleright" to "▷",
)

private val SYMBOLS = mapOf(
    // Greek
    "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ϵ",
    "varepsilon" to "ε", "zeta" to "ζ", "eta" to "η", "theta" to "θ", "vartheta" to "ϑ",
    "iota" to "ι", "kappa" to "κ", "varkappa" to "ϰ", "lambda" to "λ", "mu" to "μ", "nu" to "ν",
    "xi" to "ξ", "omicron" to "ο", "pi" to "π", "varpi" to "ϖ", "rho" to "ρ", "varrho" to "ϱ",
    "sigma" to "σ", "varsigma" to "ς", "tau" to "τ", "upsilon" to "υ", "phi" to "ϕ",
    "varphi" to "φ", "chi" to "χ", "psi" to "ψ", "omega" to "ω",
    "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ", "Xi" to "Ξ", "Pi" to "Π",
    "Sigma" to "Σ", "Upsilon" to "Υ", "Phi" to "Φ", "Psi" to "Ψ", "Omega" to "Ω",
    // Large operators
    "sum" to "∑", "prod" to "∏", "coprod" to "∐", "int" to "∫", "iint" to "∬", "iiint" to "∭",
    "oint" to "∮", "bigcup" to "⋃", "bigcap" to "⋂", "bigoplus" to "⨁", "bigotimes" to "⨂",
    "bigvee" to "⋁", "bigwedge" to "⋀", "bigsqcup" to "⨆",
    // Delimiters
    "langle" to "⟨", "rangle" to "⟩", "lceil" to "⌈", "rceil" to "⌉", "lfloor" to "⌊",
    "rfloor" to "⌋", "lbrace" to "{", "rbrace" to "}", "lbrack" to "[", "rbrack" to "]",
    "vert" to "|", "lvert" to "|", "rvert" to "|", "Vert" to "‖", "lVert" to "‖", "rVert" to "‖",
    "backslash" to "\\",
    // Miscellaneous
    "infty" to "∞", "partial" to "∂", "nabla" to "∇", "forall" to "∀", "exists" to "∃",
    "nexists" to "∄", "emptyset" to "∅", "varnothing" to "∅", "neg" to "¬", "lnot" to "¬",
    "ell" to "ℓ", "hbar" to "ℏ", "hslash" to "ℏ", "Re" to "ℜ", "Im" to "ℑ", "wp" to "℘",
    "aleph" to "ℵ", "beth" to "ℶ", "angle" to "∠", "measuredangle" to "∡", "triangle" to "△",
    "square" to "□", "Box" to "□", "blacksquare" to "■", "lozenge" to "◊", "degree" to "°",
    "prime" to "′", "dots" to "…", "ldots" to "…", "cdots" to "⋯", "vdots" to "⋮", "ddots" to "⋱",
    "therefore" to "∴", "because" to "∵", "top" to "⊤", "bot" to "⊥", "checkmark" to "✓",
    "dagger" to "†", "ddagger" to "‡", "S" to "§", "P" to "¶", "copyright" to "©",
    "pounds" to "£", "euro" to "€", "yen" to "¥", "sharp" to "♯", "flat" to "♭", "natural" to "♮",
    "clubsuit" to "♣", "heartsuit" to "♡", "spadesuit" to "♠", "diamondsuit" to "♢",
    "bigstar" to "★", "surd" to "√", "imath" to "ı", "jmath" to "ȷ", "mho" to "℧", "eth" to "ð",
    "colon" to ":", "ldotp" to ".", "cdotp" to "·",
)
