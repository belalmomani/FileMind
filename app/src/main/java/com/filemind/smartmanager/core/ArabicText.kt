package com.filemind.smartmanager.core

/** Small Arabic text helpers used by the renamer (and usable for search normalisation). */
object ArabicText {
    /** ٠١٢٣٤٥٦٧٨٩ and ۰۱۲۳۴۵۶۷۸۹ -> 0123456789. */
    fun digitsToLatin(s: String): String = buildString(s.length) {
        for (c in s) append(
            when (c) {
                in '\u0660'..'\u0669' -> '0' + (c - '\u0660')
                in '\u06F0'..'\u06F9' -> '0' + (c - '\u06F0')
                else -> c
            }
        )
    }

    /** Removes tashkeel (fatha, damma, shadda...), the dagger alef and the tatweel (ـ). */
    fun stripDiacritics(s: String): String = s.filterNot { it in '\u064B'..'\u065F' || it == '\u0670' || it == '\u0640' }
}
