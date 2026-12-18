package com.galeriara.debug

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.File

/** Debug-only, nonexported provider restricted to owned test fixtures. */
class A09PhotoProvider : ContentProvider() {
    override fun onCreate() = true
    private fun file(uri: Uri): File {
        val root = File(context!!.cacheDir, "a09-fixtures").canonicalFile
        return File(root, uri.lastPathSegment ?: error("Missing fixture")).canonicalFile.also {
            require(it.parentFile == root && it.isFile)
        }
    }
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor {
        val f = file(uri)
        val columns = projection ?: arrayOf(MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.DATE_MODIFIED, MediaStore.Images.Media.SIZE)
        return MatrixCursor(columns).apply { addRow(columns.map { when (it) {
            MediaStore.Images.Media.DISPLAY_NAME -> f.name
            MediaStore.Images.Media.DATE_MODIFIED -> f.lastModified() / 1000
            MediaStore.Images.Media.SIZE -> f.length()
            MediaStore.Images.Media.DATE_TAKEN -> null
            else -> error("Unsupported fixture column")
        } }.toTypedArray()) }
    }
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        require(mode == "r")
        return ParcelFileDescriptor.open(file(uri), ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun getType(uri: Uri) = if (file(uri).extension == "png") "image/png" else "image/jpeg"
    override fun insert(uri: Uri, values: ContentValues?): Uri? = error("Read only")
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = error("Read only")
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = error("Read only")
}
