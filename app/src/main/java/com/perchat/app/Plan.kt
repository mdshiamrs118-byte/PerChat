package com.perchat.app

/** The AI's checklist for a bigger job. */
class Step(val text: String, var done: Boolean = false)

object Plan {
    /** Steps from "a | b | c" or one per line, without the numbers or bullets the AI may add. */
    fun parse(body: String): List<Step> = body.split('|', '\n')
        .map { it.trim().replace(Regex("""^(\d+[.):]|[-*•]|\[[ xX]?])\s*"""), "").trim() }
        .filter { it.isNotEmpty() }.take(20).map { Step(it.take(160)) }

    /** Ticks the steps named in "2" or "1, 3" or "1-3". */
    fun mark(steps: List<Step>, which: String) {
        Regex("""(\d+)(?:\s*-\s*(\d+))?""").findAll(which).forEach { m ->
            val a = m.groupValues[1].toIntOrNull() ?: return@forEach
            val b = m.groupValues[2].toIntOrNull() ?: a
            for (n in a..minOf(b, steps.size)) if (n >= 1) steps[n - 1].done = true
        }
    }

    fun describe(steps: List<Step>) = steps.mapIndexed { i, s -> "${if (s.done) "[x]" else "[ ]"} ${i + 1}. ${s.text}" }.joinToString("\n")
}

/** What changed between two texts, line by line. */
object Diff {
    /** [mark] is ' ', '-' or '+'. */
    class Line(val mark: Char, val text: String)

    private fun split(s: String) = if (s.isEmpty()) emptyList() else s.removeSuffix("\n").split("\n")

    fun lines(old: String, new: String): List<Line> {
        val a = split(old)
        val b = split(new)
        var head = 0
        while (head < a.size && head < b.size && a[head] == b[head]) head++
        var tail = 0
        while (tail < a.size - head && tail < b.size - head && a[a.size - 1 - tail] == b[b.size - 1 - tail]) tail++
        val x = a.subList(head, a.size - tail)
        val y = b.subList(head, b.size - tail)
        val out = ArrayList<Line>()
        for (i in 0 until head) out.add(Line(' ', a[i]))
        if (x.size.toLong() * y.size > 4_000_000L) { x.forEach { out.add(Line('-', it)) }; y.forEach { out.add(Line('+', it)) } }
        else {
            // longest common subsequence of the part that differs
            val t = Array(x.size + 1) { IntArray(y.size + 1) }
            for (i in x.indices.reversed()) for (j in y.indices.reversed()) t[i][j] = if (x[i] == y[j]) t[i + 1][j + 1] + 1 else maxOf(t[i + 1][j], t[i][j + 1])
            var i = 0
            var j = 0
            while (i < x.size || j < y.size) {
                if (i < x.size && j < y.size && x[i] == y[j]) { out.add(Line(' ', x[i])); i++; j++ }
                else if (i < x.size && (j >= y.size || t[i + 1][j] >= t[i][j + 1])) out.add(Line('-', x[i++]))
                else out.add(Line('+', y[j++]))
            }
        }
        for (i in a.size - tail until a.size) out.add(Line(' ', a[i]))
        return out
    }

    /** Only the changes with [context] lines around them; skipped stretches become one line marked '@'. */
    fun hunks(all: List<Line>, context: Int = 3): List<Line> {
        val keep = BooleanArray(all.size)
        all.forEachIndexed { i, l -> if (l.mark != ' ') for (k in maxOf(0, i - context)..minOf(all.size - 1, i + context)) keep[k] = true }
        val out = ArrayList<Line>()
        var line = 1   // in the newer text
        var gap = true
        all.forEachIndexed { i, l ->
            if (keep[i]) { if (gap) out.add(Line('@', "line $line")); out.add(l); gap = false } else gap = true
            if (l.mark != '-') line++
        }
        return out
    }
}
