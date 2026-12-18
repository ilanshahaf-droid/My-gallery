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
        if (todo.isEmpty()) return@withContext Result.success()

        val faces = FaceDetection.getClient(
            FaceDetectorOptions.Builder()
                .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
                .setMinFaceSize(0.05f)
                .build()
        )
        val text = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            for (m in todo) {
                if (isStopped) return@withContext Result.retry()
                val a = try {
                    analyze(ctx, m, faces, text)
                } catch (e: Exception) {
                    Analysis(0, 0f, 0, 0f) // unreadable file: don't try it again every time
                }
                db.putAnalysis(m.id, a)
            }
        } finally {
            faces.close(); text.close()
        }
        Result.success()
    }

    private fun analyze(ctx: Context, m: MediaItem, faceDet: FaceDetector, textRec: TextRecognizer): Analysis {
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
            return Analysis(found.size, big, lines, area.coerceAtMost(1f))
        } finally {
            bmp.recycle()
        }
    }

    companion object {
        fun start(ctx: Context) {
            if (!Prefs.autoSort) return
            WorkManager.getInstance(ctx).enqueueUniqueWork(
                "analyze", ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<AnalyzeWorker>().build()
            )
        }
    }
}
