package com.ilan.gallery

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import java.io.File

/** Copies files chosen in a cloud app (through the system picker) into Downloads */
object CloudImport {
    fun save(ctx: Context, uris: List<Uri>): Int {
        val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).apply { mkdirs() }
        var ok = 0
        val paths = ArrayList<String>()
        for (u in uris) {
            try {
                var name = "קובץ_${System.currentTimeMillis()}"
                ctx.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst() && !c.isNull(0)) name = c.getString(0)
                }
                var target = File(dir, name)
                var n = 1
                val base = name.substringBeforeLast('.', name)
                val ext = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
                while (target.exists()) { target = File(dir, "$base ($n)$ext"); n++ }
                ctx.contentResolver.openInputStream(u)?.use { input -> target.outputStream().use { input.copyTo(it) } } ?: continue
                paths += target.absolutePath
                ok++
            } catch (_: Exception) {}
        }
        if (paths.isNotEmpty()) FileRepo.scan(ctx, *paths.toTypedArray())
        return ok
    }
}
