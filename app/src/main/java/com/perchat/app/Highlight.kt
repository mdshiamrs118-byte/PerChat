package com.perchat.app

import android.graphics.Typeface
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan

/** Light, language-agnostic syntax colouring for code blocks. */
object Highlight {
    private val kw = ("if else elif for while do return function fun def class interface struct enum import from as package const let var val " +
        "public private protected static final void int float double long bool boolean char string String true false null None True False nil " +
        "new this self super try catch except finally throw throws raise switch case break continue default in is not and or with yield async await " +
        "lambda extends implements override object when where use using namespace typeof instanceof pub mut impl fn trait go defer chan select " +
        "echo fi then done esac print println SELECT FROM WHERE INSERT UPDATE DELETE JOIN CREATE TABLE").split(" ").toSet()

    private val re = Regex("""(/\*[\s\S]*?\*/|//[^\n]*|(?<![\w&])#[^\n]*)|("(?:\\.|[^"\\\n])*"|'(?:\\.|[^'\\\n])*'|`[^`\n]*`)|(\b\d+(?:\.\d+)?\b)|(\b[A-Za-z_][A-Za-z_0-9]*\b)""")

    fun apply(code: String): CharSequence {
        val sp = SpannableString(code)
        val light = Pal.light
        val cComment = Pal.dim
        val cString = if (light) 0xFF2E7D32.toInt() else 0xFFA5D6A7.toInt()
        val cNumber = if (light) 0xFFE65100.toInt() else 0xFFFFCC80.toInt()
        val cKey = Pal.accent
        for (m in re.findAll(code)) {
            val color = when {
                m.groups[1] != null -> cComment
                m.groups[2] != null -> cString
                m.groups[3] != null -> cNumber
                m.groups[4] != null && m.groupValues[4] in kw -> cKey
                else -> continue
            }
            sp.setSpan(ForegroundColorSpan(color), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (color == cKey) sp.setSpan(StyleSpan(Typeface.BOLD), m.range.first, m.range.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return sp
    }
}
