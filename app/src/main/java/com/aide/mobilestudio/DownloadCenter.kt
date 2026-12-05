package com.aide.mobilestudio

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.mutableStateOf
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.max

/**
 * Central state shared by every on-device tool downloader (JDK, Gradle, NDK,
 * CMake, LLVM) and the MobileStudio Downloader window rendered by
 *
 * Downloads used to spam the build log with hundreds of "Downloaded 4MB /
 * 1962MB" lines. They now publish one live task here instead: the UI shows the
 * file, size, progress, percentage and transfer speed, and asks for
 * confirmation before the first byte is fetched.
 *
 * [confirm] blocks the calling provisioning thread until the user presses
 * Yes/No. When the Studio UI is not attached (for example a headless build
 * started from another activity) it approves automatically so legacy flows
 * keep working exactly as before.
 */
object DownloadCenter {

    enum class Status { CONFIRM, DOWNLOADING, DONE, FAILED, CANCELLED }

    data class Task(
        val label: String,
        val url: String,
        val downloadPath: String,
        val fileName: String,
        val totalBytes: Long,
        val status: Status,
        val downloadedBytes: Long = 0L,
        val speedBytesPerSec: Long = 0L,
        /** 이동평균 속도 기반 남은 시간(초). null = 산출 불가(속도 0 등). 1초 스로틀로만 갱신. */
        val etaSeconds: Long? = null,
        val message: String = "",
        /** Latest fine-grained detail, e.g. the file currently being extracted. */
        val stageDetail: String = "",
        /** Rolling log of extraction / verification steps (most recent last). */
        val detailLog: List<String> = emptyList(),
        /** When non-null, the CONFIRM dialog shows checkboxes for these JDK versions. */
        val jdkVersionChoices: List<String>? = null,
        /** Versions the user selected via checkboxes (populated when jdkVersionChoices != null). */
        val selectedJdkVersions: List<String> = emptyList()
    ) {
        val percent: Int
            get() = if (totalBytes > 0) {
                ((downloadedBytes.coerceIn(0L, totalBytes) * 100L) / totalBytes).toInt()
            } else 0
    }

    val state = mutableStateOf<Task?>(null)

    @Volatile
    var uiAttached: Boolean = false
        private set

    private val main = Handler(Looper.getMainLooper())
    private val speedLock = Any()
    private var confirmLatch: CountDownLatch? = null
    @Volatile private var approved = false
    @Volatile private var cancelRequested = false

    private var lastProgressBytes = 0L
    private var lastProgressAt = 0L
    private var lastSpeedBytesPerSec = 0L
    private var lastUiPostAt = 0L
    // 표시 안정화: 속도는 이동평균(EMA)으로 0.5초마다, ETA는 1초마다만 갱신.
    private var emaSpeedBytesPerSec = 0.0
    private var lastSpeedPostAt = 0L
    private var lastEtaPostAt = 0L
    private var lastPostedEtaSeconds: Long? = null

    fun attach() {
        uiAttached = true
    }

    fun detach() {
        uiAttached = false
    }

    /** Returns the asset size without downloading the body, or 0 if unknown. */
    fun probeContentLength(urlStr: String): Long {
        // HEAD is cheapest; some release hosts ignore HEAD, so fall back to a
        // one-byte range request and read the total from Content-Range.
        val byHead = runCatching { headLength(urlStr) }.getOrDefault(0L)
        if (byHead > 0) return byHead
        return runCatching { rangeLength(urlStr) }.getOrDefault(0L)
    }

    private fun open(urlStr: String): HttpURLConnection =
        (URL(urlStr).openConnection() as HttpURLConnection).apply {
            // advanced_timeout (Settings → Advanced): network timeouts in
            // seconds, applied to every download connection.
            val seconds = com.aide.mobilestudio.EditorSettings.advancedTimeoutSec()
            connectTimeout = seconds * 1_000
            readTimeout = seconds * 1_000
            instanceFollowRedirects = true
        }

    private fun headLength(urlStr: String): Long {
        val conn = open(urlStr)
        return try {
            conn.requestMethod = "HEAD"
            conn.connect()
            conn.contentLengthLong
        } finally {
            conn.disconnect()
        }
    }

