package dev.gyro.core.data.repository

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.StatFs
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.gyro.core.common.dispatcher.Dispatcher
import dev.gyro.core.common.dispatcher.GyroDispatchers
import dev.gyro.core.common.time.GyroClock
import dev.gyro.core.model.DiagnosticEnvironment
import dev.gyro.core.model.DiagnosticReport
import dev.gyro.core.model.LogRedactor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultDiagnosticLogRepository internal constructor(
    private val ioDispatcher: CoroutineDispatcher,
    private val settingsRepository: SettingsRepository,
    private val mpvConfigRepository: MpvConfigRepository,
    private val engineCoreInfoProvider: EngineCoreInfoProvider,
    private val engineLogProvider: EngineLogProvider,
    private val crashLogStore: CrashLogStore,
    private val clock: GyroClock,
    private val diagnosticsCacheDirProvider: () -> File,
    private val openExportStream: (Uri) -> OutputStream?,
    private val availableBytesProvider: () -> Long = { -1L },
    private val historicalExitProvider: (afterTimestampMs: Long) -> String = { "" },
) : DiagnosticLogRepository {

    @Inject
    constructor(
        @ApplicationContext context: Context,
        @Dispatcher(GyroDispatchers.IO) ioDispatcher: CoroutineDispatcher,
        settingsRepository: SettingsRepository,
        mpvConfigRepository: MpvConfigRepository,
        engineCoreInfoProvider: EngineCoreInfoProvider,
        engineLogProvider: EngineLogProvider,
        crashLogStore: CrashLogStore,
        clock: GyroClock,
    ) : this(
        ioDispatcher = ioDispatcher,
        settingsRepository = settingsRepository,
        mpvConfigRepository = mpvConfigRepository,
        engineCoreInfoProvider = engineCoreInfoProvider,
        engineLogProvider = engineLogProvider,
        crashLogStore = crashLogStore,
        clock = clock,
        diagnosticsCacheDirProvider = { File(context.cacheDir, DIAGNOSTICS_CACHE_DIR) },
        openExportStream = { uri -> context.contentResolver.openOutputStream(uri, "wt") },
        availableBytesProvider = {
            runCatching { StatFs(context.filesDir.path).availableBytes }.getOrDefault(-1L)
        },
        historicalExitProvider = { afterMs ->
            ProcessExitReasonReader.readLatestAbnormalExit(context, afterMs)
        },
    )

    companion object {
        private const val DIAGNOSTICS_CACHE_DIR = "diagnostics"
        private const val MAX_CACHED_SHARE_FILES = 5
        private const val LOGCAT_TAIL_LINES = 300
    }

    override val verboseLogging: Flow<Boolean> =
        settingsRepository.settings
            .map { it.verboseLogging }
            .distinctUntilChanged()
            .flowOn(ioDispatcher)

    override suspend fun collectReport(includeSystemLogcat: Boolean): DiagnosticReport =
        withContext(ioDispatcher) {
            val nowMs = clock.nowEpochMs()
            val settings = settingsRepository.settings.first()
            val mpvConfigText = runCatching { mpvConfigRepository.loadConfig() }.getOrNull()
            val coreInfo = engineCoreInfoProvider.engineCoreInfo.value

            val sanitizedConf = mpvConfigText
                ?.let { sanitizeMpvConfig(it) }
                .orEmpty()

            val env = DiagnosticEnvironment(
                appVersionName = engineCoreInfoProvider.appVersionName,
                androidRelease = Build.VERSION.RELEASE.orEmpty(),
                sdkInt = Build.VERSION.SDK_INT,
                deviceLabel = buildDeviceLabel(),
                abi = Build.SUPPORTED_ABIS?.firstOrNull().orEmpty(),
                mpvVersion = coreInfo.mpvVersion,
                configuredBackend = settings.renderBackendMode,
                activeBackend = coreInfo.activeRenderBackend,
                hwdecMode = settings.defaultHwdecMode,
                gpuRenderer = LogRedactor.redact(engineLogProvider.getGpuRendererName()),
                lastMediaSummary = LogRedactor.redact(engineLogProvider.getLastMediaSummary()),
                sanitizedMpvConfSummary = sanitizedConf,
                availableStorageBytes = availableBytesProvider(),
            )

            val rawEngineLogs = engineLogProvider.getDiagnosticLogs()
            val rawSystemLogs = if (includeSystemLogcat) readCurrentProcessLogcat() else ""
            val javaCrashLog = crashLogStore.readLastCrash()
            val exitReasonLog = historicalExitProvider(crashLogStore.readLastExitClearedMs())
            val lastCrashLog = listOf(javaCrashLog, exitReasonLog)
                .filter { it.isNotBlank() }
                .joinToString("\n\n")

            DiagnosticReport(
                generatedAtIso = formatIsoUtc(nowMs),
                environment = env,
                lastCrashLog = lastCrashLog,
                engineLogs = LogRedactor.redact(rawEngineLogs),
                systemLogs = LogRedactor.redact(rawSystemLogs),
            )
        }

    override suspend fun exportReportToUri(uri: Uri, report: DiagnosticReport): Long =
        withContext(ioDispatcher) {
            val stream = openExportStream(uri)
                ?: throw IOException("Unable to open output stream for $uri")
            val payload = report.toExportText().toByteArray(Charsets.UTF_8)
            stream.use { output ->
                output.write(payload)
                output.flush()
            }
            payload.size.toLong()
        }

    override suspend fun prepareShareableLogFile(report: DiagnosticReport): File =
        withContext(ioDispatcher) {
            val dir = diagnosticsCacheDirProvider().apply { mkdirs() }
            pruneOldShareFiles(dir)
            val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date(clock.nowEpochMs()))
            val file = File(dir, "gyro-diagnostics-$stamp.txt")
            file.writeText(report.toExportText(), Charsets.UTF_8)
            file
        }

    override suspend fun setVerboseLogging(enabled: Boolean) {
        settingsRepository.setVerboseLogging(enabled)
        engineLogProvider.setVerboseLogging(enabled)
    }

    override fun clearLogs() {
        engineLogProvider.clearDiagnosticLogs()
        crashLogStore.clear()
        crashLogStore.markExitCleared(clock.nowEpochMs())
        runCatching {
            diagnosticsCacheDirProvider().listFiles()?.forEach { file ->
                if (file.isFile) runCatching { file.delete() }
            }
        }
    }

    private fun sanitizeMpvConfig(rawText: String): String {
        val raw = rawText.trim()
        if (raw.isEmpty()) return ""
        return LogRedactor.redact(raw)
    }

    private fun buildDeviceLabel(): String {
        val manufacturer = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        if (manufacturer.isEmpty()) return model
        if (model.startsWith(manufacturer, ignoreCase = true)) return model
        return "$manufacturer $model"
    }

    private fun readCurrentProcessLogcat(): String = runCatching {
        val pid = Process.myPid()
        val process = ProcessBuilder(
            "logcat",
            "-d",
            "-v",
            "time",
            "-t",
            LOGCAT_TAIL_LINES.toString(),
            "--pid=$pid",
        ).redirectErrorStream(true).start()
        try {
            process.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                reader.readText()
            }.trimEnd()
        } finally {
            process.destroy()
        }
    }.getOrDefault("")

    private fun pruneOldShareFiles(dir: File) {
        val files = dir.listFiles()?.filter { it.isFile }?.sortedByDescending { it.lastModified() }
            ?: return
        files.drop(MAX_CACHED_SHARE_FILES - 1).forEach { runCatching { it.delete() } }
    }

    private fun formatIsoUtc(epochMs: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date(epochMs))
    }
}
