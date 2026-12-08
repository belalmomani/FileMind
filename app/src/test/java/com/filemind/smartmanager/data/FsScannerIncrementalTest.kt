package com.filemind.smartmanager.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.FileTime

class FsScannerIncrementalTest {
    private fun tree(): File {
        val root = Files.createTempDirectory("fsinc").toFile()
        fun file(rel: String, text: String) { val f = File(root, rel); f.parentFile.mkdirs(); f.writeText(text) }
        file("root.txt", "r"); file("a/b/doc.txt", "hello"); file("a/b/.hidden", "xyz"); file("c/c1.txt", "1"); file("c/d/c2.txt", "22")
        File(root, "a/empty").mkdirs()
        return root
    }
    private fun bump(d: File) { Files.setLastModifiedTime(d.toPath(), FileTime.fromMillis(d.lastModified() + 5000)) }
    private fun names(r: FsScanResult) = r.files.map { it.parent + it.name }.toSet()

    @Test fun incrementalResultEqualsAFullWalkAfterChanges() {
        val root = tree(); val cache = File.createTempFile("fscache", ".txt")
        try {
            val first = FsScanner.scan(root, emptyList(), cache)
            File(root, "a/b/new.txt").writeText("new"); File(root, "a/b/.hidden").delete(); bump(File(root, "a/b"))
            File(root, "z").mkdirs(); File(root, "z/z.txt").writeText("z")
            File(root, "c/d/c2.txt").delete(); bump(File(root, "c/d"))
            val inc = FsScanner.scan(root, first.files, cache)
            val full = FsScanner.scan(root)
            assertEquals(names(full), names(inc))
            assertEquals(full.emptyDirs.toSet(), inc.emptyDirs.toSet())
            assertTrue("a/b/new.txt" in names(inc)); assertTrue("c/d/c2.txt" !in names(inc))
        } finally { root.deleteRecursively(); cache.delete() }
    }

    @Test fun unchangedFoldersAreNotRelistedAndADeepScanSeesEverything() {
        val root = tree(); val cache = File.createTempFile("fscache", ".txt")
        try {
            val first = FsScanner.scan(root, emptyList(), cache)
            val dir = File(root, "a/b"); val m = Files.getLastModifiedTime(dir.toPath())
            File(dir, "doc.txt").writeText("hello world, much longer now")   // size changes, the folder time is put back: "nothing was added or removed"
            Files.setLastModifiedTime(dir.toPath(), m)
            val inc = FsScanner.scan(root, first.files, cache)
            assertEquals("unchanged folder is taken from the last index", 5L, inc.files.first { it.name == "doc.txt" }.size)
            val deep = FsScanner.scan(root, first.files, cache, forceFull = true)
            assertEquals(28L, deep.files.first { it.name == "doc.txt" }.size)
        } finally { root.deleteRecursively(); cache.delete() }
    }

    @Test fun statsShowThatOnlyChangedFoldersAreRead() {
        val root = tree(); val cache = File.createTempFile("fscache", ".txt")
        try {
            val first = FsScanner.scan(root, emptyList(), cache)
            assertEquals(0, first.reusedDirs); assertTrue(first.listedDirs >= 5)
            File(root, "c/d/extra.txt").writeText("e"); bump(File(root, "c/d"))
            val second = FsScanner.scan(root, first.files, cache)
            assertEquals("only c/d is read again", 1, second.listedDirs)
            assertEquals(first.listedDirs - 1, second.reusedDirs)
        } finally { root.deleteRecursively(); cache.delete() }
    }

    @Test fun cacheIsIgnoredWithoutAMatchingIndex() {
        val root = tree(); val cache = File.createTempFile("fscache", ".txt")
        try {
            FsScanner.scan(root, emptyList(), cache)
            File(root, "a/b/late.txt").writeText("x")   // folder time is NOT bumped on purpose
            val r = FsScanner.scan(root, emptyList(), cache)   // empty index (e.g. database was cleared) => must list everything
            assertTrue("a/b/late.txt" in names(r))
        } finally { root.deleteRecursively(); cache.delete() }
    }

    @Test fun progressIsReported() {
        val root = Files.createTempDirectory("fsprog").toFile()
        try {
            repeat(6000) { File(root, "d").also { d -> d.mkdirs() }; File(root, "d/f$it.txt").writeText("") }
            var last = 0
            FsScanner.scan(root, onProgress = { last = it })
            assertTrue(last >= 5000)
        } finally { root.deleteRecursively() }
    }
}
