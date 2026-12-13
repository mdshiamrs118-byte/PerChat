package com.perchat.app

/** Splits a chat reply into text, code blocks, tables and formulas, and turns LaTeX into readable Unicode. */
object Rich {
    const val TEXT = 0
    const val CODE = 1
    const val TABLE = 2
    const val MATH = 3

    class Seg(val kind: Int, val text: String, val lang: String = "", val rows: List<List<String>> = emptyList())

    private val fenceRe = Regex("""^\s*```\s*([\w+#.\-]*)\s*.*$""")
    private val sepRe = Regex("""^\s*\|?\s*:?-{2,}:?\s*(\|\s*:?-{2,}:?\s*)*\|?\s*$""")
    private val displayMath = Regex("""\$\$([\s\S]+?)\$\$|\\\[([\s\S]+?)\\]""")
    private val parenMath = Regex("""\\\(([\s\S]+?)\\\)""")
    private val dollarMath = Regex("""\$([^$\n]{1,120}?)\$""")

    fun split(src: String): List<Seg> {
        val out = mutableListOf<Seg>()
        val lines = src.split("\n")
        val buf = StringBuilder()
        fun flush() {
            if (buf.isNotBlank()) addText(out, buf.toString().trim('\n'))
            buf.setLength(0)
        }
        var i = 0
        while (i < lines.size) {
            val ln = lines[i]
            val fm = if (ln.trimStart().startsWith("```")) fenceRe.matchEntire(ln) else null
            if (fm != null) {
                flush()
                val code = StringBuilder()
                i++
                while (i < lines.size) {
                    if (lines[i].trim().startsWith("```")) { i++; break }
                    if (code.isNotEmpty()) code.append('\n')
                    code.append(lines[i]); i++
                }
                out.add(Seg(CODE, code.toString(), fm.groupValues[1]))
                continue
            }
            if (ln.contains('|') && i + 1 < lines.size && lines[i + 1].contains('-') && sepRe.matches(lines[i + 1])) {
                flush()
                val rows = mutableListOf(cells(ln))
                i += 2
                while (i < lines.size && lines[i].isNotBlank() && lines[i].contains('|')) { rows.add(cells(lines[i])); i++ }
                out.add(Seg(TABLE, "", rows = rows))
                continue
            }
            buf.append(ln).append('\n')
            i++
        }
        flush()
        return out
    }

    private fun cells(line: String): List<String> {
        var t = line.trim()
        if (t.startsWith("|")) t = t.substring(1)
        if (t.endsWith("|")) t = t.dropLast(1)
        return t.split("|").map { it.trim() }
    }

    private fun addText(out: MutableList<Seg>, text: String) {
        var last = 0
        for (m in displayMath.findAll(text)) {
            val before = text.substring(last, m.range.first).trim('\n')
            if (before.isNotBlank()) out.add(Seg(TEXT, inline(before)))
            val tex = if (m.groupValues[1].isNotEmpty()) m.groupValues[1] else m.groupValues[2]
            out.add(Seg(MATH, tex(tex)))
            last = m.range.last + 1
        }
        val rest = text.substring(last).trim('\n')
        if (rest.isNotBlank()) out.add(Seg(TEXT, inline(rest)))
    }

    /** Inline formulas ( \( .. \) and $ .. $ ) become Unicode text. */
    fun inline(s: String): String {
        var r = parenMath.replace(s) { tex(it.groupValues[1]) }
        r = dollarMath.replace(r) { m ->
            val g = m.groupValues[1]
            if (g.any { it in "\\^_{}=<>" }) tex(g) else m.value
        }
        return r
    }

