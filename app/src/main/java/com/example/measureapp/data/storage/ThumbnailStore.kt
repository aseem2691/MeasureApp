package com.example.measureapp.data.storage

import java.io.File

/** 256 px JPEG thumbnails for History, one file per measurement id (spec §8). */
class ThumbnailStore(private val dir: File) {
    fun fileFor(measurementId: Long): File = File(dir, "$measurementId.jpg")

    fun write(measurementId: Long, jpeg: ByteArray): File {
        dir.mkdirs()
        return fileFor(measurementId).apply { writeBytes(jpeg) }
    }

    fun delete(measurementId: Long) {
        fileFor(measurementId).delete()
    }

    fun deleteAll() {
        dir.listFiles()?.forEach { it.delete() }
    }
}
