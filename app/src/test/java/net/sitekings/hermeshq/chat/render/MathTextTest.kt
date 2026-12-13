package net.sitekings.hermeshq.chat.render

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Upstream `Tests/Chat/Transcript/MathRenderTests` (extract) and `Tests/MathTypesetTests` (samples). */
class MathTextTest {
    @Test fun formulasBecomeTokensAndComeBackAsWritten() {
        val text = "Energy: \$E = mc^2\$, and \\(a_1 + b_2\\)."
        val taken = MathText.extract(text)
        assertEquals(listOf("E = mc^2", "a_1 + b_2"), taken.formulas.map { it.source })
        assertFalse(taken.text.contains("$") || taken.text.contains("_"))
        assertEquals(text, MathText.restore(taken.text, taken.formulas))
    }

    @Test fun codeIsLeftAlone() {
        val text = "Run `echo \$HOME_DIR=\$x^2\$` then\n```\n\$\$x^2\$\$\n```\nand \$y^2\$"
        val taken = MathText.extract(text)
        assertEquals(listOf("y^2"), taken.formulas.map { it.source })
        assertTrue(taken.text.contains("`echo \$HOME_DIR=\$x^2\$`"))
        assertTrue(taken.text.contains("```\n\$\$x^2\$\$\n```"))
    }

    @Test fun aDisplayFormulaOnItsOwnLinesIsItsOwnParagraph() {
        val own = MathText.extract("Here:\n\$\$\n\\frac{a}{b}\n\$\$\nDone.")
        assertEquals(true, own.formulas.first().ownParagraph)
        assertTrue(own.text.contains("\n\n0\n\n"))
        val inSentence = MathText.extract("So \$\$x^2\$\$ grows.")
        assertEquals(false, inSentence.formulas.first().ownParagraph)
        assertEquals("So 0 grows.", inSentence.text)
    }

    @Test fun pricesAndUnclosedDelimitersStayText() {
        assertTrue(MathText.extract("It costs \$5 and \$10.").formulas.isEmpty())
        assertTrue(MathText.extract("Streaming: \$\$\\frac{a}{").formulas.isEmpty())
    }

    @Test fun voiceReadsTheSource() {
        assertEquals("So Formula: E = mc^2 holds", MathText.spoken("So \$E = mc^2\$ holds"))
    }

    @Test fun readableTextForPlainFormulas() {
        assertEquals("E = mc²", MathText.readable("E = mc^2"))
        assertEquals("x₁ + x₂", MathText.readable("x_1 + x_2"))
    }

    private val samples = listOf(
        "E = mc^2",
        "x = \\frac{-b \\pm \\sqrt{b^2 - 4ac}}{2a}",
        "\\lVert \\vec{v} \\rVert = \\sqrt{\\sum_{i=1}^{n} v_i^2}",
        "\\vec{v} \\in \\mathbb{R}^n",
        "\\sum_{i=1}^{n} i = \\frac{n(n+1)}{2} \\qquad \\int_{0}^{\\infty} e^{-x^2}\\,dx = \\frac{\\sqrt{\\pi}}{2}",
        "\\begin{aligned} (a+b)^2 &= (a+b)(a+b) \\\\ &= a^2 + 2ab + b^2 \\end{aligned}",
        "f(x) = \\begin{cases} x^2 & \\text{if } x \\ge 0 \\\\ -x & \\text{otherwise} \\end{cases}",
        "\\begin{pmatrix} 1 & 2 \\\\ 3 & 4 \\end{pmatrix}",
        "\\begin{bmatrix} a & b \\\\ c & d \\end{bmatrix} \\begin{vmatrix} 1 & 0 \\\\ 0 & 1 \\end{vmatrix} \\begin{Bmatrix} x \\end{Bmatrix}",
        "\\begin{align} \\nabla \\cdot \\mathbf{E} &= \\frac{\\rho}{\\varepsilon_0} \\\\ \\nabla \\times \\mathbf{B} &= \\mu_0 \\mathbf{J} \\end{align}",
        "\\begin{align*} y &= mx + b \\tag{1} \\label{eq:x} \\end{align*}",
        "\\begin{equation} \\dfrac{\\partial u}{\\partial t} = \\alpha \\nabla^2 u \\end{equation}",
        "\\lim_{x \\to 0} \\frac{\\sin x}{x} = 1",
        "\\left( \\frac{a}{b} \\right)^n \\cdot \\binom{n}{k}",
        "\\mathcal{L} = \\operatorname{argmin}_\\theta \\mathbb{E}[\\ell(\\theta)]",
        "\\hat{y} = \\sigma(\\mathbf{W}\\mathbf{x} + \\mathbf{b})",
        "P(A \\mid B) = \\frac{P(B \\mid A)\\,P(A)}{P(B)}",
        "\\overline{z} \\cdot \\underbrace{a + b}_{c} \\to \\infty",
        "\\begin{gather} a = b \\\\ c = d \\end{gather}",
        "\\boxed{x = 1} \\quad \\text{and} \\quad \\boldsymbol{\\beta} \\neq \\emptyset",
        "\\begin{array}{cc} a & b \\\\ c & d \\end{array}",
        "a \\equiv b \\pmod{n}, \\quad \\mathrm{d}x, \\quad x \\mapsto x^2, \\quad \\forall \\epsilon > 0\\ \\exists \\delta",
    )

    @Test fun everySampleSets() {
        for (s in samples) assertNotNull(s, MathTex.parse(s))
    }

    @Test fun unknownCommandsAndEmptyFormulasDoNot() {
        assertNull(MathTex.parse("\\notacommand{x}"))
        assertNull(MathTex.parse(""))
        assertNull(MathTex.parse("\\frac{a}{"))
    }

    @Test fun onlyStructuredFormulasNeedTypesetting() {
        assertFalse(MathTex.needsTypesetting("E = mc^2"))
        assertTrue(MathTex.needsTypesetting("\\frac{a}{b}"))
        assertTrue(MathTex.needsTypesetting("e^{-x^2}"))
    }

    @Test fun preparedEnvironments() {
        assertEquals("\\begin{aligned} y &= 1  \\end{aligned}", MathTex.prepared("\\begin{align*} y &= 1 \\tag{1} \\end{align*}"))
        assertEquals("\\begin{matrix} a \\end{matrix}", MathTex.prepared("\\begin{array}{c} a \\end{array}"))
    }
}