    private fun rangeLength(urlStr: String): Long {
        val conn = open(urlStr)
        return try {
            conn.setRequestProperty("Range", "bytes=0-0")
            conn.connect()
            val header = conn.getHeaderField("Content-Range")
            header?.substringAfterLast('/')?.trim()?.toLongOrNull() ?: 0L
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Shows the "Download? Yes / No" prompt and blocks until answered.
     * Returns true when the download may start.
     *
     * When [jdkVersionChoices] is non-null, the CONFIRM dialog shows checkboxes
     * for each JDK version so the user can select one or more to install.
     */
    fun confirm(
        label: String,
        url: String,
        downloadPath: String,
        fileName: String,
        totalBytes: Long,
        jdkVersionChoices: List<String>? = null
    ): Boolean {
        cancelRequested = false
        if (!uiAttached) return true

        approved = false
        val latch = CountDownLatch(1)
        confirmLatch = latch
        resetSpeed()
        main.post {
            state.value = Task(
                label = label,
                url = url,
                downloadPath = downloadPath,
                fileName = fileName,
                totalBytes = totalBytes,
                status = Status.CONFIRM,
                jdkVersionChoices = jdkVersionChoices
            )
        }

        val answered = try {
            latch.await(10, TimeUnit.MINUTES)
        } catch (_: InterruptedException) {
            false
        }
        confirmLatch = null
        if (!answered) {
            // The activity went away while the prompt was open. Never leave a
            // build blocked forever: behave like the headless fallback.
            approved = true
        }
        return approved
    }

    fun approve() {
        approve(emptyList())
    }

    /** Approve with the JDK versions the user selected via checkboxes. */
    fun approve(selectedJdkVersions: List<String>) {
        approved = true
        resetSpeed()
        // Update state synchronously so callers reading state.value after
        // confirm() returns see the selected versions immediately.
        state.value = state.value?.copy(
            status = Status.DOWNLOADING,
            selectedJdkVersions = selectedJdkVersions
        )
        main.post {
            // Notify UI of status change
            state.value = state.value?.copy(
                status = Status.DOWNLOADING,
                selectedJdkVersions = selectedJdkVersions
            )
        }
        confirmLatch?.countDown()
    }

    fun decline() {
        approved = false
        main.post {
            state.value = state.value?.copy(
                status = Status.CANCELLED,
                message = "Download declined by user"
            )
        }
        confirmLatch?.countDown()
    }

    /** Cancels both the download and the provisioning run that started it. */
    fun cancel() {
        cancelRequested = true
        approved = false
        main.post {
            state.value = state.value?.copy(
                status = Status.CANCELLED,
                message = "Download cancelled"
            )
        }
        confirmLatch?.countDown()
        BuildCancellation.cancel()
    }

    fun isCancelled(): Boolean = cancelRequested

    /** Marks the start of a download that was auto-approved (no UI attached). */
    fun begin(
        label: String,
        url: String,
        downloadPath: String,
        fileName: String,
        totalBytes: Long
    ) {
        cancelRequested = false
        resetSpeed()
        main.post {
            val current = state.value
            if (current?.status != Status.CANCELLED) {
                state.value = Task(
                    label = label,
                    url = url,
                    downloadPath = downloadPath,
                    fileName = fileName,
                    totalBytes = totalBytes,
                    status = Status.DOWNLOADING
                )
            }
        }
    }

    fun progress(downloaded: Long, total: Long) {
        val now = SystemClock.elapsedRealtime()
        var speed: Long
        var eta: Long? = null
        synchronized(speedLock) {
            when {
                lastProgressAt == 0L -> {
                    lastProgressAt = now
                    lastProgressBytes = downloaded
                    speed = 0L
                }
                now - lastProgressAt >= 300L -> {
                    val delta = downloaded - lastProgressBytes
                    val instant = if (delta >= 0) {
                        delta * 1000.0 / (now - lastProgressAt)
                    } else 0.0
                    // EMA(α=0.3): 순간 속도 노이즈를 평활화 → 표시값 흔들림 제거
                    emaSpeedBytesPerSec = if (emaSpeedBytesPerSec <= 0.0) instant
                        else emaSpeedBytesPerSec * 0.7 + instant * 0.3
                    speed = emaSpeedBytesPerSec.toLong()
                    lastSpeedBytesPerSec = speed
                    lastProgressBytes = downloaded
                    lastProgressAt = now
                }
                else -> speed = lastSpeedBytesPerSec
            }
        }
        val finished = total > 0 && downloaded >= total
        if (finished) {
            eta = 0L
            synchronized(speedLock) { lastPostedEtaSeconds = 0L }
        } else {
            val totalForEta = if (total > 0) total else state.value?.totalBytes ?: 0L
            if (speed > 0 && totalForEta > 0) {
                eta = max(0L, (totalForEta - downloaded.coerceAtLeast(0L)) / speed)
            }
        }
        // 속도 표시: 0.5초 스로틀
        val speedDue = finished || now - lastSpeedPostAt >= 500L
        // ETA 표시: 1초 스로틀 + 값이 변했을 때만
        val etaDue = finished ||
            (eta != null && now - lastEtaPostAt >= 1000L && eta != lastPostedEtaSeconds)
        if (!speedDue && !etaDue) return
        if (speedDue) lastSpeedPostAt = now
        if (etaDue) { lastEtaPostAt = now; lastPostedEtaSeconds = eta }
        main.post {
            val current = state.value ?: return@post
            if (current.status == Status.CANCELLED) return@post
            state.value = current.copy(
                status = Status.DOWNLOADING,
                downloadedBytes = downloaded.coerceAtLeast(0L),
                totalBytes = if (total > 0) total else current.totalBytes,
                speedBytesPerSec = if (speedDue) speed else current.speedBytesPerSec,
                etaSeconds = if (etaDue) eta else current.etaSeconds
            )
        }
    }

    /** Keeps the window open during extraction / verification. */
    fun stage(message: String) {
        main.post {
            val current = state.value ?: return@post
            if (current.status != Status.CANCELLED) {
                state.value = current.copy(message = message, stageDetail = "")
            }
        }
    }

    /** Fine-grained progress line (e.g. "Extracting: lib/armeabi-v7a/libx.so").
     *  Updates both the headline detail and the rolling log shown in the UI. */
    fun stageDetail(detail: String) {
        main.post {
            val current = state.value ?: return@post
            if (current.status == Status.CANCELLED) return@post
            val log = (current.detailLog + detail).takeLast(40)
            state.value = current.copy(stageDetail = detail, detailLog = log)
        }
    }

    fun done(message: String = "Download complete") {
        main.post {
            val current = state.value ?: return@post
            if (current.status == Status.CANCELLED) return@post
            state.value = current.copy(
                status = Status.DONE,
                downloadedBytes = if (current.totalBytes > 0) current.totalBytes else current.downloadedBytes,
                speedBytesPerSec = 0L,
                message = message
            )
        }
    }

    fun fail(message: String) {
        main.post {
            val current = state.value ?: return@post
            if (current.status == Status.CANCELLED) return@post
            state.value = current.copy(
                status = Status.FAILED,
                speedBytesPerSec = 0L,
                message = message
            )
        }
    }

    /** Opens an idle Download Manager window from the Tools menu / shell. */
    fun showIdleWindow() {
        main.post {
            if (state.value == null) {
                state.value = Task(
                    label = "Download Manager",
                    url = "",
                    downloadPath = "",
                    fileName = "",
                    totalBytes = 0L,
                    status = Status.DONE,
                    message = "No active downloads."
                )
            }
        }
    }

    fun dismiss() {
        state.value = null
    }

    // =====================================================================
    // Tool install by name (e.g. "tool install clangd")
    // =====================================================================

    /** Map of installable tool names to their GitHub release asset names. */
    val INSTALLABLE_TOOLS = mapOf(
        "clangd" to "clangd-android-arm64.tar.gz",
        "clang-tidy" to "clang-tidy-android-arm64.tar.gz",
        "clang" to "clang-android-arm64.tar.gz",
        "lld" to "lld-android-arm64.tar.gz",
        "cling" to "cling-android-arm64.tar.gz",
    )

    /**
     * Install a tool by name from the GitHub release.
     * Shows a download confirmation dialog when UI is attached, otherwise
     * auto-approves (headless/legacy flows).
     */
    fun installTool(
        toolName: String,
        context: android.content.Context,
        onResult: (Boolean) -> Unit = {},
    ) {
        val assetName = INSTALLABLE_TOOLS[toolName] ?: run {
            state.value = state.value?.copy(
                status = Status.FAILED,
                message = "Unknown tool: $toolName"
            )
            onResult(false)
            return
        }
        val url = "https://github.com/MobileStudio-AndroidIDE/MobileStudio_AndroidIDE/releases/download/v0.1.0-cling-port/$assetName"
        val targetDir = File(context.filesDir, "toolchain/clang-tools")
        targetDir.mkdirs()
        val archive = File(targetDir, "${toolName}.tar.gz.part")
        val fileName = when (toolName) {
            "clangd" -> "clangd"
            "clang-tidy" -> "clang-tidy"
            "clang" -> "clang"
            "lld" -> "lld"
            "cling" -> "cling"
            else -> toolName
        }

        val totalBytes = probeContentLength(url)
        if (!confirm("Install $toolName", url, targetDir.absolutePath, fileName, totalBytes)) {
            state.value = state.value?.copy(status = Status.CANCELLED, message = "Install cancelled")
            onResult(false)
            return
        }

        begin("Install $toolName", url, targetDir.absolutePath, fileName, totalBytes)

        context.mainExecutor?.execute {
            try {
                ClangToolsDownloader.downloadTool(
                    url,
                    toolName,
                    context,
                    onProgress = { _, _ -> },
                    onLog = { msg ->
                        stage(msg)
                    },
                )
                done("$toolName installed")
                onResult(true)
            } catch (e: Exception) {
                fail(e.message ?: "Install failed")
                onResult(false)
            }
        }
    }

    private fun resetSpeed() {
        synchronized(speedLock) {
            lastProgressBytes = 0L
            lastProgressAt = 0L
            lastSpeedBytesPerSec = 0L
            lastUiPostAt = 0L
            emaSpeedBytesPerSec = 0.0
            lastSpeedPostAt = 0L
            lastEtaPostAt = 0L
            lastPostedEtaSeconds = null
        }
    }
}
