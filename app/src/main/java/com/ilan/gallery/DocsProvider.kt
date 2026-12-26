package com.ilan.gallery

import android.content.Context
import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Point
import android.os.CancellationSignal
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.storage.StorageManager
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.util.Size
import java.io.File

/**
 * גלריה+ inside Android's own "choose a file" screen (the ☰ side menu), from any app:
 * recent files, downloads, favourites, albums, all storage, Google Drive and OneDrive.
 * The locked folder is deliberately NOT here — it only opens inside the app with a fingerprint.
 *
 * Document ids: "root", "recent", "fav", "albums", "album:<id>", "p:<absolute path>",
 * "c:<g|o>:<section>:<folderId>" (cloud folder), "cf:<g|o>:<id>\t<name>\t<mime>\t<size>" (cloud file)
 */

/**
 * Stage 3: the only local paths other apps may reach through gallery+ are
 * shared storage (primary volume / SD card). Canonical paths are checked so
 * ".." and symlinks cannot escape, and the app's private data (filesDir
 * incl. the locked folder, shared_prefs, databases) plus other apps'
 * Android/data and Android/obb are always refused, even when a document id
 * asks for them explicitly.
 */
object SharedPaths {
    private fun canon(f: File): File? = try { f.canonicalFile } catch (_: Exception) { null }

    private fun roots(ctx: Context): List<File> {
        val out = ArrayList<File>()
        canon(Environment.getExternalStorageDirectory())?.let { out += it }
        try {
            ctx.getSystemService(StorageManager::class.java).storageVolumes
                .filter { it.state == Environment.MEDIA_MOUNTED }
                .mapNotNull { it.directory?.let { d -> canon(d) } }
                .forEach { if (it !in out) out += it }
        } catch (_: Exception) {}
        return out
    }

    private fun under(f: File, dir: File): Boolean =
        f.path == dir.path || f.path.startsWith(dir.path + File.separator)

    /** Canonical file if it is allowed shared storage, else null. */
    fun allowed(ctx: Context, f: File): File? {
        val c = canon(f) ?: return null
        // the app's own private data, wherever it lives
        canon(ctx.dataDir)?.let { if (under(c, it)) return null }
        canon(ctx.filesDir)?.let { if (under(c, it)) return null }
        val root = roots(ctx).firstOrNull { under(c, it) } ?: return null
        // other apps' private areas on shared storage
        val rel = c.path.removePrefix(root.path).trim(File.separatorChar)
            .split(File.separatorChar).filter { it.isNotEmpty() }
        if (rel.size >= 2 && rel[0].equals("Android", true) &&
            (rel[1].equals("data", true) || rel[1].equals("obb", true))) return null
        return c
    }

    fun isAllowed(ctx: Context, f: File): Boolean = allowed(ctx, f) != null
}

