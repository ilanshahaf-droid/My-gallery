package com.ilan.gallery

import android.content.res.AssetFileDescriptor
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Point
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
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
class DocsProvider : DocumentsProvider() {
    private val ROOT_COLS = arrayOf(Root.COLUMN_ROOT_ID, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY, Root.COLUMN_FLAGS,
        Root.COLUMN_ICON, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_MIME_TYPES)
    private val DOC_COLS = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS)

    override fun onCreate(): Boolean { context?.let { Prefs.init(it) }; return true }

    override fun queryRoots(projection: Array<out String>?): Cursor = MatrixCursor(projection ?: ROOT_COLS).apply {
        newRow().add(Root.COLUMN_ROOT_ID, "gallery").add(Root.COLUMN_TITLE, "גלריה+")
            .add(Root.COLUMN_SUMMARY, "אחרונים · מועדפים · אלבומים · ענן")
            .add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_SEARCH or Root.FLAG_SUPPORTS_IS_CHILD)
            .add(Root.COLUMN_ICON, R.mipmap.ic_launcher).add(Root.COLUMN_DOCUMENT_ID, "root").add(Root.COLUMN_MIME_TYPES, "*/*")
    }

    private fun folder(c: MatrixCursor, id: String, name: String) {
        c.newRow().add(Document.COLUMN_DOCUMENT_ID, id).add(Document.COLUMN_DISPLAY_NAME, name)
            .add(Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR).add(Document.COLUMN_SIZE, null)
            .add(Document.COLUMN_LAST_MODIFIED, null).add(Document.COLUMN_FLAGS, 0)
    }

    private fun file(c: MatrixCursor, f: File) {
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
        return ids.mapNotNull { byId[it]?.data?.let { p -> File(p) } }.filter { it.exists() }
    }

    override fun queryChildDocuments(parentId: String, projection: Array<out String>?, sortOrder: String?): Cursor {
        val c = MatrixCursor(projection ?: DOC_COLS)
        val ctx = context!!
        when {
            parentId == "root" -> {
                folder(c, "recent", "🕒 קבצים אחרונים")
                folder(c, "p:" + File(FileRepo.root, "Download").absolutePath, "📥 הורדות")
                folder(c, "fav", "❤️ מועדפים")
                folder(c, "albums", "📚 האלבומים שלי")
                folder(c, "p:" + FileRepo.root.absolutePath, "📱 כל האחסון")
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
            parentId.startsWith("p:") -> sortFiles(FileRepo.list(File(parentId.removePrefix("p:")))).forEach { file(c, it) }
            parentId.startsWith("c:") -> {
                val (k, sec, fid) = parentId.removePrefix("c:").split(":", limit = 3)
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
            documentId.startsWith("p:") -> file(c, File(documentId.removePrefix("p:")))
            documentId.startsWith("c:") -> folder(c, documentId, if (documentId.startsWith("c:g")) "Google Drive" else "OneDrive")
            documentId.startsWith("cf:") -> {
                val k = documentId.substring(3, 4)
                val (id, name, mime, size) = documentId.substring(5).split("\t")
                cloudFile(c, k, DriveFile(id, name, mime, size.toLongOrNull() ?: 0L, 0L, null, null, false))
            }
        }
        return c
    }

    override fun isChildDocument(parentId: String, docId: String): Boolean =
        parentId == "root" || (parentId.startsWith("p:") && docId.startsWith("p:") && docId.removePrefix("p:").startsWith(parentId.removePrefix("p:") + "/"))

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        if (documentId.startsWith("p:")) {
            val f = File(documentId.removePrefix("p:"))
            return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        if (documentId.startsWith("cf:")) {
            val k = documentId.substring(3, 4)
            val (id, name, mime, size) = documentId.substring(5).split("\t")
            val t = token(k) ?: throw java.io.FileNotFoundException("לא מחובר")
            val dir = File(context!!.cacheDir, "drive").apply { mkdirs() }
            val target = File(dir, "${id.hashCode()}_$name")
            if (!target.exists() || target.length() == 0L) kind(k).api.download(t, DriveFile(id, name, mime, size.toLongOrNull() ?: 0L, 0L, null, null, false), target)
            return ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY)
        }
        throw java.io.FileNotFoundException(documentId)
    }

    override fun openDocumentThumbnail(documentId: String, sizeHint: Point, signal: CancellationSignal?): AssetFileDescriptor {
        val f = File(documentId.removePrefix("p:"))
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
