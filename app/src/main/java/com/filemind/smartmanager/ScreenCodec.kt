package com.filemind.smartmanager

import com.filemind.smartmanager.core.Category
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Saves the navigation stack as plain strings so it survives the system killing the app in the background.
 * Screens that carry code or a search filter (custom predicates, FileFilter) and the vault are not restored: the stack resumes at the last restorable screen.
 */
object ScreenCodec {
    private val simple: Map<String, Screen> = mapOf(
        "home" to Screen.Home, "folders" to Screen.Folders, "ops" to Screen.Ops, "settings" to Screen.Settings, "storage" to Screen.Storage,
        "organizer" to Screen.Organizer, "duplicates" to Screen.Duplicates, "archives" to Screen.Archives, "timeline" to Screen.Timeline,
        "similar" to Screen.Similar, "compare" to Screen.Compare, "browser" to Screen.Browser, "explorer" to Screen.Explorer,
        "whatsapp" to Screen.WhatsApp, "trash" to Screen.Trash, "wall" to Screen.Wall, "timemachine" to Screen.TimeMachine,
        "colors" to Screen.Colors, "photomap" to Screen.PhotoMap, "photoclean" to Screen.PhotoClean, "transfer" to Screen.Transfer,
    )

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun dec(s: String) = URLDecoder.decode(s, "UTF-8")

    fun encode(s: Screen): String? {
        simple.entries.firstOrNull { it.value == s }?.let { return it.key }
        if (s is Screen.Files && s.custom == null && s.filter == null)
            return "files|" + enc(s.key) + "|" + enc(s.title) + "|" + (s.category?.name ?: "") + "|" + enc(s.folder ?: "")
        return null
    }

    fun decode(text: String): Screen? {
        simple[text]?.let { return it }
        val p = text.split('|')
        if (p.size != 5 || p[0] != "files") return null
        return try {
            Screen.Files(dec(p[1]), dec(p[2]), p[3].takeIf { it.isNotEmpty() }?.let { Category.valueOf(it) }, null, dec(p[4]).ifEmpty { null })
        } catch (e: Exception) { null }
    }
}
