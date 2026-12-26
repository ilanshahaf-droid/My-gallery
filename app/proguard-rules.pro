# Stage 1 (release/R8) keep rules — minimal, only what reflection needs.
#
# WorkManager instantiates workers by class name (stored in its own database),
# so renaming them would break work enqueued before the update.
-keep class * extends androidx.work.ListenableWorker {
    <init>(android.content.Context, androidx.work.WorkerParameters);
}
# Tesseract4Android JNI: native methods are bound by class/method name
-keep class com.googlecode.** { *; }
-keep class cz.adaptech.** { *; }
# ML Kit, TensorFlow Lite, Coil, Media3 and Compose ship their own consumer
# rules; the app itself uses no reflection or name-based serialization
# (JSON is built/parsed manually with org.json), so nothing else is kept.
