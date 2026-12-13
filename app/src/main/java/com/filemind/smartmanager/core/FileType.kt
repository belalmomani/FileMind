package com.filemind.smartmanager.core

/** Single source of truth for type → color (ARGB). Used by icons, folders, charts, timeline. */
enum class FileType(val argb: Long, val extensions: Set<String>) {
    IMAGE(0xFFA79BD6, setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "bmp")),
    VIDEO(0xFF4FA3B8, setOf("mp4", "mkv", "avi", "mov", "3gp", "webm")),
    AUDIO(0xFF7FA38A, setOf("mp3", "m4a", "aac", "wav", "ogg", "flac", "opus")),
    PDF(0xFFB58B6B, setOf("pdf", "epub")),
    DOCUMENT(0xFFC9A98B, setOf("doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "odt", "csv")),
    ARCHIVE(0xFFD4B26A, setOf("zip", "rar", "7z")),
    APK(0xFF7C93A8, setOf("apk", "xapk")),
    UNKNOWN(0xFF9A9A94, emptySet());

    companion object {
        private val BY_EXTENSION: Map<String, FileType> by lazy { entries.flatMap { t -> t.extensions.map { it to t } }.toMap() }

        fun fromExtension(ext: String?): FileType = BY_EXTENSION[ext?.lowercase().orEmpty()] ?: UNKNOWN
        const val HIDDEN_ARGB = 0xFF9A93A8
    }
}

data class FileEntry(
    val path: String,
    val name: String,
    val size: Long,
    val modifiedMs: Long?,          // null = unknown
    val exifDateMs: Long? = null,   // null = no EXIF; never invented
    val accessible: Boolean = true,
    val parent: String = "",      // folder label (document id / relative path)
) {
    // Computed once per file and remembered (not part of equals/copy). Every screen asks for the type of every file, often 10+ times:
    // re-parsing the name each time cost whole seconds on 400k files.
    private var extCache: String? = null
    private var extDone = false
    private var typeCache: FileType? = null
    val extension: String? get() { if (!extDone) { extCache = name.substringAfterLast('.', "").lowercase().ifEmpty { null }; extDone = true }; return extCache }
    val baseName: String get() = if (extension == null) name else name.substringBeforeLast('.')
    val type: FileType get() = typeCache ?: FileType.fromExtension(extension).also { typeCache = it }
    val isHidden: Boolean get() = name.startsWith(".")
}
