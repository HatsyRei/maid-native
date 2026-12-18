package com.hatsyrei.maidnative.ui.markdown

import org.junit.Assert.assertEquals
import org.junit.Test

class LatexTest {

    private fun latex(source: String, display: Boolean = false) =
        latexToAnnotatedString(source, display).text

    @Test
    fun `inline math in plain text is converted`() {
        assertEquals(
            "Need to sequence FOO → BAR",
            textWithMath("Need to sequence FOO $\\rightarrow$ BAR").text,
        )
    }

    @Test
    fun `prices are not math`() {
        val text = "It costs $5 and $10 today"
        assertEquals(text, textWithMath(text).text)
    }

    @Test
    fun `math paragraphs convert as the whole does`() {
        for (text in listOf(
            "a \$x^2\$\n\nb\n\n\nc \$\\alpha\$",
            "open \$\$\\frac{1}{2}\n\n\\pi\$\$ close\n\nnext",
            "costs \$5\n\nand \$10\n\n",
            "escaped \\\n\nkept",
        )) {
            val pieces = mathParagraphs(text)
            assertEquals(text, pieces.joinToString("\n"))
            assertEquals(textWithMath(text).text, pieces.joinToString("\n") { textWithMath(it).text })
        }
    }

    @Test
    fun `math paragraphs never cut display math`() {
        assertEquals(
            listOf("a\n", "\$\$x\n\ny\$\$ b\n", "c"),
            mathParagraphs("a\n\n\$\$x\n\ny\$\$ b\n\nc"),
        )
    }

    @Test
    fun `relations are spaced whatever the source says`() {
        assertEquals("α ≤ β", latex("\\alpha \\le \\beta"))
        assertEquals("a ≤ b", latex("a\\leq b"))
    }

    @Test
    fun `scripts use Unicode where fonts have it and shifted spans otherwise`() {
        assertEquals("xⁿ⁺¹", latex("x^{n+1}"))
        assertEquals("90°", latex("90^\\circ"))
        val subscript = latexToAnnotatedString("x_i")
        assertEquals("xi", subscript.text)
        assertEquals(1, subscript.spanStyles.size)
    }

    @Test
    fun `fractions and roots are linearised with grouping kept`() {
        assertEquals("½", latex("\\frac{1}{2}"))
        assertEquals("(a+b)/2", latex("\\frac{a+b}{2}"))
        assertEquals("√(x²+1)", latex("\\sqrt{x^2+1}"))
    }

    @Test
    fun `font commands map to mathematical alphabets`() {
        assertEquals("ℝⁿ", latex("\\mathbb{R}^n"))
    }

    @Test
    fun `environments are flattened`() {
        assertEquals("(1, 2; 3, 4)", latex("\\begin{pmatrix}1&2\\\\3&4\\end{pmatrix}"))
        assertEquals("{ x, x ≥ 0; −x, x < 0", latex("\\begin{cases}x & x \\ge 0\\\\-x & x < 0\\end{cases}"))
        assertEquals("a = 1\nb = 2", latex("\\begin{aligned}a &= 1 \\\\ b &= 2\\end{aligned}", display = true))
    }

    @Test
    fun `unknown commands are kept verbatim`() {
        assertEquals("\\foo", latex("\\foo"))
    }

    @Test
    fun `math node delimiters are stripped`() {
        assertEquals("x^2", mathNodeBody("\$`x^2`\$"))
        assertEquals("a", mathNodeBody("$$ a $$"))
    }
}
