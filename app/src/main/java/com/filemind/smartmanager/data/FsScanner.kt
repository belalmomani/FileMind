package com.filemind.smartmanager.data

import android.os.Environment
import com.filemind.smartmanager.core.FileEntry
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.attribute.BasicFileAttributes
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/** [listedDirs] = folders actually read from disk, [reusedDirs] = folders taken from the last index because their time had not changed. */
class FsScanResult(val files: List<FileEntry>, val emptyDirs: List<String>, val listedDirs: Int = 0, val reusedDirs: Int = 0)

/**
 * Walks the REAL shared storage like a normal file manager. Needs "all files access". It finds what MediaStore hides from apps on Android 11+:
 * documents, APK, archives, hidden files and folders that hold no file at all. Entries use file: URIs (opened through a FileProvider).
 * Skipped: the top-level Android folder (app-private, blocked by the system), our own trash, symbolic links.
 *
 * SPEED. A full walk of a phone with hundreds of thousands of files takes minutes, so:
 *  - one stat per entry (java.nio attributes) instead of four, and the top-level folders are walked on up to 4 threads;
 *  - INCREMENTAL: a folder's modification time changes whenever a file is added, removed or renamed inside it. The last walk's folder times are kept in
 *    [cacheFile]; a folder whose time is unchanged is not listed again, its files are taken from [previous] (the last index). Only changed folders are read.
 *    Trade-off: a file edited in place without any add/remove keeps its old size until the next full walk, which happens at least every 24 hours
 *    or when [forceFull] is set ("deep scan").
 */
object FsScanner {
    const val MAX_FILES = 400_000
    private const val TRASH_DIR = ".FileMind-Trash"   // same name as TrashStore.TRASH_DIR (kept literal so this scanner stays a plain JVM class)
    private val SKIP_TOP = setOf("Android")
    private const val FULL_WALK_EVERY_MS = 24L * 60 * 60 * 1000
    private const val CACHE_VERSION = "v1"

    private class DirInfo(val mtime: Long, val fileCount: Int)
    private class Cache(val fullWalkMs: Long, val dirs: Map<String, DirInfo>)
    private class Ctx(
        val prevByRel: Map<String, List<FileEntry>>, val cache: Map<String, DirInfo>, val children: Map<String, List<String>>,
        val count: AtomicInteger, val onProgress: (Int) -> Unit,
        val listed: AtomicInteger = AtomicInteger(0), val reused: AtomicInteger = AtomicInteger(0),
    )
    private class Acc { val files = ArrayList<FileEntry>(); val empties = ArrayList<String>(); val dirs = HashMap<String, DirInfo>() }

    private fun attrs(p: Path): BasicFileAttributes? =
        try { Files.readAttributes(p, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS) } catch (e: Exception) { null }

    private fun entry(p: Path, name: String, at: BasicFileAttributes, parentRel: String) =
        FileEntry(p.toFile().toURI().toString(), name, at.size(), at.lastModifiedTime().toMillis().takeIf { it > 0 }, parent = parentRel)

    fun scan(
        root: File = Environment.getExternalStorageDirectory(),
        previous: List<FileEntry> = emptyList(),
        cacheFile: File? = null,
        forceFull: Boolean = false,
        onProgress: (Int) -> Unit = {},
    ): FsScanResult {
        val now = System.currentTimeMillis()
        val loaded = if (forceFull || cacheFile == null) null else readCache(cacheFile, root.path)
        // The cache is only trusted together with an index that really holds the previous walk's files.
        val usable = loaded != null && now - loaded.fullWalkMs < FULL_WALK_EVERY_MS && previous.any { it.path.startsWith("file:") }
        val cache: Map<String, DirInfo> = if (usable) loaded!!.dirs else emptyMap()
        val prevByRel: Map<String, List<FileEntry>> =
            if (usable) previous.asSequence().filter { it.path.startsWith("file:") }.groupBy { it.parent.trimEnd('/') } else emptyMap()
        val children = HashMap<String, MutableList<String>>()
        for (rel in cache.keys) if (rel.isNotEmpty()) children.getOrPut(rel.substringBeforeLast('/', "")) { ArrayList() } += rel
        val ctx = Ctx(prevByRel, cache, children, AtomicInteger(0), onProgress)

        // The root itself is always listed (cheap); its sub-folders are walked in parallel.
        val rootFiles = ArrayList<FileEntry>(); val topDirs = ArrayList<String>()
        try {
            Files.newDirectoryStream(root.toPath()).use { ds ->
                for (p in ds) {
                    val name = p.fileName.toString()
                    val at = attrs(p) ?: continue
                    if (at.isSymbolicLink) continue
                    if (at.isDirectory) { if (name !in SKIP_TOP && name != TRASH_DIR) topDirs += name }
                    else if (at.isRegularFile) { rootFiles += entry(p, name, at, ""); ctx.count.incrementAndGet() }
                }
            }
        } catch (e: Exception) { return FsScanResult(emptyList(), emptyList()) }

        val pool = Executors.newFixedThreadPool(minOf(4, maxOf(1, Runtime.getRuntime().availableProcessors())))
        val parts = try {
            pool.invokeAll(topDirs.map { name -> Callable { val acc = Acc(); if (!walk(File(root, name), name, ctx, acc)) acc.empties += name; acc } })
        } finally { pool.shutdown() }

        val files = ArrayList<FileEntry>(ctx.count.get() + 16); files += rootFiles
        val empties = ArrayList<String>(); val dirs = HashMap<String, DirInfo>()
        for (f in parts) {
            val a = try { f.get() } catch (e: Exception) { continue }
            files += a.files; empties += a.empties; dirs.putAll(a.dirs)
        }
        // A walk cut short by MAX_FILES must never be cached as if it were complete.
        if (cacheFile != null && ctx.count.get() < MAX_FILES) writeCache(cacheFile, root.path, if (usable) loaded!!.fullWalkMs else now, dirs)
        return FsScanResult(files, empties, ctx.listed.get(), ctx.reused.get())
    }

