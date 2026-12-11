package ai.quenderin.app

import ai.quenderin.core.DownloadCancelledException
import ai.quenderin.app.voice.speechCatalog
import ai.quenderin.core.DownloadPolicy
import ai.quenderin.core.ModelDownloadProgress
import ai.quenderin.core.SpeechModelDownloader
import ai.quenderin.core.VoiceSpeechModels
import ai.quenderin.core.DownloadStore
import ai.quenderin.core.JvmFileSink
import ai.quenderin.core.JvmHttpRangeClient
import ai.quenderin.core.AndroidModelSelector
import ai.quenderin.core.ModelRuntimeSupport
import ai.quenderin.core.ModelCatalog
import ai.quenderin.core.ModelDownloadEngine
import ai.quenderin.core.ModelArtifacts
import ai.quenderin.core.DiskSpace
import ai.quenderin.core.PersistedDownload
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.pm.ServiceInfo
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Background, survives-app-death model download — the Android twin of iOS
 * `BackgroundModelDownloader` (a background `URLSession`). WorkManager persists the request
 * across process death and re-runs [doWork], and the pure-core [ModelDownloadEngine] resumes
 * **byte-exact** from the half-written `.part` file. All transfer logic lives in
 * `:quenderin-core` (kotlinc-verified); this worker is only the thin SDK shell — the
 * foreground notification + WorkManager plumbing.
 *
 * REQUIRES the Android SDK + AGP to build (androidx.work). It is intentionally NOT part of
 * the headless `kotlinc` check that proves `:quenderin-core`. See `android/INTEGRATION.md`.
 */
class ModelDownloadWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val modelId = inputData.getString(KEY_MODEL_ID)
            ?: return@withContext Result.failure(errorData("missing model id"))
        if (inputData.getBoolean(KEY_SPEECH, false)) return@withContext downloadSpeech(modelId)
        val model = ModelCatalog.entry(modelId)
            ?: return@withContext Result.failure(errorData("unknown model id: $modelId"))
        try { ModelArtifacts.validate(model) } catch (t: IllegalArgumentException) {
            return@withContext Result.failure(errorData(t.message ?: "Invalid model artifacts"))
        }

        if (!ModelRuntimeSupport.supports(model)) {
            return@withContext Result.failure(errorData(ModelRuntimeSupport.unavailableMessage(model)))
        }
        if (ModelRuntimeSupport.requiresMemoryGate(model)) {
            val fitness = AndroidModelSelector.fitness(model, applicationContext.probeDeviceProfile())
            if (!fitness.canLoad) return@withContext Result.failure(errorData(fitness.message))
        }
        val modelsDir = applicationContext.filesDir.resolve("models").absolutePath
        val verifyOnly = inputData.getBoolean(KEY_VERIFY_ONLY, false)
        if (isStopped) return@withContext Result.retry()
        // Verification can read hundreds of GB: establish its cancellable foreground job first.
        setForeground(foregroundInfo(0.0, model.label, if (model.artifacts.isNotEmpty())
            applicationContext.getString(R.string.download_verification_progress, 0, model.artifacts.size) else null))
        val remaining = ModelArtifacts.estimatedRemainingDownloadBytes(model, modelsDir)
        if (!verifyOnly && remaining > 0L) {
            val storage = DiskSpace.check(model, applicationContext.filesDir.usableSpace,
                remainingDownloadBytes = remaining)
            if (!storage.hasRoom) return@withContext Result.failure(errorData(storage.message))
        }

        // DownloadStore's own doc comment promises progress "survives the app being suspended or
        // killed" via a persisted snapshot restored through the constructor (the iOS twin is a
        // file-backed actor) — load that snapshot here and wire onChange to write it back out, so a
        // relaunch's WorkInfo/DownloadStore query actually sees mid-flight state instead of an
        // always-empty table.
        val storeFile = File(applicationContext.filesDir, "download_store.txt")
        val store = DownloadStore(initial = loadSnapshot(storeFile))
        store.onChange = { saveSnapshot(storeFile, it) }

        val engine = ModelDownloadEngine(
            http = JvmHttpRangeClient(),
            sink = JvmFileSink(),
            store = store,
            destinationDir = modelsDir,
            // WorkManager flips isStopped on cancel / constraint loss → abort the chunk loop
            // cooperatively instead of streaming a multi-GB file to /dev/null.
            isCancelled = { isStopped },
            allowNetwork = !verifyOnly,
            onVerificationProgress = { checked, total ->
                setProgressAsync(workDataOf(KEY_PROGRESS to 0.0, KEY_STAGE to "verifying", KEY_VERIFIED_FILES to checked))
                val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.notify(NOTIFICATION_ID, buildNotification(0.0, model.label,
                    applicationContext.getString(R.string.download_verification_progress, checked, total)))
            },
        )

        try {
            val path = engine.download(model) { fraction ->
                // Publish progress for any WorkInfo observer; also refresh the notification.
                setProgressAsync(workDataOf(KEY_PROGRESS to fraction))
                notify(fraction, model.label)
            }
            Result.success(workDataOf(KEY_PATH to path))
        } catch (t: DownloadCancelledException) {
            // Cooperative stop — WorkManager flipped isStopped (constraint loss like Wi-Fi off, or an
            // explicit cancel). The engine kept the `.part` + a PAUSED row, so ask WorkManager to RETRY:
            // it re-runs (and the engine resumes from the existing bytes) once constraints return.
            // Result.failure() here would be TERMINAL — the download would never auto-resume. (If the
            // work was explicitly cancelled, WorkManager ignores this Result anyway.)
            Result.retry()
        } catch (t: Throwable) {
            Result.failure(errorData(t.message ?: "download failed"))
        }
    }

    private suspend fun downloadSpeech(modelId: String): Result {
        val context = applicationContext
        return try {
            val model = VoiceSpeechModels.recommended(speechCatalog(context), "en")
            if (model == null || model.id != modelId) return Result.failure(errorData(context.getString(R.string.voice_catalog_error)))
            if (isStopped) return Result.retry()
            setForeground(foregroundInfo(0.0, model.label, notificationId = SPEECH_NOTIFICATION_ID))
            val downloader = SpeechModelDownloader(VoiceSpeechModels.directory(context.filesDir))
            val path = downloader.install(model, DownloadPolicy.WIFI_ONLY, { currentNetworkStatus(context) },
                isStopped = { isStopped }) { progress ->
                val verifying = progress is ModelDownloadProgress.Verifying
                val fraction = (progress as? ModelDownloadProgress.Downloading)?.fraction ?: 1.0
                setProgressAsync(workDataOf(KEY_PROGRESS to fraction, KEY_STAGE to if (verifying) "verifying" else "downloading"))
                val message = if (verifying) context.getString(R.string.voice_verifying) else null
                val manager = context.getSystemService(NotificationManager::class.java)
                manager.notify(SPEECH_NOTIFICATION_ID, buildNotification(fraction, model.label, message))
            }
            Result.success(workDataOf(KEY_PATH to path.absolutePath))
        } catch (_: DownloadCancelledException) {
            Result.retry()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(errorData(error.localizedMessage ?: context.getString(R.string.voice_download_failed)))
        }
    }

    private fun foregroundInfo(fraction: Double, label: String, verificationText: String? = null,
                               notificationId: Int = NOTIFICATION_ID): ForegroundInfo {
        val notification = buildNotification(fraction, label, verificationText)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ForegroundInfo(notificationId, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(notificationId, notification)
        }
    }

    private fun notify(fraction: Double, label: String) {
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(fraction, label))
    }

    private fun buildNotification(fraction: Double, label: String, verificationText: String? = null): android.app.Notification {
        ensureChannel()
        val pct = (fraction * 100).toInt().coerceIn(0, 100)
        return NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setContentTitle(if (verificationText != null) applicationContext.getString(R.string.download_verification_title, label)
                else applicationContext.getString(R.string.voice_downloading_model, label))
            .setContentText(verificationText ?: "$pct%")
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setOngoing(true)
            .setProgress(100, pct, verificationText != null || fraction <= 0.0)
            .build()
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Model downloads", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun errorData(message: String) = workDataOf(KEY_ERROR to message)

    /**
     * Restore [DownloadStore]'s snapshot from disk (tab-delimited, one record per line — no JSON
     * dependency in this module). A missing/corrupt file just means "nothing to resume", not a
     * crash, since the on-disk `.part` file remains the source of truth for actual bytes.
     */
    private fun loadSnapshot(file: File): List<PersistedDownload> {
        if (!file.isFile) return emptyList()
        return file.readLines().mapNotNull { line ->
            val f = line.split('\t')
            if (f.size != 7) return@mapNotNull null
            runCatching {
                PersistedDownload(
                    modelId = f[0],
                    fileName = f[1],
                    urlString = f[2],
                    destinationPath = f[3],
                    bytesDownloaded = f[4].toLong(),
                    totalBytes = f[5].toLong(),
                    state = PersistedDownload.State.valueOf(f[6]),
                )
            }.getOrNull()
        }
    }

    /** Write [DownloadStore]'s snapshot back out — called from [DownloadStore.onChange]. */
    private fun saveSnapshot(file: File, records: List<PersistedDownload>) {
        val text = records.joinToString("\n") { r ->
            listOf(r.modelId, r.fileName, r.urlString, r.destinationPath, r.bytesDownloaded, r.totalBytes, r.state.name)
                .joinToString("\t")
        }
        file.parentFile?.mkdirs()
        file.writeText(text)
    }

    companion object {
        const val KEY_MODEL_ID = "model_id"
        const val KEY_SPEECH = "speech"
        const val KEY_VERIFY_ONLY = "verify_only"
        const val KEY_STAGE = "stage"
        const val KEY_VERIFIED_FILES = "verified_files"
        const val KEY_PROGRESS = "progress"
        const val KEY_PATH = "path"
        const val KEY_ERROR = "error"
        private const val CHANNEL_ID = "model_downloads"
        private const val SPEECH_NOTIFICATION_ID = 0x6465
        private const val NOTIFICATION_ID = 0x6464
    }
}
