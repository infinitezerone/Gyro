package dev.gyro.player.service

import dev.gyro.core.model.DownloadStatus
import dev.gyro.core.model.DownloadTask
import dev.gyro.core.model.OnDeviceAsrModelCatalog
import dev.gyro.core.model.OnDeviceAsrModelId
import dev.gyro.core.model.OnDeviceModelInstallState
import dev.gyro.core.model.OnDeviceTranslationModelCatalog
import dev.gyro.core.model.OnDeviceTranslationModelId

internal const val MODEL_KIND_ASR = "asr"
internal const val MODEL_KIND_TRANSLATION = "translation"

internal fun modelInstallProgressPercent(state: OnDeviceModelInstallState): Int? = when (state) {
    is OnDeviceModelInstallState.Downloading ->
        if (state.totalBytes > 0L) (state.progress * 100f).toInt().coerceIn(0, 100) else null
    is OnDeviceModelInstallState.Extracting ->
        if (state.totalBytes > 0L) ((state.readBytes * 100L) / state.totalBytes).toInt().coerceIn(0, 100) else null
    else -> null
}

/** Lightweight notification projection for an AI subtitle model download/extract entry. */
internal data class ModelDownloadNotificationItem(
    val key: String,
    val title: String,
    val kind: String,
    val idName: String,
    val state: OnDeviceModelInstallState,
) {
    val isInFlight: Boolean
        get() = state is OnDeviceModelInstallState.Downloading ||
            state is OnDeviceModelInstallState.Extracting

    val isExtracting: Boolean
        get() = state is OnDeviceModelInstallState.Extracting
}

internal fun collectModelNotificationItems(
    asrStates: Map<OnDeviceAsrModelId, OnDeviceModelInstallState>,
    translationStates: Map<OnDeviceTranslationModelId, OnDeviceModelInstallState>,
): List<ModelDownloadNotificationItem> {
    val items = ArrayList<ModelDownloadNotificationItem>(asrStates.size + translationStates.size)
    for ((id, state) in asrStates) {
        items += ModelDownloadNotificationItem(
            key = "$MODEL_KIND_ASR:${id.name}",
            title = OnDeviceAsrModelCatalog.specFor(id).displayName,
            kind = MODEL_KIND_ASR,
            idName = id.name,
            state = state,
        )
    }
    for ((id, state) in translationStates) {
        items += ModelDownloadNotificationItem(
            key = "$MODEL_KIND_TRANSLATION:${id.name}",
            title = OnDeviceTranslationModelCatalog.specFor(id).displayName,
            kind = MODEL_KIND_TRANSLATION,
            idName = id.name,
            state = state,
        )
    }
    return items
}

/** Summary snapshot for active download notification rendering. */
internal data class ActiveDownloadNotificationSummary(
    val activeTasks: List<DownloadTask>,
    val downloadingCount: Int,
    val queuedCount: Int,
    val progressPercent: Int?,
    val bytesPerSecond: Long,
    val etaSeconds: Long?,
    val activeModels: List<ModelDownloadNotificationItem> = emptyList(),
) {
    val totalActiveCount: Int get() = activeTasks.size + activeModels.size
    val totalInFlightCount: Int get() = downloadingCount + activeModels.size
}

/** Newly completed or failed task events accumulated during one runner session. */
internal data class DownloadResultSummary(
    val completedCount: Int,
    val lastCompletedName: String?,
    val failedCount: Int,
    val lastFailedName: String?,
    val lastFailedError: String?,
) {
    val hasNewCompleted: Boolean get() = completedCount > 0
    val hasNewFailed: Boolean get() = failedCount > 0
}

/**
 * Tracks multi-task progress speed/ETA and terminal status transitions for download notifications.
 *
 * The first snapshot after [reset] seeds known statuses so historical COMPLETED/FAILED rows in
 * the database never fire duplicate notifications when a new job or service starts.
 */
