package com.filemind.smartmanager.core

data class ParsedQuery(
    val types: Set<FileType> = emptySet(),
    val extensions: Set<String> = emptySet(),
    val minSizeBytes: Long? = null,
    val year: Int? = null,
    val years: Set<Int> = emptySet(),   // two or more years ("2026 و2025")
    val notModifiedForMonths: Int? = null,
    val folderHint: String? = null,
    val wantsDuplicates: Boolean = false,
    val wantsSizeSummary: Boolean = false,
    val unrecognized: List<String> = emptyList(),
) {
    /** Only act when something was understood and nothing was left unexplained. */
    val isConfident get() = unrecognized.isEmpty() &&
        (types.isNotEmpty() || extensions.isNotEmpty() || minSizeBytes != null || year != null || years.isNotEmpty() ||
            notModifiedForMonths != null || wantsDuplicates || folderHint != null)
}

/** Local, deterministic rules. Shows what it understood; never claims to understand everything. */
object ArabicQueryParser {
    private val digitsMap = "٠١٢٣٤٥٦٧٨٩".withIndex().associate { it.value to ('0' + it.index) }
    private val words = mapOf("واحد" to 1, "اثنين" to 2, "ثلاثة" to 3, "اربعة" to 4, "أربعة" to 4, "خمسة" to 5, "ستة" to 6, "سبعة" to 7, "ثمانية" to 8, "تسعة" to 9, "عشرة" to 10, "اثني عشر" to 12)
    private val typeWords = mapOf(
        "صور" to FileType.IMAGE, "صورة" to FileType.IMAGE, "الصور" to FileType.IMAGE,
        "فيديو" to FileType.VIDEO, "فيديوهات" to FileType.VIDEO, "الفيديوهات" to FileType.VIDEO,
        "صوتيات" to FileType.AUDIO, "موسيقى" to FileType.AUDIO,
        "الأرشيفات" to FileType.ARCHIVE, "أرشيفات" to FileType.ARCHIVE, "المضغوطة" to FileType.ARCHIVE,
        "مستندات" to FileType.DOCUMENT, "مستند" to FileType.DOCUMENT, "وثائق" to FileType.DOCUMENT,
        "أرشيف" to FileType.ARCHIVE, "ارشيف" to FileType.ARCHIVE, "الأرشيف" to FileType.ARCHIVE, "مضغوط" to FileType.ARCHIVE, "مضغوطة" to FileType.ARCHIVE,
        "صوت" to FileType.AUDIO, "أغاني" to FileType.AUDIO, "اغاني" to FileType.AUDIO,
        "تطبيقات" to FileType.APK, "كتب" to FileType.PDF,
    )
    private val extWords = setOf("zip", "rar", "7z", "pdf", "apk")
    private val stop = setOf("لي", "كله", "كلها", "كلهم", "كامل", "كاملة", "جميع", "جميعها", "و", "فقط", "اريد", "أريد", "ابحث", "عن", "اعطني", "أعطني", "هات", "وريني", "ورني", "اعرض", "أظهر", "اظهر", "كل", "ملفات", "الملفات", "من", "في", "التي", "التى", "الموجودة", "مجلد", "عندي", "كم", "مساحة", "أين", "اين", "سنة", "منذ", "لم", "يتم", "تعديلها", "أكبر", "اكبر", "ميغابايت", "ميجابايت", "أشهر", "اشهر", "شهر")

    fun normalize(s: String): String = s.map { digitsMap[it] ?: it }.joinToString("")
        .replace(Regex("[\u064B-\u065F\u0640]"), "").replace('؟', ' ').replace('،', ' ').trim()

    fun parse(raw: String): ParsedQuery {
        val s = normalize(raw)
        val tokens = s.split(Regex("\\s+")).filter { it.isNotEmpty() }
        var q = ParsedQuery()
        val used = mutableSetOf<String>()
        tokens.forEach { t0 ->
            val t = t0.lowercase()
            when {
                t in extWords -> { q = q.copy(extensions = q.extensions + t); used += t0 }
                typeWords.containsKey(t0) -> { q = q.copy(types = q.types + typeWords.getValue(t0)); used += t0 }
                t0 == "المكررة" || t0 == "المتشابهة" || t0 == "مكررة" -> { q = q.copy(wantsDuplicates = true); used += t0 }
            }
        }
        Regex("(?:أكبر|اكبر) من\\s+(\\d+)\\s*(?:ميغابايت|ميجابايت|mb)", RegexOption.IGNORE_CASE).find(s)?.let {
            q = q.copy(minSizeBytes = it.groupValues[1].toLong() * 1024 * 1024); used += it.value.split(' ')
        }
        val yearRegex = Regex("(?<![0-9])((?:19|20)[0-9]{2})(?![0-9])")
        val found = yearRegex.findAll(s).map { it.groupValues[1].toInt() }.toSortedSet()
        if (found.size == 1) q = q.copy(year = found.first()) else if (found.size > 1) q = q.copy(years = found)
        tokens.filter { Regex("و?(?:19|20)[0-9]{2}").matches(it) }.forEach { used += it }
        Regex("منذ\\s+(\\S+)\\s+(?:أشهر|اشهر|شهر)").find(s)?.let { m ->
            val n = m.groupValues[1].toIntOrNull() ?: words[m.groupValues[1]]
            if (n != null) { q = q.copy(notModifiedForMonths = n); used += m.value.split(' ') }
        }
        Regex("مجلد\\s+(\\S+)").find(s)?.let { q = q.copy(folderHint = it.groupValues[1]); used += it.value.split(' ') }
        if (s.startsWith("كم مساحة")) q = q.copy(wantsSizeSummary = true)
        val leftover = tokens.filter { it !in used && it !in stop && it.toIntOrNull() == null && it.lowercase() !in extWords }
        return q.copy(unrecognized = leftover)
    }
}
