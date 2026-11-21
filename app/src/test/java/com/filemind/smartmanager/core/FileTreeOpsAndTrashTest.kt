package com.filemind.smartmanager.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileTreeOpsAndTrashTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file(dir: File, rel: String, text: String): File = File(dir, rel).also { it.parentFile.mkdirs(); it.writeText(text) }

    @Test fun copyFolderKeepsSourceAndNeverOverwrites() {
        val src = tmp.newFolder("src"); val dst = tmp.newFolder("dst")
        file(src, "a/one.txt", "1"); file(src, "a/b/two.txt", "2")
        file(dst, "a/one.txt", "EXISTING")
        val r = FileTreeOps.transfer(listOf(File(src, "a")), dst, move = false)
        assertEquals(1, r.done); assertEquals(1, r.skipped); assertEquals(0, r.failed)
        assertEquals("EXISTING", File(dst, "a/one.txt").readText())
        assertEquals("2", File(dst, "a/b/two.txt").readText())
        assertTrue(File(src, "a/one.txt").exists())
    }

    @Test fun moveFolderRemovesSourceOnlyWhenEverythingMoved() {
        val src = tmp.newFolder("src"); val dst = tmp.newFolder("dst")
        file(src, "a/one.txt", "1"); file(src, "a/b/two.txt", "2")
        val r = FileTreeOps.transfer(listOf(File(src, "a")), dst, move = true)
        assertEquals(2, r.done)
        assertFalse(File(src, "a").exists())
        assertEquals("1", File(dst, "a/one.txt").readText())
    }

    @Test fun skippedFileKeepsItsSourceFolder() {
        val src = tmp.newFolder("src"); val dst = tmp.newFolder("dst")
        file(src, "a/one.txt", "1"); file(dst, "a/one.txt", "EXISTING")
        FileTreeOps.transfer(listOf(File(src, "a")), dst, move = true)
        assertTrue("source must survive when the target name was taken", File(src, "a/one.txt").exists())
    }

    @Test fun folderCannotGoIntoItself() {
        val src = tmp.newFolder("src"); file(src, "a/one.txt", "1")
        val r = FileTreeOps.transfer(listOf(File(src, "a")), File(src, "a"), move = true)
        assertEquals(1, r.failed); assertTrue(File(src, "a/one.txt").exists())
    }

    @Test fun trashAndRestoreRoundTrip() {
        val root = tmp.newFolder("trash"); val f = file(tmp.newFolder("docs"), "report.txt", "x")
        assertTrue(FileTrash.trash(root, f, 1_000L)); assertFalse(f.exists())
        val e = FileTrash.list(root).single()
        assertEquals(f.absolutePath, e.originalPath)
        val back = FileTrash.restore(e); assertNotNull(back)
        assertEquals("x", f.readText()); assertTrue(FileTrash.list(root).isEmpty())
    }

    @Test fun restoreNeverOverwritesAnExistingFile() {
        val root = tmp.newFolder("trash"); val dir = tmp.newFolder("docs")
        val f = file(dir, "a.txt", "old"); FileTrash.trash(root, f, 1_000L)
        file(dir, "a.txt", "new")
        val back = FileTrash.restore(FileTrash.list(root).single())!!
        assertEquals("new", File(dir, "a.txt").readText()); assertEquals("old", back.readText())
        assertTrue(back.name.contains("استرجاع"))
    }

    @Test fun purgeRemovesOnlyOldItems() {
        val root = tmp.newFolder("trash"); val dir = tmp.newFolder("d")
        FileTrash.trash(root, file(dir, "old.txt", "1"), 1_000L)
        FileTrash.trash(root, file(dir, "new.txt", "2"), 9_000L)
        assertEquals(1, FileTrash.purge(root, olderThanMs = 5_000L, now = 10_000L))
        assertEquals(listOf("new.txt"), FileTrash.list(root).map { it.stored.name })
    }
}