    private val sym = mapOf(
        "alpha" to "α", "beta" to "β", "gamma" to "γ", "delta" to "δ", "epsilon" to "ε", "varepsilon" to "ε", "zeta" to "ζ", "eta" to "η",
        "theta" to "θ", "vartheta" to "ϑ", "iota" to "ι", "kappa" to "κ", "lambda" to "λ", "mu" to "μ", "nu" to "ν", "xi" to "ξ", "pi" to "π",
        "rho" to "ρ", "sigma" to "σ", "tau" to "τ", "upsilon" to "υ", "phi" to "φ", "varphi" to "φ", "chi" to "χ", "psi" to "ψ", "omega" to "ω",
        "Gamma" to "Γ", "Delta" to "Δ", "Theta" to "Θ", "Lambda" to "Λ", "Xi" to "Ξ", "Pi" to "Π", "Sigma" to "Σ", "Phi" to "Φ", "Psi" to "Ψ", "Omega" to "Ω",
        "times" to "×", "cdot" to "·", "div" to "÷", "pm" to "±", "mp" to "∓", "le" to "≤", "leq" to "≤", "ge" to "≥", "geq" to "≥",
        "ne" to "≠", "neq" to "≠", "approx" to "≈", "equiv" to "≡", "sim" to "∼", "propto" to "∝", "infty" to "∞", "sum" to "∑", "prod" to "∏",
        "int" to "∫", "oint" to "∮", "partial" to "∂", "nabla" to "∇", "in" to "∈", "notin" to "∉", "subset" to "⊂", "subseteq" to "⊆",
        "supset" to "⊃", "cup" to "∪", "cap" to "∩", "emptyset" to "∅", "forall" to "∀", "exists" to "∃", "neg" to "¬", "land" to "∧", "lor" to "∨",
        "rightarrow" to "→", "to" to "→", "leftarrow" to "←", "Rightarrow" to "⇒", "Leftarrow" to "⇐", "leftrightarrow" to "↔",
        "Leftrightarrow" to "⇔", "implies" to "⇒", "iff" to "⇔", "mapsto" to "↦", "ldots" to "…", "dots" to "…", "cdots" to "⋯",
        "degree" to "°", "circ" to "∘", "angle" to "∠", "perp" to "⊥", "parallel" to "∥", "prime" to "′", "hbar" to "ℏ", "ell" to "ℓ",
        "langle" to "⟨", "rangle" to "⟩", "lfloor" to "⌊", "rfloor" to "⌋", "lceil" to "⌈", "rceil" to "⌉", "quad" to " ", "qquad" to "  ",
        "bullet" to "•", "star" to "⋆", "oplus" to "⊕", "otimes" to "⊗"
    )

    private const val SUP_FROM = "0123456789+-=()niabcdefghjklmoprstuvwxyz"
    private const val SUP_TO = "⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁼⁽⁾ⁿⁱᵃᵇᶜᵈᵉᶠᵍʰʲᵏˡᵐᵒᵖʳˢᵗᵘᵛʷˣʸᶻ"
    private const val SUB_FROM = "0123456789+-=()aehijklmnoprstuvx"
    private const val SUB_TO = "₀₁₂₃₄₅₆₇₈₉₊₋₌₍₎ₐₑₕᵢⱼₖₗₘₙₒₚᵣₛₜᵤᵥₓ"

    private fun mapAll(s: String, from: String, to: String): String? {
        val sb = StringBuilder()
        for (ch in s.replace(" ", "")) {
            val i = from.indexOf(ch)
            if (i < 0) return null
            sb.append(to[i])
        }
        return sb.toString()
    }

    fun tex(src: String): String {
        var s = src.trim()
        s = s.replace(Regex("""\\(left|right|big|Big|bigg|Bigg)\b\s*"""), "")
        s = s.replace("\\,", " ").replace("\\;", " ").replace("\\:", " ").replace("\\!", "").replace("\\ ", " ")
        s = s.replace("\\{", "{").replace("\\}", "}").replace("\\%", "%").replace("\\&", "&")
        val frac = Regex("""\\d?frac\s*\{([^{}]*)\}\s*\{([^{}]*)\}""")
        repeat(6) {
            s = frac.replace(s) { m ->
                val a = m.groupValues[1].trim(); val b = m.groupValues[2].trim()
                fun wrap(x: String) = if (x.length <= 3 && x.all { it.isLetterOrDigit() }) x else "($x)"
                wrap(a) + "/" + wrap(b)
            }
        }
        val sqrt = Regex("""\\sqrt\s*\{([^{}]*)\}""")
        repeat(4) { s = sqrt.replace(s) { m -> "√(" + m.groupValues[1] + ")" } }
        s = Regex("""\\sqrt\s*([A-Za-z0-9])""").replace(s) { "√" + it.groupValues[1] }
        val wrapCmd = Regex("""\\(?:text|textbf|textit|mathrm|mathbf|mathit|operatorname|mathbb|mathcal|mathsf|boldsymbol)\s*\{([^{}]*)\}""")
        repeat(3) { s = wrapCmd.replace(s) { it.groupValues[1] } }
        s = Regex("""\\([A-Za-z]+)""").replace(s) { m -> sym[m.groupValues[1]] ?: m.groupValues[1] }
        s = Regex("""\^\s*\{([^{}]*)\}|\^\s*([A-Za-z0-9+\-])""").replace(s) { m ->
            val g = if (m.groupValues[1].isNotEmpty()) m.groupValues[1] else m.groupValues[2]
            mapAll(g, SUP_FROM, SUP_TO) ?: "^($g)"
        }
        s = Regex("""_\s*\{([^{}]*)\}|_\s*([A-Za-z0-9])""").replace(s) { m ->
            val g = if (m.groupValues[1].isNotEmpty()) m.groupValues[1] else m.groupValues[2]
            mapAll(g, SUB_FROM, SUB_TO) ?: "_($g)"
        }
        s = s.replace("{", "").replace("}", "")
        return s.replace(Regex("""[ \t]+"""), " ").trim()
    }
}