    /** True when at least one file lives somewhere below [dir]. An unreadable folder is never claimed to be empty. */
    private fun walk(dir: File, rel: String, ctx: Ctx, acc: Acc): Boolean {
        if (ctx.count.get() >= MAX_FILES) return true
        val dp = dir.toPath()
        val mtime = try { Files.getLastModifiedTime(dp, LinkOption.NOFOLLOW_LINKS).toMillis() } catch (e: Exception) { return true }
        val cached = ctx.cache[rel]
        if (cached != null && cached.mtime == mtime) {
            // Unchanged folder: no listing. Its files come from the last index, its sub-folders from the last walk.
            ctx.reused.incrementAndGet()
            val reuse = ctx.prevByRel[rel].orEmpty()
            acc.files.addAll(reuse)
            ctx.onProgress(ctx.count.addAndGet(reuse.size))
            var any = cached.fileCount > 0
            for (childRel in ctx.children[rel].orEmpty()) {
                if (walk(File(dir, childRel.substringAfterLast('/')), childRel, ctx, acc)) any = true else acc.empties += childRel
            }
            acc.dirs[rel] = cached
            return any
        }
        ctx.listed.incrementAndGet()
        var any = false; var direct = 0
        val parentRel = "$rel/"
        val listed = try {
            Files.newDirectoryStream(dp).use { ds ->
                for (c in ds) {
                    if (ctx.count.get() >= MAX_FILES) break
                    val name = c.fileName.toString()
                    val at = attrs(c) ?: continue
                    if (at.isSymbolicLink) continue
                    if (at.isDirectory) {
                        if (name == TRASH_DIR) { any = true; continue }
                        val childRel = "$rel/$name"
                        if (walk(c.toFile(), childRel, ctx, acc)) any = true else acc.empties += childRel
                    } else if (at.isRegularFile) {
                        any = true; direct++
                        acc.files += entry(c, name, at, parentRel)
                        val n = ctx.count.incrementAndGet()
                        if (n % 5000 == 0) ctx.onProgress(n)
                    }
                }
            }
            true
        } catch (e: Exception) { false }
        if (!listed) return true
        acc.dirs[rel] = DirInfo(mtime, direct)
        return any
    }

    private fun readCache(f: File, rootPath: String): Cache? = try {
        if (!f.isFile) null else f.bufferedReader().useLines { lines ->
            val iter = lines.iterator()
            if (!iter.hasNext()) return@useLines null
            val h = iter.next().split('\t')
            if (h.size != 3 || h[0] != CACHE_VERSION || h[1] != rootPath) return@useLines null
            val dirs = HashMap<String, DirInfo>()
            for (l in iter) {
                val p = l.split('\t')
                if (p.size != 3) continue
                val m = p[1].toLongOrNull(); val c = p[2].toIntOrNull()
                if (m != null && c != null) dirs[p[0]] = DirInfo(m, c)
            }
            Cache(h[2].toLongOrNull() ?: 0L, dirs)
        }
    } catch (e: Exception) { null }

    private fun writeCache(f: File, rootPath: String, fullWalkMs: Long, dirs: Map<String, DirInfo>) {
        try {
            val tmp = File(f.path + ".tmp")
            tmp.bufferedWriter().use { w ->
                w.write("$CACHE_VERSION\t$rootPath\t$fullWalkMs\n")
                for ((rel, d) in dirs) {
                    if (rel.indexOf('\t') >= 0 || rel.indexOf('\n') >= 0) continue   // such folders are simply always listed
                    w.write(rel); w.write("\t"); w.write(d.mtime.toString()); w.write("\t"); w.write(d.fileCount.toString()); w.write("\n")
                }
            }
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        } catch (e: Exception) { }
    }
}
