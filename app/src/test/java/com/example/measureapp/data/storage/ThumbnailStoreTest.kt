package com.example.measureapp.data.storage

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ThumbnailStoreTest {

    @get:Rule val tmp = TemporaryFolder()

    @Test fun writesReadsAndDeletes() {
        val dir = File(tmp.root, "thumbs")
        val store = ThumbnailStore(dir)
        val f = store.write(42, byteArrayOf(1, 2, 3))
        assertEquals(File(dir, "42.jpg"), f)
        assertArrayEquals(byteArrayOf(1, 2, 3), f.readBytes())
        store.delete(42)
        assertFalse(f.exists())
    }

    @Test fun deleteAllEmptiesTheDirectory() {
        val store = ThumbnailStore(File(tmp.root, "thumbs"))
        store.write(1, byteArrayOf(1))
        store.write(2, byteArrayOf(2))
        store.deleteAll()
        assertTrue(store.fileFor(1).exists().not() && store.fileFor(2).exists().not())
    }

    @Test fun deletingMissingFileIsHarmless() {
        ThumbnailStore(File(tmp.root, "none")).delete(7)
    }
}
