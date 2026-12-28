package com.mahmoudadel.masbrowser.phone

/**
 * Latin digits everywhere. Arabic-Indic (0-9 U+0660..), Extended Arabic-Indic (U+06F0..) and
 * Devanagari digits are folded to 0-9 so a PIN or a port typed on either app compares and
 * prints the same, whatever the device locale is.
 */
object Digits {

    fun latin(input: String): String {
        if (input.isEmpty()) return input
        val builder = StringBuilder(input.length)
        for (ch in input) {
            val value = when (ch) {
                in '\u0660'..'\u0669' -> ch - '\u0660'
                in '\u06F0'..'\u06F9' -> ch - '\u06F0'
                in '\u0966'..'\u096F' -> ch - '\u0966'
                else -> -1
            }
            if (value >= 0) builder.append(('0' + value)) else builder.append(ch)
        }
        return builder.toString()
    }

    fun digitsOnly(input: String): String = latin(input).filter { it in '0'..'9' }
}