class DocsProvider : DocumentsProvider() {
    private val ROOT_COLS = arrayOf(Root.COLUMN_ROOT_ID, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY, Root.COLUMN_FLAGS,
        Root.COLUMN_ICON, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_MIME_TYPES)
    private val DOC_COLS = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS)

    override fun onCreate(): Boolean { context?.let { Prefs.init(it) }; return true }

    override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(projection ?: ROOT_COLS).apply {
        newRow().add(Root.COLUMN_ROOT_ID, "gallery").add(Root.COLUMN_TITLE, "גלריה+")
            .add(Root.COLUMN_SUMMARY, "אחרונים, מועדפים, אלבומים וענן")
            .add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_SEARCH or Root.FLAG_SUPPORTS_IS_CHILD)
            .add(Root.COLUMN_ICON, R.mipmap.ic_launcher).add(Root.COLUMN_DOCUMENT_ID, "root").add(Root.COLUMN_MIME_TYPES, "*/*")
    }

    private fun folder(c: MatrixCursor, id: String, name: String) {
        c.newRow().add(Document.COLUMN_DOCUMENT_ID, id).add(Document.COLUMN_DISPLAY_NAME, name)
            .add(Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR).add(Document.COLUMN_SIZE, null)
            .add(Document.COLUMN_LAST_MODIFIED, null).add(Document.COLUMN_FLAGS, 0)
    }

    private fun file(c: MatrixCursor, f0: File) {
        val f = SharedPaths.allowed(context!!, f0) ?: return
        if (f.isDirectory) { folder(c, "p:" + f.absolutePath, f.name); return }
        val mime = FileRepo.mime(f).let { if (it == "*/*") "application/octet-stream" else it }
        val thumb = if (mime.startsWith("image/") || mime.startsWith("video/")) Document.FLAG_SUPPORTS_THUMBNAIL else 0
        c.newRow().add(Document.COLUMN_DOCUMENT_ID, "p:" + f.absolutePath).add(Document.COLUMN_DISPLAY_NAME, f.name)
            .add(Document.COLUMN_MIME_TYPE, mime).add(Document.COLUMN_SIZE, f.length())
            .add(Document.COLUMN_LAST_MODIFIED, f.lastModified()).add(Document.COLUMN_FLAGS, thumb)
    }

    private fun cloudFile(c: MatrixCursor, k: String, d: DriveFile) {
        if (d.isFolder) { folder(c, "c:$k:0:${d.id}", d.name); return }
        val api = kind(k).api
        val name = api.fileName(d)
        val mime = if (d.isGoogleDoc) FileRepo.mime(File(name)).let { if (it == "*/*") "application/pdf" else it } else d.mime
        c.newRow().add(Document.COLUMN_DOCUMENT_ID, "cf:$k:${d.id}\t$name\t${d.mime}\t${d.size}").add(Document.COLUMN_DISPLAY_NAME, name)
            .add(Document.COLUMN_MIME_TYPE, mime).add(Document.COLUMN_SIZE, if (d.size > 0) d.size else null)
            .add(Document.COLUMN_LAST_MODIFIED, d.modified).add(Document.COLUMN_FLAGS, 0)
    }

    private fun kind(k: String) = if (k == "g") CloudKind.GDRIVE else CloudKind.ONEDRIVE

    /** A fresh token without any screen: Drive by silent authorization, OneDrive by the saved refresh token */
    private fun token(k: String): String? = try {
        if (k == "g") {
            val req = com.google.android.gms.auth.api.identity.AuthorizationRequest.builder()
                .setRequestedScopes(listOf(com.google.android.gms.common.api.Scope(DRIVE_SCOPE))).build()
            val r = com.google.android.gms.tasks.Tasks.await(
                com.google.android.gms.auth.api.identity.Identity.getAuthorizationClient(context!!).authorize(req), 20, java.util.concurrent.TimeUnit.SECONDS)
            if (r.hasResolution()) null else r.accessToken
        } else {
            val j = MsAuth.refresh(Prefs.odRefresh)
            j.optString("refresh_token").takeIf { it.isNotBlank() }?.let { Prefs.odRefresh = it }
            j.optString("access_token").ifBlank { null }
        }
    } catch (_: Exception) { null }

    private fun mediaPaths(ids: List<Long>): List<File> {
        val byId = try { queryMedia(context!!).associateBy { it.id } } catch (_: Exception) { emptyMap() }
        return ids.mapNotNull { byId[it]?.data?.let { p -> File(p) } }.filter { it.exists() && SharedPaths.isAllowed(context!!, it) }
    }

    override fun queryChildDocuments(parentId: String, projection: Array<out String>?, sortOrder: String?): Cursor {
        val c = MatrixCursor(projection ?: DOC_COLS)
        val ctx = context!!
        when {
            parentId == "root" -> {
                folder(c, "recent", "קבצים אחרונים")
                folder(c, "p:" + File(FileRepo.root, "Download").absolutePath, "הורדות")
                folder(c, "fav", "מועדפים")
                folder(c, "albums", "האלבומים שלי")
                folder(c, "p:" + FileRepo.root.absolutePath, "כל האחסון")
                if (Prefs.driveConnected) folder(c, "c:g:0:", "Google Drive")
                if (Prefs.odRefresh.isNotBlank()) folder(c, "c:o:0:", "OneDrive")
            }
            parentId == "recent" -> FileRepo.recent(ctx, 30, 200).forEach { file(c, it) }
            parentId == "fav" -> {
                val a = Db.get(ctx).albums().firstOrNull { it.id == Prefs.favAlbum }
                if (a != null) mediaPaths(a.itemIds).forEach { file(c, it) }
            }
            parentId == "albums" -> Db.get(ctx).albums().forEach { folder(c, "album:${it.id}", it.name) }
            parentId.startsWith("album:") -> {
                val id = parentId.removePrefix("album:").toLongOrNull()
                Db.get(ctx).albums().firstOrNull { it.id == id }?.let { a -> mediaPaths(a.itemIds).forEach { file(c, it) } }
            }
            parentId.startsWith("p:") -> {
                val dir = SharedPaths.allowed(ctx, File(parentId.removePrefix("p:")))
                if (dir != null && dir.isDirectory)
                    sortFiles(FileRepo.list(dir)).forEach { file(c, it) }
            }
            parentId.startsWith("c:") -> {
                val parts = parentId.removePrefix("c:").split(":", limit = 3)
                if (parts.size < 3 || (parts[0] != "g" && parts[0] != "o")) return c
                val (k, sec, fid) = parts
                val t = token(k)
                if (t == null) c.extras = android.os.Bundle().apply {
                    putString(android.provider.DocumentsContract.EXTRA_ERROR, "צריך להתחבר פעם אחת מתוך גלריה+ (קבצים ← ענן)")
                } else try {
                    kind(k).api.list(t, sec.toInt(), fid.ifBlank { null }, "").forEach { cloudFile(c, k, it) }
                } catch (e: Exception) {
                    c.extras = android.os.Bundle().apply { putString(android.provider.DocumentsContract.EXTRA_ERROR, "לא ניתן לטעון: ${e.message?.take(60)}") }
                }
            }
        }
        return c
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val c = MatrixCursor(projection ?: DOC_COLS)
        when {
            documentId == "root" -> folder(c, "root", "גלריה+")
            documentId == "recent" -> folder(c, "recent", "קבצים אחרונים")
            documentId == "fav" -> folder(c, "fav", "מועדפים")
            documentId == "albums" -> folder(c, "albums", "האלבומים שלי")
            documentId.startsWith("album:") -> folder(c, documentId, "אלבום")
            documentId.startsWith("p:") -> {
                val f = SharedPaths.allowed(context!!, File(documentId.removePrefix("p:")))
                    ?: throw java.io.FileNotFoundException("אין גישה לנתיב הזה")
                file(c, f)
            }
            documentId.startsWith("c:") -> folder(c, documentId, if (documentId.startsWith("c:g")) "Google Drive" else "OneDrive")
            documentId.startsWith("cf:") -> {
                val k = documentId.substring(3, 4)
                val parts = documentId.substring(5).split("\t")
                if (parts.size < 4) throw java.io.FileNotFoundException(documentId)
                val (id, name, mime, size) = parts
                cloudFile(c, k, DriveFile(id, name, mime, size.toLongOrNull() ?: 0L, 0L, null, null, false))
            }
        }
        return c
    }

    override fun isChildDocument(parentId: String, docId: String): Boolean {
        val ctx = context ?: return false
        if (docId.startsWith("p:") && !SharedPaths.isAllowed(ctx, File(docId.removePrefix("p:")))) return false
        if (parentId == "root") return true
        if (parentId in setOf("recent", "fav", "albums") || parentId.startsWith("album:")) return docId.startsWith("p:")
        if (!parentId.startsWith("p:") || !docId.startsWith("p:")) return false
        val parent = SharedPaths.allowed(ctx, File(parentId.removePrefix("p:"))) ?: return false
        val doc = SharedPaths.allowed(ctx, File(docId.removePrefix("p:"))) ?: return false
        return doc.path.startsWith(parent.path + File.separator)
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        if (documentId.startsWith("p:")) {
            val f = SharedPaths.allowed(context!!, File(documentId.removePrefix("p:")))
                ?: throw java.io.FileNotFoundException("אין גישה לנתיב הזה")
            if (!f.isFile) throw java.io.FileNotFoundException(documentId)
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        if (documentId.startsWith("cf:")) {
            val k = documentId.substring(3, 4)
            val parts = documentId.substring(5).split("\t")
            if (parts.size < 4) throw java.io.FileNotFoundException(documentId)
            val (id, name, mime, size) = parts
            val t = token(k) ?: throw java.io.FileNotFoundException("לא מחובר")
            val dir = File(context!!.cacheDir, "drive").apply { mkdirs() }
            val safeName = File(name).name.ifBlank { "file" }
            val target = File(dir, "${id.hashCode()}_$safeName")
            if (!target.exists() || target.length() == 0L) kind(k).api.download(t, DriveFile(id, name, mime, size.toLongOrNull() ?: 0L, 0L, null, null, false), target)
            return ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        throw java.io.FileNotFoundException(documentId)
    }

    override fun openDocumentThumbnail(documentId: String, sizeHint: Point, signal: CancellationSignal?): AssetFileDescriptor {
        if (!documentId.startsWith("p:")) throw java.io.FileNotFoundException(documentId)
        val f = SharedPaths.allowed(context!!, File(documentId.removePrefix("p:")))
            ?: throw java.io.FileNotFoundException("אין גישה לנתיב הזה")
        val dir = File(context!!.cacheDir, "thumbs").apply { mkdirs() }
        val out = File(dir, "${f.absolutePath.hashCode()}_${f.lastModified()}.jpg")
        if (!out.exists()) {
            val s = Size(maxOf(sizeHint.x, 96), maxOf(sizeHint.y, 96))
            val bmp = if (FileRepo.mime(f).startsWith("video/")) android.media.ThumbnailUtils.createVideoThumbnail(f, s, signal)
                else android.media.ThumbnailUtils.createImageThumbnail(f, s, signal)
            out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        }
        return AssetFileDescriptor(ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_ONLY), 0, out.length())
    }

    override fun querySearchDocuments(rootId: String, query: String, projection: Array<out String>?): Cursor {
        val c = MatrixCursor(projection ?: DOC_COLS)
        FileRepo.search(context!!, query).take(200).forEach { file(c, it) }
        return c
    }
}