internal class DownloadNotificationTracker(
    private val nanoTimeProvider: () -> Long = { System.nanoTime() },
) {
    private var initialized = false
    private val lastStatusById = HashMap<String, DownloadStatus>()
    private val speedSamples = HashMap<String, SpeedSample>()

    private var completedCount = 0
    private var lastCompletedName: String? = null
    private var failedCount = 0
    private var lastFailedName: String? = null
    private var lastFailedError: String? = null

    private var modelsInitialized = false
    private val lastModelStateByKey = HashMap<String, ModelPhase>()
    private var modelCompletedCount = 0
    private var lastModelCompletedName: String? = null
    private var modelFailedCount = 0
    private var lastModelFailedName: String? = null
    private var lastModelFailedError: String? = null

    fun reset() {
        initialized = false
        lastStatusById.clear()
        speedSamples.clear()
        completedCount = 0
        lastCompletedName = null
        failedCount = 0
        lastFailedName = null
        lastFailedError = null
        modelsInitialized = false
        lastModelStateByKey.clear()
        modelCompletedCount = 0
        lastModelCompletedName = null
        modelFailedCount = 0
        lastModelFailedName = null
        lastModelFailedError = null
    }

    /** Records a model snapshot and returns newly emitted terminal transitions (if any). */
    fun onModelsUpdated(items: List<ModelDownloadNotificationItem>): DownloadResultSummary {
        var newCompleted = false
        var newFailed = false
        if (!modelsInitialized) {
            for (item in items) {
                lastModelStateByKey[item.key] = item.state.toPhase()
            }
            modelsInitialized = true
            return DownloadResultSummary(0, null, 0, null, null)
        }
        for (item in items) {
            val prev = lastModelStateByKey[item.key]
            val current = item.state.toPhase()
            if (prev == ModelPhase.IN_FLIGHT && current == ModelPhase.INSTALLED) {
                modelCompletedCount++
                lastModelCompletedName = item.title
                newCompleted = true
            } else if (prev == ModelPhase.IN_FLIGHT && current == ModelPhase.FAILED) {
                modelFailedCount++
                lastModelFailedName = item.title
                lastModelFailedError = (item.state as? OnDeviceModelInstallState.Failed)
                    ?.reason?.takeIf { it.isNotBlank() }
                newFailed = true
            }
            lastModelStateByKey[item.key] = current
        }
        return DownloadResultSummary(
            completedCount = if (newCompleted) modelCompletedCount else 0,
            lastCompletedName = if (newCompleted) lastModelCompletedName else null,
            failedCount = if (newFailed) modelFailedCount else 0,
            lastFailedName = if (newFailed) lastModelFailedName else null,
            lastFailedError = if (newFailed) lastModelFailedError else null,
        )
    }

    /** Records a task snapshot and returns newly emitted terminal transitions (if any). */
    fun onTasksUpdated(tasks: List<DownloadTask>): DownloadResultSummary {
        var newCompleted = false
        var newFailed = false
        if (!initialized) {
            for (task in tasks) {
                lastStatusById[task.id] = task.status
            }
            initialized = true
            return DownloadResultSummary(0, null, 0, null, null)
        }
        val currentIds = HashSet<String>(tasks.size)
        for (task in tasks) {
            currentIds += task.id
            val previous = lastStatusById[task.id]
            val wasInFlight = previous == null ||
                previous == DownloadStatus.QUEUED ||
                previous == DownloadStatus.DOWNLOADING
            if (wasInFlight && task.status == DownloadStatus.COMPLETED) {
                completedCount++
                lastCompletedName = task.fileName
                newCompleted = true
            } else if (wasInFlight && task.status == DownloadStatus.FAILED) {
                failedCount++
                lastFailedName = task.fileName
                lastFailedError = task.errorMessage?.takeIf { it.isNotBlank() }
                newFailed = true
            }
            lastStatusById[task.id] = task.status
        }
        lastStatusById.keys.retainAll(currentIds)
        return DownloadResultSummary(
            completedCount = if (newCompleted) completedCount else 0,
            lastCompletedName = if (newCompleted) lastCompletedName else null,
            failedCount = if (newFailed) failedCount else 0,
            lastFailedName = if (newFailed) lastFailedName else null,
            lastFailedError = if (newFailed) lastFailedError else null,
        )
    }

    /** Computes aggregate progress, speed, and ETA across active video and AI model tasks. */
    fun summarizeActive(
        tasks: List<DownloadTask>,
        models: List<ModelDownloadNotificationItem> = emptyList(),
    ): ActiveDownloadNotificationSummary {
        val videoSummary = summarizeVideoTasks(tasks)
        val modelSummary = summarizeModels(models)
        if (modelSummary.activeModels.isEmpty()) return videoSummary
        val totalSpeed = videoSummary.bytesPerSecond + modelSummary.speedBytes
        return videoSummary.copy(
            progressPercent = combinedProgressPercent(videoSummary, modelSummary.progressPercents),
            bytesPerSecond = totalSpeed,
            etaSeconds = combinedEtaSeconds(videoSummary, modelSummary, totalSpeed),
            activeModels = modelSummary.activeModels,
        )
    }

    private fun summarizeModels(models: List<ModelDownloadNotificationItem>): ModelSummary {
        val activeModels = models.filter { it.isInFlight }
        val downloading = activeModels.mapNotNull { it.state as? OnDeviceModelInstallState.Downloading }
        return ModelSummary(
            activeModels = activeModels,
            speedBytes = downloading.sumOf { it.bytesPerSecond.coerceAtLeast(0L) },
            progressPercents = activeModels.mapNotNull { modelInstallProgressPercent(it.state) },
            remainingBytes = downloading
                .filter { it.totalBytes > 0L }
                .sumOf { (it.totalBytes - it.downloadedBytes).coerceAtLeast(0L) },
            allKnownTotal = activeModels.none { it.isExtracting } &&
                downloading.all { it.totalBytes > 0L },
        )
    }

    private fun combinedProgressPercent(
        videoSummary: ActiveDownloadNotificationSummary,
        modelPercents: List<Int>,
    ): Int? {
        val values = ArrayList<Int>()
        videoSummary.progressPercent?.let { pct ->
            repeat(videoSummary.downloadingCount.coerceAtLeast(1)) { values += pct }
        }
        values += modelPercents
        return if (values.isNotEmpty()) values.average().toInt().coerceIn(0, 100) else null
    }

    private fun combinedEtaSeconds(
        videoSummary: ActiveDownloadNotificationSummary,
        modelSummary: ModelSummary,
        totalSpeed: Long,
    ): Long? {
        val downloadingVideo = videoSummary.activeTasks.filter { it.status == DownloadStatus.DOWNLOADING }
        val videoKnown = downloadingVideo.all { it.totalBytes > 0L }
        if (!videoKnown || !modelSummary.allKnownTotal || totalSpeed <= 0L) return null
        val remainingVideo = downloadingVideo
            .filter { it.totalBytes > 0L }
            .sumOf { (it.totalBytes - it.downloadedBytes).coerceAtLeast(0L) }
        return (remainingVideo + modelSummary.remainingBytes) / totalSpeed
    }

    private data class ModelSummary(
        val activeModels: List<ModelDownloadNotificationItem>,
        val speedBytes: Long,
        val progressPercents: List<Int>,
        val remainingBytes: Long,
        val allKnownTotal: Boolean,
    )

    private fun summarizeVideoTasks(tasks: List<DownloadTask>): ActiveDownloadNotificationSummary {
        val active = tasks.filter {
            it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED
        }
        val downloading = active.filter { it.status == DownloadStatus.DOWNLOADING }
        val queuedCount = active.size - downloading.size
        val now = nanoTimeProvider()
        val liveIds = HashSet<String>(downloading.size)
        var totalSpeed = 0L
        var totalRemainingForEta = 0L
        var allDownloadingKnowTotal = downloading.isNotEmpty()

        for (task in downloading) {
            liveIds += task.id
            if (task.totalBytes <= 0L) {
                allDownloadingKnowTotal = false
            } else {
                totalRemainingForEta += (task.totalBytes - task.downloadedBytes).coerceAtLeast(0L)
            }
            val sample = speedSamples[task.id]
            if (sample == null) {
                speedSamples[task.id] = SpeedSample(task.downloadedBytes, now, 0L)
                continue
            }
            val elapsedNanos = now - sample.nanos
            if (elapsedNanos < MIN_SAMPLE_NANOS) {
                totalSpeed += sample.lastBytesPerSec
                continue
            }
            val speed = if (elapsedNanos > MAX_SAMPLE_NANOS) {
                0L
            } else {
                val delta = (task.downloadedBytes - sample.bytes).coerceAtLeast(0L)
                val instant = (delta * 1_000_000_000.0 / elapsedNanos).toLong()
                if (sample.lastBytesPerSec > 0L && instant > 0L) {
                    (sample.lastBytesPerSec * 0.6 + instant * 0.4).toLong()
                } else {
                    instant
                }
            }
            speedSamples[task.id] = SpeedSample(task.downloadedBytes, now, speed)
            totalSpeed += speed
        }
        speedSamples.keys.retainAll(liveIds)

        val progressPercent = computeAggregatePercent(downloading)
        val etaSeconds = if (allDownloadingKnowTotal && totalSpeed > 0L) {
            totalRemainingForEta / totalSpeed
        } else {
            null
        }
        return ActiveDownloadNotificationSummary(
            activeTasks = active,
            downloadingCount = downloading.size,
            queuedCount = queuedCount,
            progressPercent = progressPercent,
            bytesPerSecond = totalSpeed,
            etaSeconds = etaSeconds,
        )
    }

    private fun computeAggregatePercent(downloading: List<DownloadTask>): Int? {
        if (downloading.isEmpty()) return null
        val known = downloading.filter { it.totalBytes > 0L }
        if (known.isEmpty()) return null
        return if (known.size == downloading.size) {
            val total = known.sumOf { it.totalBytes }
            val done = known.sumOf { it.downloadedBytes.coerceIn(0L, it.totalBytes) }
            if (total > 0L) ((done * 100L) / total).toInt().coerceIn(0, 100) else null
        } else {
            val avg = known.map { it.progressFraction ?: 0f }.average()
            (avg * 100.0).toInt().coerceIn(0, 100)
        }
    }

    private fun OnDeviceModelInstallState.toPhase(): ModelPhase = when (this) {
        is OnDeviceModelInstallState.Downloading,
        is OnDeviceModelInstallState.Extracting,
        -> ModelPhase.IN_FLIGHT
        is OnDeviceModelInstallState.Installed -> ModelPhase.INSTALLED
        is OnDeviceModelInstallState.Failed -> ModelPhase.FAILED
        OnDeviceModelInstallState.NotInstalled -> ModelPhase.IDLE
    }

    private enum class ModelPhase {
        IDLE,
        IN_FLIGHT,
        INSTALLED,
        FAILED,
    }

    private data class SpeedSample(
        val bytes: Long,
        val nanos: Long,
        val lastBytesPerSec: Long,
    )

    private companion object {
        const val MIN_SAMPLE_NANOS = 400_000_000L
        const val MAX_SAMPLE_NANOS = 10_000_000_000L
    }
}
