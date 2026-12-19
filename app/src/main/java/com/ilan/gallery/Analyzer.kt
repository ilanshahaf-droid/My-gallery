package com.ilan.gallery

import android.app.Application
import android.content.Context
import android.util.Size
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.label.ImageLabeler
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class GalleryApp : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
    }

    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .components { add(VideoFrameDecoder.Factory()) }
        .crossfade(true)
        .build()
}

/**
 * Sorts photos in the background, entirely on the phone:
 * counts faces (and how big they are) and how much text is in each photo.
 * Results go to the local database; nothing is uploaded anywhere.
 */
class AnalyzeWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val ctx = applicationContext
        val db = Db.get(ctx)
        val done = db.analyzedIds()
        val todo = try {
            queryMedia(ctx).filter { !it.isVideo && it.id !in done }
        } catch (e: SecurityException) {
            return@withContext Result.success()
        }
        if (todo.isEmpty()) {
            if (Prefs.facesOn) try { FaceIndexer.run(ctx) { isStopped } } catch (_: Exception) {}
            return@withContext if (isStopped) Result.retry() else Result.success()
        }

        val faces = FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setMinFaceSize(0.05f)
                .build()
        )
        val text = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        val labeler = ImageLabeling.getClient(ImageLabelerOptions.DEFAULT_OPTIONS)
        try {
            for ((i, m) in todo.withIndex()) {
                if (isStopped) return@withContext Result.retry()
                // every so often, group the faces found so far — people appear while sorting continues
                if (i > 0 && i % 120 == 0 && Prefs.facesOn) try { FaceIndexer.run(ctx) { isStopped } } catch (_: Exception) {}
                val a = try {
                    analyze(ctx, m, faces, text, labeler)
                } catch (e: Exception) {
                    Analysis(0, 0f, 0, 0f, v = ANALYSIS_VERSION) // unreadable file: don't try it again every time
                }
                db.putAnalysis(m.id, a)
            }
        } finally {
            faces.close(); text.close(); labeler.close()
        }
        // second pass: who is in the photos (face recognition, on the phone)
        if (Prefs.facesOn) try { FaceIndexer.run(ctx) { isStopped } } catch (_: Exception) {}
        if (isStopped) Result.retry() else Result.success()
    }

    private fun analyze(ctx: Context, m: MediaItem, faceDet: FaceDetector, textRec: TextRecognizer, labeler: ImageLabeler): Analysis {
        val bmp = ctx.contentResolver.loadThumbnail(m.uri, Size(720, 720), null)
        try {
            val img = InputImage.fromBitmap(bmp, 0)
            val w = bmp.width.toFloat().coerceAtLeast(1f)
            val h = bmp.height.toFloat().coerceAtLeast(1f)
            val found = Tasks.await(faceDet.process(img))
            val big = found.maxOfOrNull { it.boundingBox.width() / w } ?: 0f
            val t = Tasks.await(textRec.process(img))
            var lines = 0
            var area = 0f
            for (b in t.textBlocks) {
                lines += b.lines.size
                b.boundingBox?.let { area += it.width() * it.height() / (w * h) }
            }
            val labels = try {
                Tasks.await(labeler.process(img)).filter { it.confidence >= 0.6f }.joinToString(",") { it.text.lowercase() }
            } catch (_: Exception) { "" }
            val (lat, lng) = gps(ctx, m)
            return Analysis(found.size, big, lines, area.coerceAtMost(1f),
                labels = labels, text = t.text.lowercase().take(600), hash = dHash(bmp), lat = lat, lng = lng, v = ANALYSIS_VERSION)
        } finally {
            bmp.recycle()
        }
    }

    /** Location from the photo's EXIF (needs the "media location" permission) */
    private fun gps(ctx: Context, m: MediaItem): Pair<Double, Double> = try {
        val u = android.provider.MediaStore.setRequireOriginal(m.uri)
        ctx.contentResolver.openInputStream(u)?.use { s ->
            androidx.exifinterface.media.ExifInterface(s).latLong?.let { it[0] to it[1] }
        } ?: (0.0 to 0.0)
    } catch (_: Exception) { 0.0 to 0.0 }

    /** 64-bit difference hash: near-identical photos get (almost) the same number */
    private fun dHash(src: android.graphics.Bitmap): Long {
        val b = android.graphics.Bitmap.createScaledBitmap(src, 9, 8, true)
        var h = 0L
        for (y in 0 until 8) for (x in 0 until 8) {
            val l = lum(b.getPixel(x, y)); val r = lum(b.getPixel(x + 1, y))
            h = (h shl 1) or (if (l > r) 1L else 0L)
        }
        if (b !== src) b.recycle()
        return if (h == 0L) 1L else h
    }
    private fun lum(c: Int) = (android.graphics.Color.red(c) * 299 + android.graphics.Color.green(c) * 587 + android.graphics.Color.blue(c) * 114) / 1000

    companion object {
        fun start(ctx: Context) {
            if (!Prefs.autoSort) return
            WorkManager.getInstance(ctx).enqueueUniqueWork(
                "analyze", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<AnalyzeWorker>().build()
            )
        }
    }
}
