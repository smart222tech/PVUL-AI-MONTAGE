package com.pvul.montage.export

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.File
import java.io.IOException

/** Сохраняет готовый MP4 в галерею: Movies/PVUL AI MONTAGE. */
object MediaSaver {

    fun saveToGallery(context: Context, file: File): Uri {
        val resolver = context.contentResolver
        val isQ = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, "PVUL_${System.currentTimeMillis()}.mp4")
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (isQ) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/PVUL AI MONTAGE")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("Не удалось создать файл в галерее")

        try {
            resolver.openOutputStream(uri)?.use { out ->
                file.inputStream().use { input -> input.copyTo(out) }
            } ?: throw IOException("Не удалось открыть файл для записи")
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }

        if (isQ) {
            val done = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
            resolver.update(uri, done, null, null)
        }
        file.delete()
        return uri
    }
}
