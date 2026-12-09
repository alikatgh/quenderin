package ai.quenderin.app.voice

import ai.quenderin.app.ModelDownloadWorker
import ai.quenderin.app.currentNetworkStatus
import ai.quenderin.core.DownloadException
import ai.quenderin.core.DownloadPolicy
import ai.quenderin.core.SpeechCatalogJSON
import ai.quenderin.core.SpeechModel
import ai.quenderin.core.SpeechModelDownloader
import ai.quenderin.core.VoiceSpeechModels
import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.await
import androidx.work.workDataOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal fun speechCatalog(context: Context) = context.assets.open("speech-model-catalog.json").use { stream ->
    SpeechCatalogJSON.decode(stream.readBytes())
}

internal class SpeechModelDownloads(context: Context) {
    private val context = context.applicationContext
    private val manager = WorkManager.getInstance(this.context)
    val directory = VoiceSpeechModels.directory(this.context.filesDir)
    private val downloader = SpeechModelDownloader(directory)

    val work = manager.getWorkInfosForUniqueWorkFlow(WORK_NAME).map { records ->
        records.firstOrNull { !it.state.isFinished } ?: records.firstOrNull()
    }

    fun retainedBytes(model: SpeechModel): Long = downloader.retainedBytes(model)

    suspend fun start(model: SpeechModel) = commands.withLock {
        DownloadPolicy.WIFI_ONLY.reason(currentNetworkStatus(context))?.let { throw DownloadException(it) }
        val work = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setConstraints(Constraints.Builder()
                .setRequiredNetworkType(NetworkType.UNMETERED)
                .setRequiresStorageNotLow(true)
                .build())
            .setInputData(workDataOf(ModelDownloadWorker.KEY_MODEL_ID to model.id, ModelDownloadWorker.KEY_SPEECH to true))
            .build()
        manager.enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, work).await()
        Unit
    }

    suspend fun pause() = commands.withLock {
        manager.cancelUniqueWork(WORK_NAME).await()
        Unit
    }

    suspend fun cancel(model: SpeechModel) = commands.withLock {
        withContext(NonCancellable) {
            manager.cancelUniqueWork(WORK_NAME).await()
            withContext(Dispatchers.IO) { downloader.discardPartial(model) }
        }
        Unit
    }

    suspend fun remove(model: SpeechModel) = commands.withLock {
        withContext(Dispatchers.IO) { downloader.remove(model) }
        Unit
    }

    companion object {
        private const val WORK_NAME = "download:speech"
        private val commands = Mutex()
    }
}
