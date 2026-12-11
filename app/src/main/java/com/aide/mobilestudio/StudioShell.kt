package com.aide.mobilestudio

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.lifecycleScope
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import com.aide.mobilestudio.analysis.AnalysisEngine
import com.aide.mobilestudio.analysis.Diagnostic
import com.aide.mobilestudio.analysis.DiagnosticSeverity
import com.aide.mobilestudio.analysis.EditorDiagnostics
import com.aide.mobilestudio.ai.ui.AiWorkspaceActivity
import com.aide.mobilestudio.python.PythonPackageManagerActivity
import com.aide.mobilestudio.terminal.NativePty
import com.aide.mobilestudio.terminal.TerminalScreenView
import com.aide.mobilestudio.analytics.AnalyticsManager
import com.aide.mobilestudio.ui.ide.IdeAction
import com.aide.mobilestudio.ui.ide.IdeDivider
import com.aide.mobilestudio.ui.ide.IdeFilterField
import com.aide.mobilestudio.ui.ide.IdeIcon
import com.aide.mobilestudio.ui.ide.IdeMono
import com.aide.mobilestudio.ui.ide.LocalIdeColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.Charset

/** Default content shown in an empty editor pane. */
internal val EditorDefaultContent = "fun main() {\n    println(\"hi\")\ngreet()\n}"

private val SampleMainCode = """
    package com.example.demo

    import java.util.Date

    /**
     * Sample project for MobileStudio.
     * Edit this file and press Save in the files menu.
     */
    fun main() {
        val now = Date()
        val message = "Hello from MobileStudio"
        println(message)
        println("Started at: " + now)
        greet()
    }
""".trimIndent()

private val SampleHelperCode = """
    package com.example.demo

    fun greet() {
        println("hi from Helper.kt")
    }

    fun add(a: Int, b: Int): Int {
        return a + b
    }
""".trimIndent()

/** Extensions backed by a real compiler inside the live analysis engine. */
private val CompilerCheckedExtensions = setOf("kt", "kts", "java", "c", "cc", "cpp", "h", "hpp")

/** A single line in the build log pane. */
data class StudioLogLine(val text: String, val color: Int, val timestampMs: Long = System.currentTimeMillis())

/** Maximum in-memory build output rows; older rows are dropped together to avoid unbounded recomposition. */
private const val BUILD_LOG_MAX_LINES = 6_000

private fun androidx.compose.runtime.snapshots.SnapshotStateList<StudioLogLine>.appendBuildLine(line: StudioLogLine) {
    add(line)
    if (size > BUILD_LOG_MAX_LINES) subList(0, size - BUILD_LOG_MAX_LINES).clear()
}

/**
 * Localizes a shell UI literal: English source, hand-written Korean, and the
 * AppLanguage literal table for every other shipped language. Used for strings
 * that were previously hardcoded in one language. Results are cached per
 * language+phrase so recomposition never triggers repeat lookups.
 */
private val shellLocCache = HashMap<String, String>()

private fun shellLoc(context: Context, en: String, ko: String): String {
    val code = AppLanguage.current(context).code
    if (code == "en") return en
    if (code == "ko") return ko
    val key = "$code\u0000$en"
    shellLocCache[key]?.let { return it }
    val value = AppLanguage.literalOffline(context, en)
    shellLocCache[key] = value
    return value
}

/**
 * Localizes IDE menu labels without rebuilding the static menu tree for every
 * language. Korean is inline because the offline pack does not cover every
 * short Android Studio menu term.
 */
private fun menuLoc(context: Context, en: String): String {
    val ko = when (en) {
        "New" -> "새로 만들기"
        "Project..." -> "프로젝트…"
        "File..." -> "파일…"
        "Folder..." -> "폴더…"
        "Open Project..." -> "프로젝트 열기…"
        "Recent Projects" -> "최근 프로젝트"
        "Recent Files" -> "최근 파일"
        "Save" -> "저장"
        "Save All" -> "모두 저장"
        "Close Tab" -> "탭 닫기"
        "Settings..." -> "설정…"
        "Project Statistics" -> "프로젝트 통계"
        "Take Screenshot" -> "화면 캡처"
        "Launch Emulator" -> "에뮬레이터 실행"
        "Exit" -> "종료"
        "Undo" -> "실행 취소"
        "Redo" -> "다시 실행"
        "Cut" -> "잘라내기"
        "Copy" -> "복사"
        "Paste" -> "붙여넣기"
        "Select All" -> "모두 선택"
        "Find..." -> "찾기…"
        "Find/Replace..." -> "찾기/바꾸기…"
        "Find in Files..." -> "파일에서 찾기…"
        "Close All Tabs" -> "모든 탭 닫기"
        "Editor" -> "편집기"
        "Build Log" -> "빌드 로그"
        "Terminal" -> "터미널"
        "Design Preview" -> "디자인 미리보기"
        "Project Files Drawer" -> "프로젝트 파일 트리"
        "Next Tab" -> "다음 탭"
        "Previous Tab" -> "이전 탭"
        "Go to Line..." -> "줄로 이동…"
        "Quick Open (Go to File)..." -> "빠른 열기 (파일로 이동)…"
        "Search Everywhere..." -> "전체 검색…"
        "Structure / Outline" -> "구조/개요"
        "TODO / FIXME" -> "TODO / FIXME"
        "Comment / Uncomment" -> "주석 토글"
        "Reformat Code" -> "코드 다시 포맷"
        "Optimize Imports" -> "가져오기 최적화"
        "Build APK" -> "APK 빌드"
        "Rebuild Project" -> "프로젝트 다시 빌드"
        "Clean Project" -> "프로젝트 정리"
        "Sync Project" -> "프로젝트 동기화"
        "Stop Build" -> "빌드 중지"
        "Run 'app'" -> "'app' 실행"
        "Install APK" -> "APK 설치"
        "AI Assistant" -> "AI 어시스턴트"
        "Device Manager" -> "기기 관리자"
        "SDK Manager" -> "SDK 관리자"
        "Resource Manager" -> "리소스 관리자"
        "AGP Upgrade Assistant..." -> "AGP 업그레이드 도우미…"
        "Android SDK Upgrade Assistant" -> "Android SDK 업그레이드 도우미"
        "Troubleshoot Device Connections" -> "기기 연결 문제 해결"
        "App Links Assistant" -> "앱 링크 도우미"
        "Firebase" -> "Firebase"
        "Layout Inspector" -> "레이아웃 인스펙터"
        "Generate Javadoc..." -> "Javadoc 생성…"
        "Create Command Line Launcher..." -> "명령줄 런처 만들기…"
        "Services" -> "서비스"
        "Markdown" -> "Markdown"
        "XML Actions" -> "XML 작업"
        "Cling" -> "Cling"
        "Groovy Console" -> "Groovy 콘솔"
        "Kotlin" -> "Kotlin"
        "Git" -> "Git"
        "File Manager" -> "파일 관리자"
        "Download Manager" -> "다운로드 관리자"
        "Documentation" -> "문서"
        "Keyboard Shortcuts" -> "키보드 단축키"
        "About MobileStudio" -> "MobileStudio 정보"
        "Crash Report" -> "충돌 보고서"
        else -> null
    }
    if (ko != null) return shellLoc(context, en, ko)
    return shellLoc(context, en, en)
}

/**
 * The complete MobileStudio IDE shell, rendered with Jetpack Compose.
 */
@Composable
fun StudioApp(host: StudioHost) {
    val activity = host.studioActivity
    val context: Context = LocalContext.current
    val ide = LocalIdeColors.current
    // Observe imperative project/tab changes so the shell recomposes when the
    // activity opens a project or switches tabs (those live in plain vars).
    val projectRevision by EditorPaneState.projectRevision

    var centerPane by remember { mutableStateOf("editor") }
    var drawerOpen by remember { mutableStateOf(false) }
    var drawerMode by remember { mutableStateOf("projects") }
    var showDownloadManager by remember { mutableStateOf(false) }
    // External "open terminal" requests (Settings/Tools → Terminal) land in
    // the bottom panel UNDER the editor — never a separate fullscreen screen.
    var bottomPanelOpen by remember {
        mutableStateOf(activity.terminalOpenRequest.value)
    }
    var bottomPanelHeight by remember { mutableStateOf(220.dp) }
    var showSettingsOverlay by remember { mutableStateOf(false) }
    var showPythonOverlay by remember { mutableStateOf(false) }
    var showToolsOverlay by remember { mutableStateOf(false) }
    var showCommandPalette by remember { mutableStateOf(false) }
    var toolsInitialTab by remember { mutableStateOf("sdk_manager") }
    var settingsInitialPage by remember { mutableStateOf<String?>(null) }
    val logLines = remember { mutableStateListOf<StudioLogLine>() }
    // Reading projectRevision here forces recomposition after openProject().
    @Suppress("UNUSED_VARIABLE") val projectRevRead = projectRevision
    val currentProjectName = host.studioProjectDir?.name ?: "MobileStudio"

    DisposableEffect(Unit) {
        DownloadCenter.attach()
        onDispose { DownloadCenter.detach() }
    }
    // Consume the terminal-open request (also arrives via onNewIntent).
    LaunchedEffect(activity.terminalOpenRequest.value) {
        if (activity.terminalOpenRequest.value) {
            centerPane = "terminal"
            bottomPanelOpen = true
            activity.terminalOpenRequest.value = false
        }
    }

    val downloadTask by remember { derivedStateOf { DownloadCenter.state.value } }
    LaunchedEffect(downloadTask) {
        val task = downloadTask
        if (task != null && task.status != DownloadCenter.Status.DONE &&
            task.status != DownloadCenter.Status.FAILED && task.status != DownloadCenter.Status.CANCELLED
        ) {
            showDownloadManager = true
        }
    }

    fun openProjectViaFileManager() {
        val intent = Intent(context, FileManagerActivity::class.java).apply {
            putExtra("project_mode", true)
            putExtra("is_new_project", false)
        }
        host.studioPickProjectViaFileManager.launch(intent)
    }

    /**
     * Build-completion notification honouring Settings → Notifications:
     * notify_balloon = system notification, notify_sound = beep,
     * notify_duration = toast length (seconds ≥ 4 → long).
     */
    fun notifyBuildResult(label: String, success: Boolean) {
        if (EditorSettings.notifySound(activity)) {
            runCatching {
                val tone = android.media.ToneGenerator(
                    android.media.AudioManager.STREAM_NOTIFICATION, 80,
                )
                tone.startTone(
                    if (success) android.media.ToneGenerator.TONE_PROP_ACK else android.media.ToneGenerator.TONE_PROP_NACK,
                    200,
                )
            }
        }
        if (EditorSettings.notifyBalloon(activity)) {
            runCatching {
                val nm = activity.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    nm.createNotificationChannel(
                        android.app.NotificationChannel("builds", "Builds", android.app.NotificationManager.IMPORTANCE_DEFAULT),
                    )
                }
                val n = android.app.Notification.Builder(activity, "builds")
                    .setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle("MobileStudio")
                    .setContentText("$label ${if (success) "succeeded" else "failed"}")
                    .setAutoCancel(true)
                nm.notify(2001, n.build())
            }
        }
        val length = if (EditorSettings.notifyDuration(activity) >= 4) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
        Toast.makeText(context, "$label ${if (success) "OK" else "FAILED"}", length).show()
    }

    fun startBuild(installAndRun: Boolean = false) {
        if (host.studioIsBuildRunning) {
            Toast.makeText(context, AppLanguage.string(activity, R.string.build_already_running), Toast.LENGTH_SHORT).show()
            return
        }
        centerPane = "buildlog"
        bottomPanelOpen = true
        // EXE 프로젝트: Gradle 대신 clang(+MinGW)로 .exe 빌드
        if (host.studioIsNativeExeProject) {
            activity.runExeBuildFromShell()
            return
        }
        logLines.appendBuildLine(StudioLogLine("> Running :app:assembleDebug ...", ide.p.text))
        activity.setShellBuildRunning(true)
        activity.gradleRunner.run(
            projectDir = host.studioProjectDir ?: activity.filesDir,
            tasks = listOf("assembleDebug"),
            onLine = { line, level ->
                logLines.appendBuildLine(StudioLogLine(line, if (level == LineLevel.ERROR) ide.p.error else ide.p.text))
            },
            onDone = { result ->
                activity.setShellBuildRunning(false)
                logLines.appendBuildLine(
                    StudioLogLine(
                        "BUILD ${if (result.success) "OK" else "FAILED"} (${result.durationMs}ms)",
                        if (result.success) ide.p.success else ide.p.error,
                    ),
                )
                notifyBuildResult("Build", result.success)
                if (result.success && installAndRun) {
                    logLines.add(StudioLogLine("> Installing and launching on device…", ide.p.info))
                    host.studioInstallAndLaunchLatest()
                }
            },
        )
    }

    fun runGradleTasks(tasks: List<String>, label: String) {
        if (host.studioIsBuildRunning) {
            Toast.makeText(context, AppLanguage.string(activity, R.string.build_already_running), Toast.LENGTH_SHORT).show()
            return
        }
        centerPane = "buildlog"
        bottomPanelOpen = true
        logLines.appendBuildLine(StudioLogLine("> $label: ${tasks.joinToString(" ")}", ide.p.text))
        activity.setShellBuildRunning(true)
        activity.gradleRunner.run(
            projectDir = host.studioProjectDir ?: activity.filesDir,
            tasks = tasks,
            onLine = { line, level ->
                logLines.appendBuildLine(StudioLogLine(line, if (level == LineLevel.ERROR) ide.p.error else ide.p.text))
            },
            onDone = { result ->
                activity.setShellBuildRunning(false)
                logLines.appendBuildLine(StudioLogLine("$label ${if (result.success) "OK" else "FAILED"} (${result.durationMs}ms)",
                    if (result.success) ide.p.success else ide.p.error))
                notifyBuildResult(label, result.success)
            },
        )
    }

    fun saveCurrent() {
        // MainActivity reports success only after the atomic write completes.
        host.studioSaveCurrentFile()
    }

    fun showFindDialog() {
        val editor = EditorPaneState.editor ?: return
        val input = EditText(context).apply { hint = shellLoc(context, "Find text", "찾을 텍스트"); setSingleLine(true) }
        AlertDialog.Builder(context, R.style.Theme_MobileStudio_Dialog)
            .setTitle(shellLoc(context, "Find", "찾기"))
            .setView(input)
            .setPositiveButton(shellLoc(context, "Find", "찾기")) { _, _ ->
                val query = input.text.toString()
                val text = editor.text?.toString() ?: ""
                val idx = if (query.isEmpty()) -1 else text.indexOf(query)
                if (idx >= 0) { editor.setSelection(idx, idx + query.length); editor.requestFocus() }
                else Toast.makeText(context, shellLoc(context, "Not found: $query", "찾을 수 없음: $query"), Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(shellLoc(context, "Cancel", "취소"), null)
            .show()
    }

    fun showGoToLineDialog() {
        val editor = EditorPaneState.editor ?: return
        val input = EditText(context).apply { hint = shellLoc(context, "Line number", "줄 번호"); setSingleLine(true) }
        AlertDialog.Builder(context, R.style.Theme_MobileStudio_Dialog)
            .setTitle(shellLoc(context, "Go to Line", "줄로 이동"))
            .setView(input)
            .setPositiveButton(shellLoc(context, "Go", "이동")) { _, _ ->
                val line = input.text.toString().toIntOrNull()
                val layout = editor.layout
                if (line != null && layout != null && line in 1..layout.lineCount) {
                    val offset = layout.getLineStart(line - 1)
                    editor.setSelection(offset)
                    editor.requestFocus()
                }
            }
            .setNegativeButton(shellLoc(context, "Cancel", "취소"), null)
            .show()
    }

    fun toggleComment() {
        val editor = EditorPaneState.editor ?: return
        val text = editor.text ?: return
        val selStart = minOf(editor.selectionStart, editor.selectionEnd).coerceAtLeast(0)
        val selEnd = maxOf(editor.selectionStart, editor.selectionEnd).coerceAtLeast(0)
        val lineStart = text.lastIndexOf('\n', (selStart - 1).coerceAtLeast(0)).let { if (it < 0) 0 else it + 1 }
        val lineEnd = text.indexOf('\n', selEnd).let { if (it < 0) text.length else it }
        val lines = text.subSequence(lineStart, lineEnd).toString().split("\n")
        val allCommented = lines.filter { it.isNotBlank() }.all { it.trimStart().startsWith("//") }
        val updated = lines.joinToString("\n") { line ->
            when {
                line.isBlank() -> line
                allCommented -> line.replaceFirst("// ", "").replaceFirst("//", "")
                else -> "// " + line
            }
        }
        text.replace(lineStart, lineEnd, updated)
    }

    fun newFileDialog() {
        val input = EditText(context).apply { hint = shellLoc(context, "File name (e.g. Screen.kt)", "파일 이름 (예: Screen.kt)"); setSingleLine(true) }
        AlertDialog.Builder(context)
            .setTitle(shellLoc(context, "New File", "새 파일"))
            .setView(input)
            .setPositiveButton(shellLoc(context, "Create", "만들기")) { _, _ ->
                val name = input.text.toString().trim().ifBlank { "Untitled.kt" }
                host.studioNewEditorTab(name)
                centerPane = "editor"
            }
            .setNegativeButton(shellLoc(context, "Cancel", "취소"), null)
            .show()
    }

    fun openTool(tabId: String) {
        toolsInitialTab = tabId
        showToolsOverlay = true
    }

    fun performAction(action: String) {
        when (action) {
            "new_tab" -> newFileDialog()
            "new_project" -> FileManagerActivity.start(context, projectMode = true, isNewProject = true)
            "new_file" -> showNewFileDialog(activity)
            "new_folder" -> showNewFolderDialog(activity)
            "open_project" -> openProjectViaFileManager()
            "save", "save_all" -> saveCurrent()
            "close_tab" -> {
                host.studioCloseEditorTab(host.studioSelectedTab)
                centerPane = "editor"
            }
            "close_all_tabs" -> {
                if (host.studioTabDirty) {
                    AlertDialog.Builder(context)
                        .setTitle(AppLanguage.string(activity, R.string.dialog_unsaved_changes))
                        .setMessage(shellLoc(context, "Save the current file and close all tabs?", "현재 파일을 저장하고 모든 탭을 닫을까요?"))
                        .setPositiveButton(AppLanguage.string(activity, R.string.action_save)) { _, _ ->
                            activity.closeAllEditorTabsAfterSave()
                            centerPane = "editor"
                        }
                        .setNegativeButton(shellLoc(context, "Discard", "저장 안 함")) { _, _ ->
                            activity.closeAllEditorTabs()
                            centerPane = "editor"
                        }
                        .setNeutralButton(AppLanguage.string(activity, R.string.action_cancel), null)
                        .show()
                } else {
                    activity.closeAllEditorTabs()
                    centerPane = "editor"
                }
            }
            "exit" -> activity.finish()
            "undo" -> EditorPaneState.editor?.undo()
            "redo" -> EditorPaneState.editor?.redo()
            "cut" -> EditorPaneState.editor?.onTextContextMenuItem(android.R.id.cut)
            "copy" -> EditorPaneState.editor?.onTextContextMenuItem(android.R.id.copy)
            "paste" -> EditorPaneState.editor?.onTextContextMenuItem(android.R.id.paste)
            "select_all" -> EditorPaneState.editor?.onTextContextMenuItem(android.R.id.selectAll)
            "find" -> showFindDialog()
            "find_replace" -> EditorPaneState.editor?.showFindReplaceDialog()
            "find_in_files" -> showFindInFilesDialog(activity)
            "pane_editor" -> { centerPane = "editor"; bottomPanelOpen = false }
            "pane_buildlog" -> { centerPane = "buildlog"; bottomPanelOpen = true }
            "pane_terminal" -> { centerPane = "terminal"; bottomPanelOpen = true }
            "pane_problems" -> { centerPane = "problems"; bottomPanelOpen = true }
            "pane_logcat" -> { centerPane = "logcat"; bottomPanelOpen = true }
            "pane_search" -> { centerPane = "search"; bottomPanelOpen = true }
            "drawer" -> drawerOpen = true
            "next_tab" -> {
                if (host.studioTabs.isNotEmpty()) {
                    host.studioSelectTab((host.studioSelectedTab + 1) % host.studioTabs.size)
                    centerPane = "editor"
                }
            }
            "prev_tab" -> {
                if (host.studioTabs.isNotEmpty()) {
                    host.studioSelectTab((host.studioSelectedTab - 1 + host.studioTabs.size) % host.studioTabs.size)
                    centerPane = "editor"
                }
            }
            "goto_line" -> showGoToLineDialog()
            "comment" -> toggleComment()
            "reformat" -> {
                EditorPaneState.editor?.let { editor ->
                    val src = editor.text?.toString() ?: return@let
                    val ext = host.studioCurrentFile?.extension
                        ?: host.studioTabs.getOrNull(host.studioSelectedTab)?.substringAfterLast('.')
                        ?: ""
                    if (!CodeFormatter.isFormattable(ext)) {
                        Toast.makeText(context, shellLoc(context, "No formatter for .$ext files", ".$ext 파일용 포매터가 없습니다"), Toast.LENGTH_SHORT).show()
                        return@let
                    }
                    val formatted = CodeFormatter.format(src, ext)
                    if (formatted != src) {
                        editor.setText(formatted)
                        host.studioFileContent = formatted
                        EditorPaneState.content = formatted
                        EditorPaneState.unsaved = true
                        Toast.makeText(context, shellLoc(context, "Reformatted ${host.studioCurrentFile?.name ?: "file"}", "재정렬됨: ${host.studioCurrentFile?.name ?: "파일"}"), Toast.LENGTH_SHORT).show()
                    } else Toast.makeText(context, shellLoc(context, "Already formatted", "이미 정렬됨"), Toast.LENGTH_SHORT).show()
                }
            }
            "optimize" -> {
                EditorPaneState.editor?.let { editor ->
                    val src = editor.text?.toString() ?: return@let
                    val ext = host.studioCurrentFile?.extension
                        ?: host.studioTabs.getOrNull(host.studioSelectedTab)?.substringAfterLast('.')
                        ?: ""
                    if (!CodeFormatter.isImportOptimizable(ext)) {
                        Toast.makeText(context, shellLoc(context, "Optimize Imports not supported for .$ext files", ".$ext 파일은 Import 최적화를 지원하지 않습니다"), Toast.LENGTH_SHORT).show()
                        return@let
                    }
                    val result = CodeFormatter.optimizeImports(src)
                    if (result != src) {
                        editor.setText(result)
                        host.studioFileContent = result
                        EditorPaneState.content = result
                        EditorPaneState.unsaved = true
                        Toast.makeText(context, shellLoc(context, "Optimized imports", "Import를 최적화했습니다"), Toast.LENGTH_SHORT).show()
                    } else Toast.makeText(context, shellLoc(context, "No unused imports", "사용하지 않는 Import가 없습니다"), Toast.LENGTH_SHORT).show()
                }
            }
            "run" -> startBuild(installAndRun = true)
            "build" -> startBuild()
            "rebuild" -> runGradleTasks(listOf("clean", "assembleDebug"), "Rebuild")
            "clean" -> runGradleTasks(listOf("clean"), "Clean")
            "build_apk" -> runGradleTasks(listOf("assembleDebug"), "Build APK")
            "stop_build" -> { host.studioStopBuild(); logLines.appendBuildLine(StudioLogLine("> Build stopped", ide.p.warning)) }
            "install_apk" -> {
                logLines.appendBuildLine(StudioLogLine("> Installing latest APK…", ide.p.info))
                host.studioInstallAndLaunchLatest()
            }
            "sync_project" -> runGradleTasks(listOf("gradleSync"), "Sync Project")
            "command_palette" -> {
                // ql_enabled (Settings → Quick Lists): quick lists are the
                // shortcut-driven command popups; off disables the palette.
                if (EditorSettings.quickListsEnabled(activity)) showCommandPalette = true
                else Toast.makeText(activity, shellLoc(activity, "Quick lists are disabled in Settings", "빠른 목록이 설정에서 비활성화되어 있습니다"), Toast.LENGTH_SHORT).show()
            }
            "quick_open" -> showQuickOpenDialog(activity)
            "project_stats" -> showProjectStatsDialog(activity)
            // sr_format / sr_quality (Settings → Screen Recorder): captures
            // the current screen into Pictures/MobileStudio/Screenshots.
            "screenshot" -> ScreenshotTools.capture(activity)
            // emu_avd / emu_network / emu_quick_boot / emu_snapshot
            // (Settings → Emulator): launches the SDK emulator with the
            // configured AVD and snapshot/network policy.
            "launch_emulator" -> {
                val sdk = BuildToolchain.sdkDir(activity)
                val emulatorBin = sdk?.let { File(it, "emulator/emulator") }
                if (emulatorBin == null || !emulatorBin.isFile) {
                    Toast.makeText(activity, shellLoc(activity, "emulator not found — install SDK Tools first", "에뮬레이터를 찾을 수 없습니다 — 먼저 SDK 도구를 설치하세요"), Toast.LENGTH_LONG).show()
                } else {
                    val avd = EditorSettings.emulatorAvd(activity)
                    if (avd.isBlank()) {
                        Toast.makeText(activity, shellLoc(activity, "Set Default AVD in Settings → Emulator first", "먼저 설정 → 에뮬레이터에서 기본 AVD를 지정하세요"), Toast.LENGTH_LONG).show()
                    } else {
                        val args = buildList {
                            add("emulator"); add("-avd"); add(avd)
                            if (EditorSettings.emulatorQuickBoot(activity)) add("-no-snapshot-save")
                            if (!EditorSettings.emulatorSnapshot(activity)) add("-no-snapshot")
                            if (EditorSettings.emulatorNetwork(activity) == "Bridge") {
                                add("-network"); add("bridge")
                            }
                        }
                        activity.studioScope.launch(Dispatchers.IO) {
                            ShellRunner.runSh(activity, args.joinToString(" "), activity.filesDir, emptyMap(), 0L) { }
                        }
                        Toast.makeText(activity, shellLoc(activity, "Launching AVD $avd…", "AVD $avd 실행 중…"), Toast.LENGTH_SHORT).show()
                    }
                }
            }
            "documentation" -> HtmlViewerActivity.openAsset(activity, "index.html", "Documentation")
            "keyboard_shortcuts" -> AlertDialog.Builder(context)
                .setTitle(shellLoc(context, "Keyboard Shortcuts", "키보드 단축키"))
                .setMessage(shellLoc(
                    context,
                    "Ctrl+S — Save\nCtrl+F — Find\nCtrl+Shift+F — Find in Files\nCtrl+W — Close Tab\nCtrl+G — Go to Line\nCtrl+N — New File\nCtrl+Shift+P — Command Palette\nAlt+Left/Right — Navigate back/forward",
                    "Ctrl+S — 저장\nCtrl+F — 찾기\nCtrl+Shift+F — 파일에서 찾기\nCtrl+W — 탭 닫기\nCtrl+G — 줄 이동\nCtrl+N — 새 파일\nCtrl+Shift+P — 명령 팔레트\nAlt+좌/우 — 뒤로/앞으로 이동",
                ))
                .setPositiveButton(shellLoc(context, "OK", "확인"), null).show()
            "todo" -> TodoExplorer.show(activity, host.studioProjectDir) { file, line -> host.studioOpenFileAt(file, line) }
            "structure" -> SymbolOutline.show(
                activity,
                EditorPaneState.content,
                host.studioCurrentFile?.name,
            ) { line -> host.studioSelectEditorLine(line) }
            "downloads" -> { showDownloadManager = true; DownloadCenter.showIdleWindow() }
            "device_manager" -> openTool("device_manager")
            "sdk_manager" -> openTool("sdk_manager")
            "resource_manager" -> openTool("resource_manager")
            "agp_upgrade" -> openTool("agp_upgrade")
            "android_sdk_upgrade" -> openTool("android_sdk_upgrade")
            "troubleshoot_device" -> openTool("troubleshoot_device")
            "app_links" -> openTool("app_links")
            "firebase" -> openTool("firebase")
            "layout_inspector" -> openTool("layout_inspector")
            "preview_design" -> {
                val tabName = host.studioTabs.getOrNull(host.studioSelectedTab) ?: return@performAction
                val ext = tabName.substringAfterLast('.').lowercase()
                if (ext != "xml" && ext != "kt") {
                    Toast.makeText(context, shellLoc(context, "Design Preview is available for XML and Kotlin (Compose) files", "디자인 미리보기는 XML 및 Kotlin(Compose) 파일에서 사용할 수 있습니다"), Toast.LENGTH_SHORT).show()
                    return@performAction
                }
                val file = File(host.studioProjectDir ?: activity.filesDir, tabName)
                if (!file.exists()) { Toast.makeText(context, shellLoc(context, "File not found: $tabName", "파일을 찾을 수 없음: $tabName"), Toast.LENGTH_SHORT).show(); return@performAction }
                LayoutPreviewActivity.start(activity, file)
            }
            "generate_javadoc" -> openTool("generate_javadoc")
            "create_cli_launcher" -> openTool("create_cli_launcher")
            "services" -> openTool("services")
            "markdown" -> { settingsInitialPage = "l_markdown"; showSettingsOverlay = true }
            "xml_actions" -> openTool("xml_actions")
            "cling" -> openTool("cling")
            "groovy_console" -> openTool("groovy_console")
            "kotlin" -> { settingsInitialPage = "l_kotlin"; showSettingsOverlay = true }
            "file_manager" -> FileManagerActivity.start(context)
            "git" -> {
                val projDir = host.studioProjectDir?.absolutePath
                if (projDir != null) GitActivity.start(context, projDir)
                else Toast.makeText(context, shellLoc(context, "Open a project first", "먼저 프로젝트를 여세요"), Toast.LENGTH_SHORT).show()
            }
            "recent_projects" -> showRecentProjectsDialog(activity)
            "recent_files" -> showRecentFilesDialog(activity)
            "terminal" -> { centerPane = "terminal"; bottomPanelOpen = true }
            "assistant" -> context.startActivity(Intent(context, AiWorkspaceActivity::class.java))
            "settings" -> showSettingsOverlay = true
            "about" -> AlertDialog.Builder(context)
                .setTitle(shellLoc(context, "About MobileStudio", "MobileStudio 정보"))
                .setMessage(shellLoc(
                    context,
                    "MobileStudio IDE\nAIDE-style Android IDE rebuilt with Jetpack Compose.\n\nEditor, Gradle build, terminal, file tree and AI assistant are wired in.",
                    "MobileStudio IDE\nJetpack Compose로 다시 만든 AIDE 스타일 안드로이드 IDE입니다.\n\n에디터, Gradle 빌드, 터미널, 파일 트리, AI 어시스턴트가 연결되어 있습니다.",
                ))
                .setPositiveButton(shellLoc(context, "OK", "확인"), null)
                .show()
            "crash_report" -> {
                val crashLogs = com.aide.mobilestudio.MobileStudioCrashGuard.getCrashLogs(activity)
                val latestText = if (crashLogs.isEmpty()) {
                    shellLoc(activity, "No crash logs found.", "크래시 로그가 없습니다.")
                } else {
                    com.aide.mobilestudio.MobileStudioCrashGuard.latestCrashText(activity)
                }
                AlertDialog.Builder(activity)
                    .setTitle(shellLoc(activity, "Crash Report", "크래시 리포트"))
                    .setMessage(latestText)
                    .setPositiveButton(shellLoc(activity, "Copy", "복사")) { _, _ ->
                        val clipboard = activity.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("crash_report", latestText))
                        android.widget.Toast.makeText(activity, shellLoc(activity, "Crash report copied", "크래시 리포트를 복사했습니다"), android.widget.Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("Close", null)
                    .show()
            }
            "python_packages" -> openPythonPackageManager(context)
            else -> Toast.makeText(context, action, Toast.LENGTH_SHORT).show()
        }
    }

    // A single top-level back handler, priorities from topmost overlay down.
    // This avoids multiple enabled handlers racing when several layers are open.
    BackHandler(enabled = showPythonOverlay) { showPythonOverlay = false }
    BackHandler(enabled = showCommandPalette) { showCommandPalette = false }
    BackHandler(enabled = host.studioNewProjectDialogVisible) { host.studioNewProjectDialogVisible = false }
    BackHandler(enabled = showDownloadManager) { showDownloadManager = false; DownloadCenter.dismiss() }
    BackHandler(enabled = showSettingsOverlay) { showSettingsOverlay = false }
    BackHandler(enabled = showToolsOverlay) { showToolsOverlay = false }
    BackHandler(enabled = drawerOpen) { drawerOpen = false }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ide.window)
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                val ctrl = event.isCtrlPressed
                val shift = event.isShiftPressed
                when {
                    ctrl && event.key == Key.S -> { performAction("save"); true }
                    ctrl && event.key == Key.W -> { performAction("close_tab"); true }
                    ctrl && event.key == Key.F -> { performAction("find"); true }
                    ctrl && shift && event.key == Key.F -> { performAction("find_in_files"); true }
                    ctrl && event.key == Key.G -> { performAction("goto_line"); true }
                    ctrl && event.key == Key.N -> { performAction("new_tab"); true }
                    ctrl && shift && event.key == Key.P -> { showCommandPalette = true; true }
                    else -> false
                }
            },
    ) {
        Column(modifier = Modifier.fillMaxSize().background(ide.window)) {
            TopMenuBar(
                activity = context as Activity,
                projectName = currentProjectName,
                onOpenDrawer = {
                    drawerMode = if (host.studioProjectDir != null) "files" else "projects"
                    drawerOpen = true
                },
                onRun = { startBuild() },
                isBuilding = host.studioIsBuildRunning,
                onStop = { host.studioStopBuild() },
                onOpenSettings = { showSettingsOverlay = true },
                onAction = { performAction(it) },
                // exp_compose_preview (Settings → Labs): "Compose preview v2"
                // extends the layout preview to @Composable functions in .kt.
                showPreview = host.studioCurrentFile?.isPreviewableLayout() == true ||
                    (
                        EditorSettings.expComposePreview(activity) &&
                            host.studioCurrentFile?.extension == "kt" &&
                            runCatching { host.studioFileContent.contains("@Composable") }.getOrDefault(false)
                        ),
                onPreview = {
                    host.studioCurrentFile?.let { LayoutPreviewActivity.start(activity, it) }
                },
            )
            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                // pa_enabled (Settings → Presentation): presentation mode hides
                // the left rail so the editor fills the screen for projection.
                if (!EditorSettings.presentationEnabled(activity)) {
                    LeftStrip(
                        context = context,
                        activePane = when {
                            drawerOpen -> "project"
                            showSettingsOverlay -> "settings"
                            showPythonOverlay -> "python_packages"
                            bottomPanelOpen && centerPane == "buildlog" -> "build"
                            bottomPanelOpen && centerPane == "terminal" -> "terminal"
                            else -> ""
                        },
                        onProject = {
                            drawerMode = if (host.studioProjectDir != null) "files" else "projects"
                            drawerOpen = true
                        },
                        onBuildLog = { centerPane = "buildlog"; bottomPanelOpen = true },
                        onTerminal = { centerPane = "terminal"; bottomPanelOpen = true },
                        onIde = { context.startActivity(Intent(context, AiWorkspaceActivity::class.java)) },
                        onSettings = { showSettingsOverlay = true },
                        onPythonPackages = { showPythonOverlay = true },
                    )
                } else if (EditorSettings.presentationGestures(activity)) {
                    // pa_show_gestures: a slim reminder of how to reach the
                    // hidden rail actions while presenting.
                    Text(
                        text = " presenting · 2-finger swipe: rail",
                        color = ide.muted,
                        fontSize = 9.sp,
                        modifier = Modifier
                            .padding(4.dp)
                            .background(Color(ide.p.surface2), RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    EditorPane(
                        host = host,
                        tabs = host.studioTabs,
                        selectedTab = host.studioSelectedTab,
                        onTabChange = { idx -> host.studioSelectTab(idx) },
                        pathText = host.studioPathText,
                        fileContent = host.studioFileContent,
                        onContentChange = {
                            host.studioFileContent = it
                            EditorPaneState.content = it
                            EditorPaneState.unsaved = true
                            host.studioScheduleAutosave()
                            host.studioRequestLiveDiagnostics()
                        },
                        onNewTab = { name -> host.studioNewEditorTab(name); centerPane = "editor" },
                        onCloseTab = { idx -> host.studioCloseEditorTab(idx) },
                        onOpenProject = { openProjectViaFileManager() },
                        onSaveCurrent = { saveCurrent() },
                        modifier = Modifier.weight(1f),
                    )
                    // advanced_disable_animations (Settings → Advanced):
                    // zero-length transitions when off — instant open/close.
                    // NOTE: no AnimatedVisibility here — the terminal pane
                    // hosts a self-invalidating interop View (TerminalScreenView),
                    // and interop + animation graphicsLayer is the known
                    // combination that blanks ALL sibling Compose drawing
                    // (top bar/rail/editor went black while hit-test kept
                    // working). Plain if() keeps rendering correct.
                    if (bottomPanelOpen) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            IdeDivider()
                            BottomPanel(
                                host = host,
                                pane = centerPane,
                                logLines = logLines,
                                problems = host.studioEditorProblems,
                                height = bottomPanelHeight,
                                onHeightChange = { bottomPanelHeight = it },
                                onPaneChange = { centerPane = it },
                                onCollapse = { bottomPanelOpen = false },
                                onClearLog = { logLines.clear() },
                            )
                        }
                    }
                }
            }
            // win_show_statusbar (Settings → Appearance): hides the entire
            // bottom status strip.
            if (EditorSettings.winShowStatusbar(activity)) {
                StudioStatusBar(
                    host = host,
                    projectName = currentProjectName,
                    problems = host.studioEditorProblems.size,
                    onShowProblems = { centerPane = "problems"; bottomPanelOpen = true },
                )
            }
            HouseAdBanner(activity = activity, onAction = { action ->
                when (action) {
                    "terminal" -> { centerPane = "terminal"; bottomPanelOpen = true }
                    "ai" -> context.startActivity(Intent(context, AiWorkspaceActivity::class.java))
                    "screenshot" -> performAction("screenshot")
                }
            })
        }

        // advanced_disable_animations: drawer snaps instead of sliding.
        val drawerAnimMs = if (EditorSettings.disableAnimations(activity)) 0 else 220
        AnimatedVisibility(
            visible = drawerOpen,
            enter = slideInHorizontally(
                initialOffsetX = { -it },
                animationSpec = tween(durationMillis = drawerAnimMs, easing = LinearOutSlowInEasing),
            ) + fadeIn(animationSpec = tween(durationMillis = drawerAnimMs, easing = LinearOutSlowInEasing)),
            exit = slideOutHorizontally(
                targetOffsetX = { -it },
                animationSpec = tween(durationMillis = drawerAnimMs, easing = LinearOutSlowInEasing),
            ) + fadeOut(animationSpec = tween(durationMillis = drawerAnimMs, easing = LinearOutSlowInEasing)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x66000000))
                    .clickable { drawerOpen = false },
            )
            FileDrawer(
                host = host,
                mode = drawerMode,
                onClose = { drawerOpen = false },
                onPickFile = { file ->
                    host.studioOpenFileInEditor(file)
                    centerPane = "editor"
                    drawerMode = "projects"
                    drawerOpen = false
                },
                onOpenProject = { openProjectViaFileManager() },
                onRefresh = { host.studioLoadFileTree(host.studioProjectDir ?: activity.filesDir) },
                onSwitchToFiles = { drawerMode = "files" },
                onSwitchToProjects = { drawerMode = "projects" },
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .width(320.dp)
                    .fillMaxHeight(),
            )
        }

        AnimatedVisibility(
            visible = showDownloadManager,
            enter = scaleIn(initialScale = 0.94f) + fadeIn(animationSpec = tween(durationMillis = 180, easing = LinearOutSlowInEasing)),
            exit = scaleOut(targetScale = 0.96f) + fadeOut(animationSpec = tween(durationMillis = 120, easing = LinearOutSlowInEasing)),
        ) {
            DownloadManagerWindow(
                activity = activity,
                onDismiss = { showDownloadManager = false; DownloadCenter.dismiss() },
            )
        }

        AnimatedVisibility(
            visible = showToolsOverlay,
            enter = scaleIn(initialScale = 0.94f) + fadeIn(animationSpec = tween(durationMillis = 180, easing = LinearOutSlowInEasing)),
            exit = scaleOut(targetScale = 0.96f) + fadeOut(animationSpec = tween(durationMillis = 120, easing = LinearOutSlowInEasing)),
        ) {
            ToolsWindowOverlay(
                host = host,
                initialTab = toolsInitialTab,
                onClose = { showToolsOverlay = false },
            )
        }
        AnimatedVisibility(
            visible = showSettingsOverlay,
            enter = scaleIn(initialScale = 0.94f) + fadeIn(animationSpec = tween(durationMillis = 180, easing = LinearOutSlowInEasing)),
            exit = scaleOut(targetScale = 0.96f) + fadeOut(animationSpec = tween(durationMillis = 120, easing = LinearOutSlowInEasing)),
        ) {
            SettingsWindowOverlay(
                activity = activity,
                initialPageId = settingsInitialPage,
                onClose = { showSettingsOverlay = false },
            )
        }
        if (host.studioNewProjectDialogVisible) {
            NewProjectDialog(
                activity = activity,
                onDismiss = { host.studioNewProjectDialogVisible = false },
            )
        }
        AnimatedVisibility(
            visible = showCommandPalette,
            enter = fadeIn(animationSpec = tween(140)) + scaleIn(initialScale = 0.97f),
            exit = fadeOut(animationSpec = tween(100)),
        ) {
            CommandPaletteOverlay(
                activity = activity,
                onRun = { action -> showCommandPalette = false; performAction(action) },
                onDismiss = { showCommandPalette = false },
            )
        }
    }
}

@Composable
private fun EditorPane(
    host: StudioHost,
    tabs: MutableList<String>,
    selectedTab: Int,
    onTabChange: (Int) -> Unit,
    pathText: String,
    fileContent: String,
    onContentChange: (String) -> Unit,
    onNewTab: (String) -> Unit,
    onCloseTab: (Int) -> Unit,
    onOpenProject: () -> Unit,
    onSaveCurrent: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activity = host.studioActivity
    val ide = LocalIdeColors.current
    var searchQuery by remember { mutableStateOf("") }
    var replaceQuery by remember { mutableStateOf("") }
    var searchVisible by remember { mutableStateOf(false) }
    var replaceVisible by remember { mutableStateOf(false) }
    var matchCase by remember { mutableStateOf(false) }

    /**
     * ft_detect_by_content (Settings → Editor): for files without a usable
     * extension, sniff the first bytes (shebang, XML prolog, JSON, Kotlin
     * keywords) and pick the highlighting language from the content instead.
     */
    fun highlightPath(): String {
        if (!EditorSettings.fileDetectByContent(activity)) return pathText
        if (File(pathText).extension.isNotBlank()) return pathText
        val sniff = fileContent.take(300)
        val guessedExt = when {
            sniff.startsWith("#!/bin/sh") || sniff.startsWith("#!/system/bin/sh") -> "sh"
            sniff.startsWith("<?xml") -> "xml"
            sniff.startsWith("{") || sniff.startsWith("[") -> "json"
            sniff.contains("fun ") || sniff.contains("val ") || sniff.contains("package ") -> "kt"
            sniff.startsWith("#include") || sniff.contains("int main(") -> "cpp"
            sniff.startsWith("#!") && sniff.contains("python") -> "py"
            else -> return pathText
        }
        return "$pathText.$guessedExt"
    }

    fun findNext(forward: Boolean) {
        val editor = EditorPaneState.editor ?: return
        val content = editor.text?.toString() ?: return
        val q = searchQuery.trim()
        if (q.isEmpty()) return
        val len = content.length
        val current = editor.selectionStart.coerceIn(0, len)
        val haystack = if (matchCase) content else content.lowercase()
        val needle = if (matchCase) q else q.lowercase()
        var abs = -1
        if (forward) {
            val from = (current + 1).coerceAtMost(len)
            val idx = haystack.indexOf(needle, from)
            abs = if (idx >= 0) idx else haystack.indexOf(needle) // wrap around
        } else {
            val from = (current - 1).coerceAtLeast(0)
            val idx = haystack.lastIndexOf(needle, from)
            abs = if (idx >= 0) idx else haystack.lastIndexOf(needle)
        }
        if (abs >= 0) {
            editor.setSelection(abs, (abs + q.length).coerceAtMost(len))
            editor.requestFocus()
        }
    }

    fun replaceAll() {
        val editor = EditorPaneState.editor ?: return
        val text = editor.text ?: return
        val q = searchQuery.trim()
        val r = replaceQuery
        if (q.isEmpty()) return
        val newText = text.toString().replace(q, r, ignoreCase = !matchCase)
        editor.setText(newText) // TextWatcher publishes content + autosave
        Toast.makeText(activity, shellLoc(activity, "Replaced all occurrences", "모든 항목을 바꿨습니다"), Toast.LENGTH_SHORT).show()
    }

    Column(modifier = modifier.fillMaxSize().background(ide.window)) {
        // win_show_tabs (Settings → Appearance): hides the editor tab strip;
        // switching files stays possible through Recent Files / file tree.
        if (EditorSettings.winShowTabs(activity)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
                    .background(Color(ide.p.surface))
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                tabs.forEachIndexed { index, title ->
                    EditorTab(
                        title = title,
                        active = selectedTab == index,
                        dirty = selectedTab == index && host.studioTabDirty,
                        onClick = { onTabChange(index) },
                        onClose = { onCloseTab(index) },
                    )
                }
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clickable { onNewTab("Untitled.kt") }
                        .semantics { contentDescription = "New file" },
                    contentAlignment = Alignment.Center,
                ) {
                    IdeIcon(iconRes = R.drawable.ic_ide_add, color = ide.textSoft, modifier = Modifier.size(16.dp))
                }
            }
            IdeDivider()
        }
        // uit_breadcrumbs (Settings → Editor): clickable path segments
        // (project ▸ folder ▸ file) above the path row.
        if (EditorSettings.breadcrumbs(activity) && pathText.isNotBlank()) {
            val segments = pathText.split('/').filter { it.isNotBlank() }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(ide.p.surface))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                segments.forEachIndexed { i, seg ->
                    Text(
                        text = seg,
                        style = IdeMono.path,
                        color = if (i == segments.lastIndex) ide.text else ide.textSoft,
                        fontSize = 11.sp,
                        maxLines = 1,
                    )
                    if (i < segments.lastIndex) {
                        Text("  ›  ", color = ide.muted, fontSize = 11.sp)
                    }
                }
            }
        }
        // win_show_file_name (Settings → Appearance): hides the file path row
        // under the tab strip.
        if (EditorSettings.winShowFileName(activity)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .background(Color(ide.p.bg))
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = pathText.ifBlank { "No file selected" },
                    style = IdeMono.path,
                    color = ide.textSoft,
                    maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(modifier = Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clickable { searchVisible = true; replaceVisible = false }
                    .semantics { contentDescription = "Find" },
                contentAlignment = Alignment.Center,
            ) {
                Text("🔍", color = ide.textSoft, fontSize = 14.sp)
            }
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clickable { replaceVisible = true; searchVisible = false }
                    .semantics { contentDescription = "Find & Replace" },
                contentAlignment = Alignment.Center,
            ) {
                Text("🔄", color = ide.textSoft, fontSize = 14.sp)
            }
        }
        }
        IdeDivider()
        if (searchVisible || replaceVisible) {
            FindReplaceToolbar(
                searchQuery = searchQuery,
                replaceQuery = replaceQuery,
                searchVisible = searchVisible,
                replaceVisible = replaceVisible,
                onSearchChange = { searchQuery = it },
                onReplaceChange = { replaceQuery = it },
                onFindNext = { findNext(true) },
                onFindPrev = { findNext(false) },
                onReplace = {
                    val editor = EditorPaneState.editor
                    val text = editor?.text
                    val q = searchQuery.trim()
                    val r = replaceQuery
                    if (editor != null && text != null && q.isNotEmpty()) {
                        val s = editor.selectionStart.coerceAtLeast(0)
                        val e = editor.selectionEnd.coerceAtLeast(0)
                        val selected = if (e > s) text.subSequence(s, e).toString() else ""
                        val matches = if (matchCase) selected == q else selected.equals(q, ignoreCase = true)
                        if (matches) {
                            (editor.text as android.text.Editable).replace(s, e, r)
                            Toast.makeText(activity, shellLoc(activity, "Replaced", "바꿨습니다"), Toast.LENGTH_SHORT).show()
                        } else {
                            findNext(true) // jump to next match instead of replacing wrong range
                        }
                    }
                },
                onReplaceAll = { replaceAll() },
                onClose = { searchVisible = false; replaceVisible = false },
                matchCase = matchCase,
                onToggleMatchCase = { matchCase = !matchCase },
            )
        }
        IdeDivider()
        if (host.studioTabs.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color(ide.p.editorBg)),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    // Hero: glowing ✦ mark above the title.
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .background(ide.accent.copy(alpha = 0.14f), androidx.compose.foundation.shape.CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("✦", color = ide.accent, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = AppLanguage.string(activity, R.string.welcome_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = ide.text,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = AppLanguage.string(activity, R.string.welcome_subtitle),
                        style = MaterialTheme.typography.bodyMedium,
                        color = ide.textSoft,
                        modifier = Modifier.padding(horizontal = 32.dp),
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        IdeAction(text = AppLanguage.string(activity, R.string.welcome_new_file), onClick = { showNewFileDialog(activity) }, primary = true)
                        IdeAction(text = AppLanguage.string(activity, R.string.welcome_new_project), onClick = { showNewProjectDialog(host) })
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                    // Quick-start suggestion chips under the hero.
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        IdeAction(text = shellLoc(activity, "Recent Projects", "최근 프로젝트"), onClick = { showRecentProjectsDialog(activity) })
                        IdeAction(text = shellLoc(activity, "Recent Files", "최근 파일"), onClick = { showRecentFilesDialog(activity) })
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                }
            }
        } else {
            AndroidView(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color(ide.p.editorBg)),
            factory = { context ->
                LineNumberEditText(context).apply {
                    EditorPaneState.editor = this
                    EditorPaneState.currentFilePath = pathText
                    activity.autoComplete = KotlinAutoComplete(activity, this).apply {
                        host.studioProjectDir?.let { setProjectDir(it) }
                        setCurrentFile(host.studioCurrentFile ?: File(activity.filesDir, pathText))
                    }
                    gravity = android.view.Gravity.TOP or android.view.Gravity.START
                    tag = "loading"
                    setText(fileContent)
                    setSelection(0)
                    scrollTo(0, 0)
                    tag = "editor"
                    text?.let { KotlinHighlighter.highlight(it, highlightPath()) }
                    KotlinHighlighter.attachTo(this, highlightPath(), suppressCheck = { tag == "loading" }) { errors ->
                        val ext = EditorPaneState.currentFilePath.substringAfterLast('.', "").lowercase()
                        if (host.studioAnalysisEngine != null && ext in CompilerCheckedExtensions) {
                            return@attachTo
                        }
                        val newProblems = errors.map { e ->
                            EditorProblem(line = e.line, message = e.message, severity = "ERROR")
                        }
                        val ep: MutableList<EditorProblem> = host.studioEditorProblems
                        ep.clear()
                        ep.addAll(newProblems)
                        
                        // Pass real-time compiler diagnostics to editor gutter markers
                        val editorView = EditorPaneState.editor
                        if (editorView != null) {
                            val errorLineSet = errors.map { it.line }.toSet()
                            editorView.setDiagnostics(errorLineSet, emptySet())
                        }
                    }
                    addTextChangedListener(object : android.text.TextWatcher {
                        override fun beforeTextChanged(s: CharSequence, start: Int, count: Int, after: Int) {}
                        override fun onTextChanged(s: CharSequence, start: Int, before: Int, count: Int) {}
                        override fun afterTextChanged(s: android.text.Editable) {
                            if (tag == "loading") return
                            val text = s.toString()
                            EditorPaneState.content = text
                            onContentChange(text)
                        }
                    })
                }
            },
            update = { view: android.widget.EditText ->
                // Keep autocomplete + diagnostics pointed at the newly selected file.
                EditorPaneState.currentFilePath = pathText
                activity.autoComplete?.setCurrentFile(host.studioCurrentFile ?: File(activity.filesDir, pathText))
                if (view.text.toString() != fileContent) {
                    view.tag = "loading"
                    view.setText(fileContent)
                    view.setSelection(0)
                    view.scrollTo(0, 0)
                    view.tag = "editor"
                    view.text?.let { KotlinHighlighter.highlight(it, highlightPath()) }
                }
            },
        )
        }
    }
}

/** Find / Replace toolbar shown below the editor tab bar. */
@Composable
private fun FindReplaceToolbar(
    searchQuery: String,
    replaceQuery: String,
    searchVisible: Boolean,
    replaceVisible: Boolean,
    onSearchChange: (String) -> Unit,
    onReplaceChange: (String) -> Unit,
    onFindNext: () -> Unit,
    onFindPrev: () -> Unit,
    onReplace: () -> Unit,
    onReplaceAll: () -> Unit,
    onClose: () -> Unit,
    matchCase: Boolean = false,
    onToggleMatchCase: () -> Unit = {},
) {
    val ide = LocalIdeColors.current
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(ide.p.surface))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        if (searchVisible) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Aa", color = if (matchCase) ide.accent else ide.muted, fontSize = 11.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable(onClick = onToggleMatchCase).padding(4.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text(shellLoc(context, "Find", "찾기"), color = ide.textSoft, fontSize = 11.sp)
                Spacer(modifier = Modifier.width(6.dp))
                BasicTextField(
                    value = searchQuery,
                    onValueChange = onSearchChange,
                    maxLines = 1,
                    cursorBrush = SolidColor(ide.accent),
                    textStyle = TextStyle(color = ide.text, fontSize = 12.sp),
                    modifier = Modifier.background(Color(ide.p.editorBg)).weight(1f),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Box(
                    modifier = Modifier.size(26.dp).clickable(onClick = onFindNext),
                    contentAlignment = Alignment.Center,
                ) { Text("↓", color = ide.text, fontSize = 12.sp) }
                Box(
                    modifier = Modifier.size(26.dp).clickable(onClick = onFindPrev),
                    contentAlignment = Alignment.Center,
                ) { Text("↑", color = ide.text, fontSize = 12.sp) }
                Box(
                    modifier = Modifier.size(26.dp).clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) { Text("✕", color = ide.muted, fontSize = 12.sp) }
            }
        }
        if (replaceVisible) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(shellLoc(context, "Replace", "바꾸기"), color = ide.textSoft, fontSize = 11.sp)
                Spacer(modifier = Modifier.width(6.dp))
                BasicTextField(
                    value = searchQuery,
                    onValueChange = onSearchChange,
                    maxLines = 1,
                    cursorBrush = SolidColor(ide.accent),
                    textStyle = TextStyle(color = ide.text, fontSize = 12.sp),
                    modifier = Modifier.background(Color(ide.p.editorBg)).weight(1f),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(shellLoc(context, "with", "다음으로"), color = ide.textSoft, fontSize = 11.sp)
                Spacer(modifier = Modifier.width(6.dp))
                BasicTextField(
                    value = replaceQuery,
                    onValueChange = onReplaceChange,
                    maxLines = 1,
                    cursorBrush = SolidColor(ide.accent),
                    textStyle = TextStyle(color = ide.text, fontSize = 12.sp),
                    modifier = Modifier.background(Color(ide.p.editorBg)).weight(1f),
                )
                Spacer(modifier = Modifier.width(6.dp))
                Box(
                    modifier = Modifier.size(26.dp).clickable(onClick = onReplace),
                    contentAlignment = Alignment.Center,
                ) { Text("✓", color = ide.success, fontSize = 12.sp) }
                Box(
                    modifier = Modifier.size(26.dp).clickable(onClick = onReplaceAll),
                    contentAlignment = Alignment.Center,
                ) { Text("✓✓", color = ide.success, fontSize = 10.sp) }
                Box(
                    modifier = Modifier.size(26.dp).clickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) { Text("✕", color = ide.muted, fontSize = 12.sp) }
            }
        }
    }
}

@Composable
private fun EditorTab(title: String, active: Boolean, dirty: Boolean = false, onClick: () -> Unit, onClose: () -> Unit) {
    val ide = LocalIdeColors.current
    Column(
        modifier = Modifier
            .widthIn(min = 104.dp, max = 220.dp)
            .height(36.dp)
            .background(if (active) Color(ide.p.card) else Color.Transparent)
            .clickable(onClick = onClick),
    ) {
        // Active tab top indicator bar (VS Code style).
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(if (active) ide.accent else Color.Transparent),
        )
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                color = if (active) ide.text else ide.textSoft,
                fontSize = 12.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (dirty) {
                Box(modifier = Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(ide.warning))
                Spacer(modifier = Modifier.width(4.dp))
            }
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clickable(onClick = onClose)
                    .semantics { contentDescription = "Close $title" },
                contentAlignment = Alignment.Center,
            ) {
                Text("×", color = ide.muted, fontSize = 15.sp)
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(if (active) ide.accent else Color.Transparent),
        )
    }
}

@Composable
private fun BottomPanel(
    host: StudioHost,
    pane: String,
    logLines: List<StudioLogLine>,
    problems: List<EditorProblem>,
    height: Dp,
    onHeightChange: (Dp) -> Unit,
    onPaneChange: (String) -> Unit,
    onCollapse: () -> Unit,
    onClearLog: () -> Unit,
) {
    val activity = host.studioActivity
    val ide = LocalIdeColors.current
    val density = LocalDensity.current
    val view = LocalView.current
    var dragging by remember { mutableStateOf(false) }
    // Accumulate the drag delta: detectDragGestures reports the movement since
    // the PREVIOUS event, so subtracting each delta from the original height
    // made the panel spring back on every frame (effectively unresizable).
    var dragHeightPx by remember { mutableStateOf(0f) }
    // pointerInput을 height에 키잉하면 드래그 도중 제스처가 재시작되어
    // 끊긴다 — 최신 높이는 rememberUpdatedState로 읽고 제스처는 Unit 키.
    val currentHeight by rememberUpdatedState(height)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(height)
            .background(Color(ide.p.card)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = {
                            dragging = true
                            dragHeightPx = currentHeight.value * density.density
                            view.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                        },
                        onDragEnd = { dragging = false },
                        onDragCancel = { dragging = false },
                    ) { change, dragAmount ->
                        change.consume()
                        val minPx = 120f * density.density
                        val maxPx = 720f * density.density
                        // dragAmount is a delta, not a distance from the start.
                        dragHeightPx = (dragHeightPx - dragAmount.y).coerceIn(minPx, maxPx)
                        onHeightChange(Dp(dragHeightPx / density.density))
                    }
                }
                .padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // 드래그 핸들 — 터치 영역 24dp
            Box(
                modifier = Modifier
                    .width(72.dp)
                    .height(8.dp)
                    .background(
                        if (dragging) ide.accent else Color(ide.p.divider),
                        RoundedCornerShape(3.dp),
                    ),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .background(Color(ide.p.surface)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BottomPanelTab(
                label = AppLanguage.string(activity, R.string.tab_build),
                active = pane == "buildlog",
                onClick = { onPaneChange("buildlog") },
            )
            BottomPanelTab(
                label = AppLanguage.string(activity, R.string.tab_problems),
                badge = problems.size.takeIf { it > 0 }?.toString(),
                active = pane == "problems",
                onClick = { onPaneChange("problems") },
            )
            BottomPanelTab(
                label = AppLanguage.string(activity, R.string.tab_shell),
                badge = if (host.studioIsBuildRunning) "●" else null,
                active = pane == "terminal",
                onClick = { onPaneChange("terminal") },
            )
            BottomPanelTab(
                label = AppLanguage.string(activity, R.string.tab_logcat),
                active = pane == "logcat",
                onClick = { onPaneChange("logcat") },
            )
            Spacer(modifier = Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clickable(onClick = onCollapse)
                    .semantics { contentDescription = "Close tool window" },
                contentAlignment = Alignment.Center,
            ) {
                Text("×", color = ide.textSoft, fontSize = 18.sp)
            }
        }
        IdeDivider()
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color(ide.p.editorBg)),
        ) {
            when (pane) {
                "terminal" -> TerminalPane(activity = activity)
                "problems" -> ProblemsPane(
                    problems = problems,
                    onProblemFix = { line ->
                        host.studioSelectEditorLine(line)
                        onCollapse()
                    },
                )
                "logcat" -> LogcatPane(activity = activity)
                else -> BuildLogPane(lines = logLines, activity = activity, host = host, onClear = onClearLog)
            }
        }
    }
}

@Composable
private fun BottomPanelTab(
    label: String,
    active: Boolean,
    badge: String? = null,
    onClick: () -> Unit,
) {
    val ide = LocalIdeColors.current
    Column(
        modifier = Modifier
            .width(88.dp)
            .height(34.dp)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                color = if (active) ide.text else ide.textSoft,
                fontSize = 11.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            )
            if (badge != null) {
                Spacer(modifier = Modifier.width(5.dp))
                Box(
                    modifier = Modifier
                        .background(Color(ide.p.errBg), RoundedCornerShape(3.dp))
                        .padding(horizontal = 4.dp, vertical = 1.dp),
                ) {
                    Text(badge, color = ide.error, fontSize = 9.sp)
                }
            }
        }
        Spacer(modifier = Modifier.weight(1f))
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(if (active) ide.accent else Color.Transparent),
        )
    }
}

@Composable
private fun BuildLogPane(lines: List<StudioLogLine>, activity: MainActivity, host: StudioHost, onClear: () -> Unit) {
    val ide = LocalIdeColors.current
    var errorsOnly by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    // advanced_log_level (Settings → Advanced): minimum severity rendered.
    // Severity is inferred from the line colour (error > warning > info > debug).
    val minLevel = EditorSettings.advancedLogLevel(activity) // Verbose/Debug/Info/Warn/Error
    val minRank = when (minLevel) {
        "Debug" -> 1; "Info" -> 2; "Warn" -> 3; "Error" -> 4; else -> 0
    }
    fun rankOf(line: StudioLogLine): Int = when {
        line.color == ide.p.error -> 4
        line.color == ide.p.warning -> 3
        line.color == ide.p.success || line.color == ide.p.info -> 2
        else -> 1
    }
    val showTimestamps = EditorSettings.advancedLogTimestamps(activity)
    // gdf_enabled / gdf_scope (Settings → Gradle): declarative focus narrows
    // the log to lines that matter for the chosen scope — task lines and
    // errors/warnings for "Project", plus everything for "All".
    val gdfOn = EditorSettings.gradleDaemonFilterEnabled(activity)
    val gdfScope = EditorSettings.gradleDaemonFilter(activity)
    val base = lines.filter { rankOf(it) >= minRank }
    val focused = if (gdfOn && gdfScope != "All") {
        base.filter { line ->
            rankOf(line) >= 3 || // errors/warnings always visible
                line.text.startsWith("> Task") ||
                line.text.startsWith("> ") ||
                (gdfScope == "File" && line.text.contains("warning")) ||
                (gdfScope == "Module" && line.text.contains(":"))
        }
    } else base
    val visible = if (errorsOnly) focused.filter { it.color == ide.p.error } else focused
    LaunchedEffect(visible.size) {
        if (visible.isNotEmpty()) listState.animateScrollToItem(visible.lastIndex)
    }
    Column(modifier = Modifier.fillMaxSize().background(Color(ide.p.editorBg))) {
        // Toolbar: build state + copy + clear + stop + errors filter
        Row(
            modifier = Modifier.fillMaxWidth().height(34.dp).background(Color(ide.p.surface)).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (host.studioIsBuildRunning) {
                Box(modifier = Modifier.size(8.dp).clip(RoundedCornerShape(4.dp)).background(ide.warning))
                Spacer(Modifier.width(6.dp))
                Text(shellLoc(activity, "Building…", "빌드 중…"), color = ide.warning, fontSize = 10.sp)
            } else {
                Text(shellLoc(activity, "Idle", "대기"), color = ide.muted, fontSize = 10.sp)
            }
            Spacer(modifier = Modifier.weight(1f))
            Text(shellLoc(activity, "Errors only", "오류만"), color = if (errorsOnly) ide.error else ide.textSoft, fontSize = 10.sp,
                modifier = Modifier.clickable { errorsOnly = !errorsOnly }.padding(6.dp))
            Text(shellLoc(activity, "Copy", "복사"), color = ide.textSoft, fontSize = 10.sp, modifier = Modifier.clickable {
                val text = visible.joinToString("\n") { it.text }
                val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("build_log", text))
                Toast.makeText(activity, shellLoc(activity, "Build log copied", "빌드 로그를 복사했습니다"), Toast.LENGTH_SHORT).show()
            }.padding(6.dp))
            Text(shellLoc(activity, "Clear", "지우기"), color = ide.textSoft, fontSize = 10.sp, modifier = Modifier.clickable(onClick = onClear).padding(6.dp))
            if (host.studioIsBuildRunning) {
                Text(shellLoc(activity, "Stop", "중지"), color = ide.error, fontSize = 10.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.clickable { host.studioStopBuild() }.padding(6.dp))
            }
        }
        if (visible.isEmpty()) {
            Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(
                    text = if (host.studioIsBuildRunning) shellLoc(activity, "Build in progress…", "빌드 진행 중…") else AppLanguage.string(activity, R.string.shell_no_build_output),
                    style = IdeMono.log, color = ide.muted,
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                items(visible.size) { index ->
                    val line = visible[index]
                    // advanced_log_timestamps (Settings → Advanced): prefix a
                    // wall-clock time at which each line arrived.
                    val text = if (showTimestamps) {
                        java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)
                            .format(java.util.Date(line.timestampMs)) + "  " + line.text
                    } else line.text
                    Text(
                        text = text,
                        color = Color(line.color),
                        style = IdeMono.log,
                        modifier = Modifier.padding(bottom = 2.dp),
                    )
                }
                item { Spacer(modifier = Modifier.height(16.dp)) }
            }
        }
    }
}

/**
 * Extra keys for the Termux-style keyboard. [escape] is the byte sequence the
 * PTY receives; keys without one (IME, paste, CTRL, ALT) are handled in-app.
 */
private enum class ExtraKey(val label: String, val escape: String? = null) {
    ESC("ESC", "\u001B"),
    IME("≡"),
    TAB("⇕", "\t"),
    HOME("HOME", "\u001B[H"),
    UP("↑", "\u001B[A"),
    END("END", "\u001B[F"),
    DEL("⌫", "\u007F"),
    PGUP("PGUP", "\u001B[5~"),
    PASTE("⇄"),
    CTRL("CTRL"),
    ALT("ALT"),
    LEFT("←", "\u001B[D"),
    DOWN("↓", "\u001B[B"),
    RIGHT("→", "\u001B[C"),
    PGDN("PGDN", "\u001B[6~"),
}

private val EXTRA_KEY_ROW_1 = listOf(
    ExtraKey.ESC, ExtraKey.IME, ExtraKey.TAB, ExtraKey.HOME, ExtraKey.UP, ExtraKey.DEL, ExtraKey.END, ExtraKey.PGUP,
)
private val EXTRA_KEY_ROW_2 = listOf(
    ExtraKey.PASTE, ExtraKey.CTRL, ExtraKey.ALT, ExtraKey.LEFT, ExtraKey.DOWN, ExtraKey.RIGHT, ExtraKey.PGDN,
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TerminalPane(activity: MainActivity) {
    val ide = LocalIdeColors.current
    val pty = remember { NativePty() }
    var ptyStarted by remember { mutableStateOf(false) }
    var shellError by remember { mutableStateOf<String?>(null) }
    var retryKey by remember { mutableStateOf(0L) }
    // Settings → Terminal: font size and colour scheme. Reading the revision
    // makes the pane recompose as soon as Settings commits, so the new size
    // is visible immediately instead of after an activity restart.
    @Suppress("UNUSED_VARIABLE")
    val settingsRev = EditorPaneState.settingsRevision.value
    val termFontSizeSp = EditorSettings.terminalFontSize(activity)
    val (schemeBg, schemeFg) = EditorSettings.terminalColors(activity)
    val termBg = if (schemeBg.isEmpty()) {
        Color(ide.p.editorBg)
    } else {
        Color(runCatching { android.graphics.Color.parseColor(schemeBg) }.getOrDefault(ide.p.editorBg))
    }
    val termFg2 = if (schemeFg.isEmpty()) {
        ide.text
    } else {
        Color(runCatching { android.graphics.Color.parseColor(schemeFg) }.getOrDefault(0xFFF0F6FC.toInt()))
    }
    // Termux-style latching modifiers: tap CTRL/ALT to arm, the next key
    // (extra key or soft-keyboard letter) combines with it, then it disarms.
    var ctrlLatched by remember { mutableStateOf(false) }
    var altLatched by remember { mutableStateOf(false) }
    val termScope = rememberCoroutineScope()


    var screen by remember { mutableStateOf<com.aide.mobilestudio.terminal.TerminalScreenView?>(null) }
    var screenFrame by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var cursorOn by remember { androidx.compose.runtime.mutableStateOf(true) }
    var scrollBack by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    // True while a command has been sent to the PTY and we're waiting for
    // its output — shows a "running…" indicator so the UI never looks frozen.
    var commandPending by remember { mutableStateOf(false) }

    fun appendOutput(raw: String) {
        // Feed the VT100 emulator directly — it parses ANSI/CSI natively
        // (colors, cursor moves, clear screen), so readline redraws and
        // progress bars render exactly like a real terminal.
        commandPending = false
        // Ubuntu-style localization of common shell messages ("No such file
        // or directory" → "그런 파일이나 디렉터리가 없습니다"). Off-switchable
        // in Settings → Terminal; never touches AI tool output (only the view).
        val shown = if (EditorSettings.shellTranslateMessages(activity)) {
            ShellMessageTranslator.translate(activity, raw)
        } else raw
        screen?.emulator?.processString(shown)
        screenFrame++
    }

    // Start (or restart) the PTY shell. Retry bumps [retryKey]; the previous
    // session is closed on dispose so no orphan survives a retry.
    DisposableEffect(retryKey) {
        val cwd = activity.studioProjectDir ?: activity.filesDir
        val env = ShellEnvironment.buildToolEnvironment(activity, cwd).toMutableMap()
        env["TERM"] = "xterm-256color"
        env["HOME"] = activity.filesDir.absolutePath
        // The drawing layer is Compose, but the VT100 parser lives in
        // TerminalScreenView's emulator — instantiate it (detached, never
        // attached) so the emulator that Canvas paints and the PTY that feeds
        // it are actually the same object. Without this the terminal stays a
        // black screen: no prompt, no cursor, no output.
        if (screen == null) {
            val view = TerminalScreenView(activity)
            view.emulator.onScreenUpdate = { screenFrame++ }
            screen = view
        }
        val ok = pty.start("/system/bin/sh", cwd.absolutePath, env)
        if (ok) {
            ptyStarted = true
            shellError = null
            termScope.launch(Dispatchers.IO) {
                while (pty.isAlive()) {
                    val chunk = pty.read()
                    if (chunk != null) {
                        withContext(Dispatchers.Main) { appendOutput(chunk) }
                    } else {
                        Thread.sleep(30)
                    }
                }
                val code = pty.getExitCode()
                withContext(Dispatchers.Main) {
                    if (shellError == null) {
                        appendOutput("\n[shell exited (code $code)]\n")
                    }
                }
            }
        } else {
            shellError = "PTY unavailable — the terminal_pty library failed to load"
        }
        onDispose {
            runCatching { pty.close() }
        }
    }

    fun writeToShell(text: String) {
        if (!ptyStarted) return
        runCatching { pty.write(text) }
    }

    /** CTRL/ALT modification of an arbitrary key sequence. */
    fun applyModifiers(seq: String, ctrl: Boolean, alt: Boolean): String {
        var out = seq
        if (ctrl) {
            // Arrow/function sequences: CSI parameter 5 (xterm ctrl-arrow).
            if (out.startsWith("\u001B[")) {
                out = when {
                    out.endsWith("~") -> out.dropLast(1) + ";5~"
                    out.endsWith("H") || out.endsWith("F") -> out.dropLast(1) + ";5" + out.last()
                    else -> out.dropLast(1) + "5" + out.last()
                }
            } else if (out.length == 1) {
                out = (out[0].code and 0x1f).toChar().toString()
            }
        }
        if (alt) {
            out = "\u001B" + out
        }
        return out
    }

    fun sendExtraKey(key: ExtraKey) {
        when (key) {
            ExtraKey.CTRL -> { ctrlLatched = !ctrlLatched; return }
            ExtraKey.ALT -> { altLatched = !altLatched; return }
            ExtraKey.IME -> {
                val imm = activity.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
                imm?.toggleSoftInput(0, 0)
                return
            }
            ExtraKey.PASTE -> {
                val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                val text = cm?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                if (text.isNotEmpty()) {
                    writeToShell(text)
                    if (text.contains('\n') || text.contains('\r')) commandPending = true
                }
                return
            }
            else -> {
                val seq = applyModifiers(key.escape.orEmpty(), ctrlLatched, altLatched)
                writeToShell(seq)
                ctrlLatched = false
                altLatched = false
            }
        }
    }

    /** CTRL+letter / ALT+letter typed on the soft keyboard go to the shell. */
    fun sendModifiedChar(c: Char) {
        writeToShell(applyModifiers(c.toString(), ctrlLatched, altLatched))
        ctrlLatched = false
        altLatched = false
    }

    // --- tools package manager (`tools install …`), handled in-app ---------
    fun printLine(text: String) {
        appendOutput("$text\n")
    }

    fun handleToolsCommand(cmd: String): Boolean {
        val parts = cmd.trim().split("\\s+".toRegex())
        if (parts.firstOrNull()?.lowercase() != "tools") return false
        printLine("$ $cmd")
        when {
            parts.size == 1 || parts.getOrNull(1) == "help" -> {
                printLine("Usage:")
                printLine("  tools list                     — show available tools")
                printLine("  tools installed                — GitHub-installed tools")
                printLine("  tools install <name>           — install a bundled tool (tree, jq, htop, …)")
                printLine("  tools install <owner>/<repo>   — install latest release from a GitHub repo")
                printLine("  tools install <owner>/<repo>@<tag>")
            }
            parts.getOrNull(1) == "list" -> {
                for ((name, desc, installed) in RuntimeToolsInstaller.listTools(activity)) {
                    printLine("  ${if (installed) "[x]" else "[ ]"} $name — $desc")
                }
                printLine("  tool install <clangd|clang|lld|cling> — clang toolchain")
            }
            parts.getOrNull(1) == "installed" -> {
                val gh = RuntimeToolsInstaller.installedFromGitHub(activity)
                if (gh.isEmpty()) printLine("  (none)")
                else gh.forEach { printLine("  $it") }
            }
            parts.getOrNull(1) == "install" -> {
                val target = parts.getOrNull(2)?.trim().orEmpty()
                if (target.isEmpty()) {
                    printLine("tools install: missing argument (name or owner/repo)")
                    return true
                }
                val ghSpec = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+(@\\S+)?$").find(target) != null
                // gh_enabled (Settings → Integration): GitHub-repo installs are
                // gated so an offline/private setup isn't surprised by network
                // calls.
                if (ghSpec && !EditorSettings.gitHubEnabled(activity)) {
                    printLine("GitHub integration is disabled (Settings → Integration → gh_enabled)")
                    return true
                }
                termScope.launch(Dispatchers.IO) {
                    val ok = if (ghSpec) {
                        RuntimeToolsInstaller.installFromGitHub(activity, target) { msg ->
                            activity.runOnUiThread { printLine("  $msg") }
                        }
                    } else {
                        RuntimeToolsInstaller.installTool(activity, target) { msg ->
                            activity.runOnUiThread { printLine("  $msg") }
                        }
                    }
                    activity.runOnUiThread {
                        printLine(if (ok) "[OK] $target installed" else "[FAIL] $target install failed")
                    }
                }
            }
            else -> printLine("tools: unknown subcommand '${parts[1]}' (try: tools help)")
        }
        return true
    }

    // --- Built-in tool commands (not sent to /system/bin/sh) ----------------
    fun handleBuiltinCommand(cmd: String): Boolean {
        if (handleToolsCommand(cmd)) return true

        if (cmd.startsWith("tool install ")) {
            val toolName = cmd.substringAfter("tool install ").trim()
            printLine("$ $cmd")
            DownloadCenter.installTool(toolName, activity) { success ->
                printLine(if (success) "[OK] $toolName installed" else "[FAIL] $toolName install failed")
            }
                return true
        }

        // <toolName> --version  or  <toolName> -version
        val versionMatch = Regex("^(java|clang|clangd|clang-tidy|lld|cling)(?: --version| -version)\\s*$").find(cmd)
        if (versionMatch != null) {
            val toolName = versionMatch.groupValues[1]
            printLine("$ $cmd")
            activity.studioScope.launch(Dispatchers.IO) {
                val result = NativeToolRunner.runToolVersion(toolName)
                withContext(Dispatchers.Main) {
                    printLine(result.trimEnd())
                }
            }
                return true
        }

        return false
    }

    fun sendQuickCommand(cmd: String) {
        if (handleBuiltinCommand(cmd)) return
        commandPending = true
        appendOutput("$ $cmd\n")
        writeToShell(cmd + "\n")
    }

    Column(modifier = Modifier.fillMaxSize().background(Color(ide.p.editorBg))) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(34.dp)
                .background(Color(ide.p.surface))
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            QuickCommandChip(label = "pwd", cmd = "pwd", onClick = { sendQuickCommand("pwd") })
            QuickCommandChip(label = "ls", cmd = "ls -la", onClick = { sendQuickCommand("ls -la") })
            QuickCommandChip(label = "whoami", cmd = "whoami", onClick = { sendQuickCommand("whoami") })
            QuickCommandChip(label = "tools list", cmd = "tools list", onClick = { sendQuickCommand("tools list") })
            QuickCommandChip(label = "java", cmd = "java --version", onClick = { sendQuickCommand("java --version") })
            QuickCommandChip(label = "gradle", cmd = "gradle --version", onClick = { sendQuickCommand("gradle --version") })
            QuickCommandChip(label = "clang", cmd = "clang --version", onClick = { sendQuickCommand("clang --version") })
            QuickCommandChip(label = "clangd", cmd = "clangd --version", onClick = { sendQuickCommand("clangd --version") })
            QuickCommandChip(label = "cling", cmd = "cling --version", onClick = { sendQuickCommand("cling --version") })
            QuickCommandChip(label = "lld", cmd = "lld --version", onClick = { sendQuickCommand("lld --version") })
            QuickCommandChip(label = "python", cmd = "python --version", onClick = { sendQuickCommand("python --version") })
        }
        IdeDivider()
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(termBg),
        ) {
            if (shellError != null) {
                val error = shellError!!
                Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        text = AppLanguage.string(activity, R.string.shell_error_title),
                        color = ide.error,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = error,
                        color = ide.textSoft,
                        fontSize = 12.sp,
                        style = IdeMono.terminal,
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Box(
                        modifier = Modifier
                            .clickable { shellError = null; retryKey++ }
                            .background(Color(ide.p.surface2), RoundedCornerShape(4.dp))
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Text(shellLoc(activity, "Retry", "다시 시도"), color = ide.accent, fontSize = 12.sp)
                    }
                }
            } else {
                // Termux-style VT100 screen: colors, cursor, scrollback via the
                // in-repo TerminalEmulator — rendered with PURE Compose Canvas
                // (no interop View: an AndroidView here blanked all sibling
                // Compose drawing on some devices).
                val copyOnSelect = EditorSettings.terminalCopyOnSelect(activity)
                val pasteOnMiddle = EditorSettings.terminalPasteOnMiddle(activity)
                LaunchedEffect(Unit) {
                    while (true) {
                        kotlinx.coroutines.delay(530)
                        cursorOn = !cursorOn
                    }
                }
                val density = androidx.compose.ui.platform.LocalDensity.current
                val cellPx = with(density) { (termFontSizeSp.dp * 0.62f).toPx() }
                val linePx = with(density) { (termFontSizeSp.dp * 1.35f).toPx() }
                val textMeasurer = androidx.compose.ui.text.rememberTextMeasurer()
                val textStyle = IdeMono.terminal.copy(color = termFg2, fontSize = termFontSizeSp.sp)

                fun emulate(raw: String) {
                    screen?.emulator?.processString(raw)
                    screenFrame++
                }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(copyOnSelect, pasteOnMiddle) {
                            detectTapGestures(
                                onTap = { scrollBack = 0 },
                                onLongPress = if (copyOnSelect) {
                                    {
                                        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                        val text = screen?.textSnapshot().orEmpty()
                                        cm.setPrimaryClip(android.content.ClipData.newPlainText("terminal", text))
                                        Toast.makeText(activity, shellLoc(activity, "Terminal copied", "터미널 내용을 복사했습니다"), Toast.LENGTH_SHORT).show()
                                    }
                                } else null,
                                onDoubleTap = if (pasteOnMiddle) {
                                    {
                                        val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                        val text = cm?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                                        if (text.isNotEmpty()) writeToShell(text)
                                    }
                                } else null,
                            )
                        }
                        .pointerInput(Unit) {
                            detectVerticalDragGestures { _, dy ->
                                val back = screen?.emulator?.getScrollBackSize() ?: 0
                                if (back > 0) {
                                    val lines = (dy / linePx).toInt()
                                    if (lines != 0) scrollBack = (scrollBack - lines).coerceIn(0, back)
                                }
                            }
                        }
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        // Grid dimensions follow the canvas size.
                        val cols = (size.width / cellPx).toInt().coerceIn(20, 300)
                        val rows = (size.height / linePx).toInt().coerceIn(5, 120)
                        val emu = screen?.emulator
                        if (emu != null && (emu.getCols() != cols || emu.getRows() != rows)) {
                            emu.resize(cols, rows)
                            runCatching { pty.resize(cols, rows) }
                        }
                        drawRect(color = termBg)
                        if (emu == null) return@Canvas
                        val back = emu.getScrollBackSize()
                        val scroll = scrollBack.coerceIn(0, back)
                        var screenRow = 0
                        var y = 0f
                        while (y < size.height && screenRow < rows) {
                            val cells: List<com.aide.mobilestudio.terminal.TerminalEmulator.Cell> =
                                if (scroll > 0 && screenRow == 0) {
                                    // History view: draw from the scrollback.
                                    // Never draw more lines than actually fit
                                    // on the canvas (a tiny pane must not
                                    // render rows past its bottom edge).
                                    val end = back - scroll
                                    val count = ((size.height - y) / linePx).toInt().coerceIn(1, rows)
                                    for (i in (end - count).coerceAtLeast(0) until end) {
                                        drawRow(emu.getScrollBackLine(i), y + (i - (end - count)) * linePx, textMeasurer, textStyle, cellPx, linePx)
                                    }
                                    break
                                } else {
                                    emu.getLine(screenRow)
                                }
                            drawRow(cells, y, textMeasurer, textStyle, cellPx, linePx)
                            // Blinking block cursor on the live screen.
                            if (scroll == 0 && cursorOn && screenRow == emu.getCursorRow()) {
                                drawRect(
                                    color = androidx.compose.ui.graphics.Color(0x5580C0F5),
                                    topLeft = androidx.compose.ui.geometry.Offset(emu.getCursorCol() * cellPx, y),
                                    size = androidx.compose.ui.geometry.Size(cellPx, linePx),
                                )
                            }
                            screenRow++
                            y += linePx
                        }
                    }
                    if (commandPending) {
                        Box(
                            modifier = Modifier.fillMaxSize().background(Color(ide.p.surface).copy(alpha = 0.35f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.Center,
                            ) {
                                CircularProgressIndicator(color = ide.accent)
                                Text(
                                    text = shellLoc(activity, "Running command…", "명령 실행 중…"),
                                    color = ide.text,
                                    fontSize = 13.sp,
                                    style = IdeMono.terminal,
                                )
                            }
                        }
                    }
                }
                if (!ptyStarted) {
                    Box(
                        modifier = Modifier.fillMaxSize(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(shellLoc(activity, "Loading shell…", "셸 불러오는 중…"), color = ide.textSoft, fontSize = 12.sp, style = IdeMono.terminal)
                    }
                }
            }

            // Direct input layer: an invisible text field covers the terminal so
            // the soft keyboard types straight into the PTY while the shell
            // itself stays the only thing the user sees (its own cursor blinks
            // inside the Canvas). Every change/backspace is forwarded as input.
            if (ptyStarted && shellError == null) {
                var typedSoFar by remember { mutableStateOf("") }
                BasicTextField(
                    value = typedSoFar,
                    onValueChange = { next ->
                        // Keep the IME composing session alive so the same
                        // character can be typed repeatedly and backspace works.
                        val added = next.substring(typedSoFar.length.coerceAtMost(next.length))
                        if (added.isNotEmpty()) {
                            writeToShell(added)
                            // Enter arrives as a newline in the IME delta: show
                            // the running overlay until the shell answers.
                            if (added.contains('\n') || added.contains('\r')) commandPending = true
                        }
                        val deleted = typedSoFar.length - next.length
                        if (deleted > 0) repeat(deleted) { writeToShell("\u007F") }
                        typedSoFar = next
                    },
                    textStyle = IdeMono.terminal.copy(color = Color.Transparent),
                    cursorBrush = SolidColor(Color.Transparent),
                    singleLine = false,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }

        // Termux-style extra keys (modifiers latch, arrows move the cursor). Del
        // reaches the shell too (the soft keyboard's backspace never
        // reaches an empty invisible text field).
        ExtraKeysRow(EXTRA_KEY_ROW_1, ctrlLatched, altLatched) { sendExtraKey(it) }
        Spacer(Modifier.height(3.dp))
        ExtraKeysRow(EXTRA_KEY_ROW_2, ctrlLatched, altLatched) { sendExtraKey(it) }
    }
}


/** Draws one terminal row with run-merged styled spans into the Canvas. */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawRow(
    cells: List<com.aide.mobilestudio.terminal.TerminalEmulator.Cell>,
    y: Float,
    textMeasurer: androidx.compose.ui.text.TextMeasurer,
    baseStyle: androidx.compose.ui.text.TextStyle,
    cellPx: Float,
    linePx: Float,
) {
    val defaultBg = com.aide.mobilestudio.terminal.TerminalEmulator.DEFAULT_BG
    var col = 0
    while (col < cells.size) {
        val cell = cells[col]
        var end = col
        while (
            end < cells.size &&
            cells[end].fg == cell.fg && cells[end].bg == cell.bg &&
            cells[end].bold == cell.bold && cells[end].underline == cell.underline &&
            cells[end].reverse == cell.reverse
        ) end++
        val text = buildString {
            for (i in col until end) append(cells[i].char)
        }.trimEnd()
        if (text.isNotEmpty()) {
            val x = col * cellPx
            val bg = cell.effectiveBg
            if (bg != defaultBg) drawRect(
                color = androidx.compose.ui.graphics.Color(bg),
                topLeft = androidx.compose.ui.geometry.Offset(x, y),
                size = androidx.compose.ui.geometry.Size((end - col) * cellPx, linePx),
            )
            // drawText derives Constraints(maxWidth = size.width - topLeft.x,
            // maxHeight = size.height - topLeft.y) internally; the last
            // partially visible row (and scrollback rows past the bottom) can
            // push topLeft past the canvas edge, producing maxHeight(-2) →
            // IllegalArgumentException. Skip cells with no room left and pass
            // the remaining area explicitly for the boundary rows.
            val topY = y + (linePx - baseStyle.fontSize.toPx()) / 2f
            val maxW = (size.width - x).toInt().coerceAtLeast(0)
            val maxH = (size.height - topY).toInt().coerceAtLeast(0)
            if (maxW > 0 && maxH > 0) {
                clipRect(
                    left = x,
                    top = topY,
                    right = x + maxW,
                    bottom = topY + maxH,
                ) {
                    drawText(
                        textMeasurer = textMeasurer,
                        text = text,
                        style = baseStyle.copy(
                            color = androidx.compose.ui.graphics.Color(cell.effectiveFg),
                            fontWeight = if (cell.bold) androidx.compose.ui.text.font.FontWeight.Bold else androidx.compose.ui.text.font.FontWeight.Normal,
                            textDecoration = if (cell.underline) androidx.compose.ui.text.style.TextDecoration.Underline else null,
                        ),
                        topLeft = androidx.compose.ui.geometry.Offset(x, topY),
                    )
                }
            }
        }
        col = end
    }
}

/** One row of Termux-style extra keys, each key equal width. */
@Composable
private fun ExtraKeysRow(
    keys: List<ExtraKey>,
    ctrlLatched: Boolean,
    altLatched: Boolean,
    onKey: (ExtraKey) -> Unit,
) {
    val ide = LocalIdeColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(3.dp),
    ) {
        for (key in keys) {
            val latched = (key == ExtraKey.CTRL && ctrlLatched) || (key == ExtraKey.ALT && altLatched)
            // Palette ints throughout: ide.accent / ide.textSoft are Compose
            // Colors and mixing them with the palette ints in one expression
            // fails to infer a common type.
            val bg = if (latched) ide.p.accent else ide.p.surface2
            val fg = if (latched) ide.p.bg else ide.p.textSoft
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(30.dp)
                    .clickable { onKey(key) }
                    .background(Color(bg), RoundedCornerShape(5.dp))
                    .border(0.5.dp, ide.border, RoundedCornerShape(5.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = key.label,
                    fontSize = 10.sp,
                    color = Color(fg),
                    fontFamily = FontFamily.Monospace,
                    fontWeight = if (latched) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Chip button that sends a quick command to the terminal. */
@Composable
private fun QuickCommandChip(
    label: String,
    cmd: String,
    onClick: () -> Unit,
) {
    val ide = LocalIdeColors.current
    Box(
        modifier = Modifier
            .clickable(onClick = onClick)
            .background(Color(ide.p.surface2), RoundedCornerShape(6.dp))
            .border(0.5.dp, ide.border, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = IdeMono.path,
            color = ide.text,
            fontSize = 10.sp,
        )
    }
}

@Composable
private fun DownloadManagerWindow(
    activity: MainActivity,
    onDismiss: () -> Unit,
) {
    val task = DownloadCenter.state.value
    val context: Context = LocalContext.current
    val ide = LocalIdeColors.current

    // JDK 설치 선택 상태 (다운로더 팝업 전용)
    val selectedJdkVersions by remember { mutableStateOf(mutableSetOf<String>()) }

    // CONFIRM 다이얼로그 내 JDK 선택 상태 (빌드 시 JDK 누락 다이얼로그 전용)
    val selectedConfirmJdkVersions by remember { mutableStateOf(mutableSetOf<String>()) }

    Box(
        // advanced_disable_shadows (Settings → Advanced): lighter overlay
        // scrim — the flat-IDE look keeps cards shadowless already.
        modifier = Modifier.fillMaxSize().background(
            Color(if (EditorSettings.disableShadows(activity)) 0x66000000 else 0x99000000),
        ),
        contentAlignment = Alignment.Center,
    ) {
        Card(
            modifier = Modifier.width(460.dp).height(IntrinsicSize.Min),
            colors = CardDefaults.cardColors(containerColor = Color(ide.p.card)),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            shape = RoundedCornerShape(8.dp),
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (task == null) AppLanguage.string(activity, R.string.downloader_title)
                        else AppLanguage.string(activity, R.string.downloader_downloading).replace("%s", task.label),
                        color = ide.text,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    IconButton(onClick = {
                        if (task != null && task.status == DownloadCenter.Status.CONFIRM) DownloadCenter.decline()
                        else if (task != null && task.status == DownloadCenter.Status.DOWNLOADING) DownloadCenter.cancel()
                        onDismiss()
                    }) { Text("×", color = ide.textSoft, fontSize = 20.sp) }
                }
                Divider(color = ide.divider, modifier = Modifier.padding(vertical = 12.dp))

                if (task == null) {
                    // ─── JDK 빠른 설치 섹션 ───
                    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(text = shellLoc(activity, "Quick JDK install", "JDK 빠른 설치"), color = ide.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(text = shellLoc(activity, "Select the JDK version(s) to install.", "설치할 JDK 버전을 선택하세요."), color = ide.textSoft, fontSize = 11.sp)
                        Spacer(modifier = Modifier.height(12.dp))

                        val jdkVersions = listOf("17", "21")
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            jdkVersions.forEach { ver ->
                                val checked = selectedJdkVersions.contains(ver)
                                Row(modifier = Modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = { isChecked: Boolean ->
                                            if (isChecked) selectedJdkVersions.add(ver)
                                            else selectedJdkVersions.remove(ver)
                                        }
                                    )
                                    Text(text = "JDK $ver", color = ide.text, fontSize = 13.sp)
                                }
                                Spacer(modifier = Modifier.width(12.dp))
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Button(
                                onClick = {
                                    if (selectedJdkVersions.isEmpty()) {
                                        activity.runOnUiThread {
                                            android.widget.Toast.makeText(activity, shellLoc(activity, "Select at least one JDK version", "JDK 버전을 하나 이상 선택하세요."), android.widget.Toast.LENGTH_SHORT).show()
                                        }
                                    } else {
                                        val toInstall = selectedJdkVersions.toList()
                                        selectedJdkVersions.clear()
                                        onDismiss()
                                        installJdkVersionsSequentially(activity, toInstall, 0)
                                    }
                                },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = ide.success)
                            ) { Text(AppLanguage.string(activity, R.string.yes), color = Color.White, fontWeight = FontWeight.Bold) }

                            Button(
                                onClick = { selectedJdkVersions.clear() },
                                modifier = Modifier.weight(1f),
                                colors = ButtonDefaults.buttonColors(containerColor = ide.error)
                            ) { Text(shellLoc(activity, "Clear", "지우기"), color = Color.White, fontWeight = FontWeight.Bold) }
                        }
                    }
                } else {
                    val t: DownloadCenter.Task = task
                    when (t.status) {
                        DownloadCenter.Status.CONFIRM -> {
                            Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                                val totalMB = if (t.totalBytes > 0) "${(t.totalBytes / (1024 * 1024)).toString()} MB" else shellLoc(activity, "Unknown size", "크기 알 수 없음")
                                Text(text = AppLanguage.string(activity, R.string.downloader_file_size).replace("%s", totalMB), color = ide.text, fontSize = 14.sp)
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(text = AppLanguage.string(activity, R.string.downloader_confirm_title), color = ide.textSoft, fontSize = 13.sp)
                                Spacer(modifier = Modifier.height(8.dp))

                                // JDK 버전 선택 체크박스 (빌드 시 JDK 누락 시 표시)
                                if (t.jdkVersionChoices != null && t.jdkVersionChoices.isNotEmpty()) {
                                    Text(text = shellLoc(activity, "Select the JDK version(s) to install.", "설치할 JDK 버전을 선택하세요."), color = ide.textSoft, fontSize = 11.sp)
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                        t.jdkVersionChoices.forEach { ver ->
                                            val checked = selectedConfirmJdkVersions.contains(ver)
                                            Row(modifier = Modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Checkbox(
                                                    checked = checked,
                                                    onCheckedChange = { isChecked: Boolean ->
                                                        if (isChecked) selectedConfirmJdkVersions.add(ver)
                                                        else selectedConfirmJdkVersions.remove(ver)
                                                    }
                                                )
                                                Text(text = "JDK $ver", color = ide.text, fontSize = 13.sp)
                                            }
                                            Spacer(modifier = Modifier.width(12.dp))
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(12.dp))
                                }

                                Text(text = AppLanguage.string(activity, R.string.downloader_confirm_message).replace("%s", t.label.lowercase()), color = ide.error, fontSize = 11.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
                                Spacer(modifier = Modifier.height(16.dp))
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Button(
                                        onClick = {
                                            if (t.jdkVersionChoices != null && t.jdkVersionChoices.isNotEmpty() && selectedConfirmJdkVersions.isEmpty()) {
                                                activity.runOnUiThread {
                                                    android.widget.Toast.makeText(activity, shellLoc(activity, "Select at least one JDK version", "JDK 버전을 하나 이상 선택하세요."), android.widget.Toast.LENGTH_SHORT).show()
                                                }
                                            } else {
                                                DownloadCenter.approve(selectedConfirmJdkVersions.toList())
                                            }
                                        },
                                        modifier = Modifier.weight(1f),
                                        colors = ButtonDefaults.buttonColors(containerColor = ide.success)
                                    ) { Text(AppLanguage.string(activity, R.string.yes), color = Color.White, fontWeight = FontWeight.Bold) }
                                    Button(onClick = { DownloadCenter.decline(); onDismiss() }, modifier = Modifier.weight(1f), colors = ButtonDefaults.buttonColors(containerColor = ide.error)) { Text(AppLanguage.string(activity, R.string.no), color = Color.White, fontWeight = FontWeight.Bold) }
                                }
                            }
                        }
                        DownloadCenter.Status.DOWNLOADING -> {
                            val percent = t.percent
                            val downloadedMB = t.downloadedBytes / (1024 * 1024)
                            val totalMB = if (t.totalBytes > 0) t.totalBytes / (1024 * 1024) else 0L
                            // 속도/ETA는 DownloadCenter에서 각각 0.5s/1s 스로틀된
                            // 이동평균 값으로만 상태에 올라온다 — UI는 표시만 담당.
                            val speedText = DownloadFormat.speed(t.speedBytesPerSec)
                            val etaText = t.etaSeconds?.let { DownloadFormat.eta(activity, it) }
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Box(modifier = Modifier.fillMaxWidth().height(14.dp).background(Color(ide.p.surface2)).clip(RoundedCornerShape(7.dp))) {
                                    Box(modifier = Modifier.fillMaxWidth(percent.toFloat() / 100f).fillMaxHeight().background(ide.accent).clip(RoundedCornerShape(7.dp)))
                                }
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    val progressText = if (totalMB > 0) "${downloadedMB} MB / ${totalMB} MB (${percent}%)" else "${downloadedMB} MB / ? (${percent}%)"
                                    Text(text = progressText, color = ide.text, fontSize = 12.sp)
                                    // Single unit only: the formatter carries
                                    // KB/s or MB/s; the old code appended a
                                    // second "MB/s" on top of the resource
                                    // string ("12 MB/s MB/s").
                                    if (t.speedBytesPerSec > 0) Text(
                                        text = speedText + (etaText?.let { "  ·  $it ${AppLanguage.string(activity, R.string.downloader_eta_left)}" } ?: ""),
                                        color = ide.info,
                                        fontSize = 12.sp,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                }
                                if (t.message.isNotBlank()) { Text(text = t.message, color = ide.textSoft, fontSize = 11.sp, modifier = Modifier.fillMaxWidth()) }
                                if (t.stageDetail.isNotBlank()) {
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Text(
                                        text = t.stageDetail,
                                        color = ide.info,
                                        fontSize = 10.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                                if (t.detailLog.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(4.dp))
                                    val recent = t.detailLog.takeLast(5).joinToString("\n")
                                    Text(
                                        text = recent,
                                        color = ide.muted,
                                        fontSize = 9.sp,
                                        fontFamily = FontFamily.Monospace,
                                        maxLines = 6,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .heightIn(max = 92.dp)
                                            .verticalScroll(rememberScrollState()),
                                    )
                                }
                                Spacer(modifier = Modifier.height(16.dp))
                                Button(onClick = { DownloadCenter.cancel() }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = ide.error)) { Text(AppLanguage.string(activity, R.string.action_cancel), color = Color.White, fontWeight = FontWeight.Bold) }
                            }
                        }
                        DownloadCenter.Status.DONE, DownloadCenter.Status.FAILED, DownloadCenter.Status.CANCELLED -> {
                            val iconText: String
                            val iconColor: Color
                            val title: String
                            when (t.status) {
                                DownloadCenter.Status.DONE -> { iconText = "✓"; iconColor = ide.success; title = shellLoc(activity, "Download Complete", "다운로드 완료") }
                                DownloadCenter.Status.FAILED -> { iconText = "✗"; iconColor = ide.error; title = shellLoc(activity, "Download Failed", "다운로드 실패") }
                                else -> { iconText = "⊘"; iconColor = ide.muted; title = shellLoc(activity, "Download Cancelled", "다운로드 취소됨") }
                            }
                            Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(text = iconText, color = iconColor, fontSize = 48.sp, fontWeight = FontWeight.Bold)
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(text = title, color = iconColor, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                Spacer(modifier = Modifier.height(4.dp))
                                if (t.message.isNotBlank()) { Text(text = t.message, color = ide.muted, fontSize = 13.sp, textAlign = TextAlign.Center) }
                                Spacer(modifier = Modifier.height(16.dp))
                                Button(onClick = { onDismiss() }, modifier = Modifier.width(120.dp)) { Text(AppLanguage.string(activity, R.string.close), color = Color.White) }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
                if (task != null && task.status !in listOf(DownloadCenter.Status.DONE, DownloadCenter.Status.FAILED, DownloadCenter.Status.CANCELLED)) {
                    Button(onClick = { onDismiss() }, modifier = Modifier.width(120.dp)) { Text(AppLanguage.string(activity, R.string.close), color = Color.White) }
                }
            }
        }
    }
}

/** Installs the selected JDK versions one at a time from the Downloader popup.
 *  Uses DownloadCenter so progress shows inside the DownloadManager popup
 *  instead of a separate DownloadTask dialog. */
private fun installJdkVersionsSequentially(activity: MainActivity, versions: List<String>, index: Int) {
    if (index >= versions.size) return
    val ver = versions[index]
    val toolchain = ToolchainManager(activity)
    val url = toolchain.downloadUrl(ToolchainManager.Kind.JDK, ver) ?: run {
        activity.runOnUiThread { android.widget.Toast.makeText(activity, shellLoc(activity, "No download URL for JDK $ver", "JDK $ver 다운로드 URL이 없습니다"), android.widget.Toast.LENGTH_SHORT).show() }
        installJdkVersionsSequentially(activity, versions, index + 1)
        return
    }
    val targetDir = File(toolchain.kindDir(ToolchainManager.Kind.JDK), ver)
    if (targetDir.exists()) {
        activity.runOnUiThread { android.widget.Toast.makeText(activity, shellLoc(activity, "JDK $ver already installed", "JDK ${ver}이(가) 이미 설치되어 있습니다"), android.widget.Toast.LENGTH_SHORT).show() }
        installJdkVersionsSequentially(activity, versions, index + 1)
        return
    }

    val totalBytes = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "HEAD"
            connectTimeout = 15_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            connect()
        }
        val length = conn.contentLengthLong
        conn.disconnect()
        length
    }.getOrDefault(-1L)

    activity.lifecycleScope.launch(Dispatchers.IO) {
        val approved = DownloadCenter.confirm("JDK $ver", url, targetDir.absolutePath, "jdk-$ver-android-arm64.tar.gz", totalBytes)
        if (!approved) {
            activity.runOnUiThread { installJdkVersionsSequentially(activity, versions, index + 1) }
            return@launch
        }
        activity.runOnUiThread {
            DownloadCenter.begin("JDK $ver", url, targetDir.absolutePath, "jdk-$ver-android-arm64.tar.gz", totalBytes)
        }

        try {
            DownloadTask.downloadAndExtract(url, targetDir, ToolchainDownloadService.MODE_TOOLCHAIN, ToolchainManager.Kind.JDK, ver) { progress, text ->
                activity.runOnUiThread {
                    val downloaded = if (totalBytes > 0) (progress.toLong() * totalBytes / 100).coerceAtLeast(0L) else progress.toLong()
                    DownloadCenter.progress(downloaded, totalBytes)
                    DownloadCenter.stage(text)
                }
            }
            activity.runOnUiThread {
                DownloadCenter.done("JDK $ver installed")
                installJdkVersionsSequentially(activity, versions, index + 1)
            }
        } catch (e: Exception) {
            activity.runOnUiThread {
                DownloadCenter.fail(e.message ?: "Install failed")
                installJdkVersionsSequentially(activity, versions, index + 1)
            }
        }
    }
}

private data class StudioMenuItem(val label: String, val action: String = "", val shortcut: String = "", val divider: Boolean = false, val subItems: List<StudioMenuItem> = emptyList())
private data class StudioMenu(val label: String, val items: List<StudioMenuItem>)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TopMenuBar(
    activity: Activity,
    projectName: String,
    onOpenDrawer: () -> Unit,
    onRun: () -> Unit,
    isBuilding: Boolean = false,
    onStop: () -> Unit = {},
    onOpenSettings: () -> Unit,
    onAction: (String) -> Unit,
    showPreview: Boolean = false,
    onPreview: () -> Unit = {},
) {
    val menus = remember(activity) {
        val tr = { key: Int -> AppLanguage.string(activity, key) }
        listOf(
            StudioMenu(tr(R.string.menu_file), listOf(
                StudioMenuItem("New", "", subItems = listOf(
                    StudioMenuItem("Project...", "new_project"),
                    StudioMenuItem("File...", "new_file"),
                    StudioMenuItem("Folder...", "new_folder"),
                )),
                StudioMenuItem("Open Project...", "open_project"),
                StudioMenuItem("Recent Projects", "recent_projects"),
                StudioMenuItem("Recent Files", "recent_files"),
                StudioMenuItem("", divider = true),
                StudioMenuItem("Save", "save", "Ctrl+S"),
                StudioMenuItem("Save All", "save_all"),
                StudioMenuItem("Close Tab", "close_tab", "Ctrl+W"),
                StudioMenuItem("", divider = true),
                StudioMenuItem("Settings...", "settings", "Ctrl+Alt+S"),
                StudioMenuItem("", divider = true),
                StudioMenuItem("", divider = true),
                StudioMenuItem("Project Statistics", "project_stats"),
                StudioMenuItem("Take Screenshot", "screenshot"),
                StudioMenuItem("Launch Emulator", "launch_emulator"),
                StudioMenuItem("Exit", "exit"),
            )),
            StudioMenu(tr(R.string.menu_edit), listOf(
                StudioMenuItem("Undo", "undo", "Ctrl+Z"),
                StudioMenuItem("Redo", "redo", "Ctrl+Shift+Z"),
                StudioMenuItem("", divider = true),
                StudioMenuItem("Cut", "cut", "Ctrl+X"),
                StudioMenuItem("Copy", "copy", "Ctrl+C"),
                StudioMenuItem("Paste", "paste", "Ctrl+V"),
                StudioMenuItem("Select All", "select_all", "Ctrl+A"),
                StudioMenuItem("", divider = true),
                StudioMenuItem("Find...", "find", "Ctrl+F"),
                StudioMenuItem("Find/Replace...", "find_replace"),
                StudioMenuItem("Find in Files...", "find_in_files"),
                StudioMenuItem("", divider = true),
                StudioMenuItem("Close All Tabs", "close_all_tabs"),
            )),
            StudioMenu(tr(R.string.menu_view), listOf(
                StudioMenuItem("Editor", "pane_editor"),
                StudioMenuItem("Build Log", "pane_buildlog"),
                StudioMenuItem("Terminal", "pane_terminal"),
                StudioMenuItem("", divider = true),
                StudioMenuItem("Design Preview", "preview_design"),
                StudioMenuItem("Project Files Drawer", "drawer"),
            )),
            StudioMenu(tr(R.string.menu_navigate), listOf(
                StudioMenuItem("Next Tab", "next_tab", "Ctrl+Tab"),
                StudioMenuItem("Previous Tab", "prev_tab", "Ctrl+Shift+Tab"),
                StudioMenuItem("", divider = true),
                StudioMenuItem("Go to Line...", "goto_line", "Ctrl+G"),
                StudioMenuItem("Quick Open (Go to File)...", "quick_open", "Ctrl+Shift+N"),
                StudioMenuItem("Search Everywhere...", "command_palette", "Ctrl+Shift+P"),
                StudioMenuItem("Structure / Outline", "structure"),
                StudioMenuItem("TODO / FIXME", "todo"),
            )),
            StudioMenu(tr(R.string.menu_code), listOf(
                StudioMenuItem("Comment / Uncomment", "comment", "Ctrl+/"),
                StudioMenuItem("Reformat Code", "reformat", "Ctrl+Alt+L"),
                StudioMenuItem("Optimize Imports", "optimize", "Ctrl+Alt+O"),
            )),
            StudioMenu(tr(R.string.menu_build), listOf(
                StudioMenuItem("Build APK", "build_apk"),
                StudioMenuItem("Rebuild Project", "rebuild"),
                StudioMenuItem("Clean Project", "clean"),
                StudioMenuItem("Sync Project", "sync_project"),
                StudioMenuItem("", divider = true),
                StudioMenuItem("Stop Build", "stop_build"),
            )),
            StudioMenu(tr(R.string.menu_run), listOf(
                StudioMenuItem("Run 'app'", "run", "Shift+F10"),
                StudioMenuItem("Install APK", "install_apk"),
                StudioMenuItem("Stop Build", "stop_build"),
            )),
            StudioMenu(tr(R.string.menu_tools), listOf(
                StudioMenuItem("Terminal", "terminal", "Alt+F12"),
                StudioMenuItem("AI Assistant", "assistant"),
                StudioMenuItem("", divider = true),
                StudioMenuItem("Device Manager", "device_manager"),
                StudioMenuItem("SDK Manager", "sdk_manager"),
                StudioMenuItem("Resource Manager", "resource_manager"),
                StudioMenuItem("AGP Upgrade Assistant...", "agp_upgrade"),
                StudioMenuItem("Android SDK Upgrade Assistant", "android_sdk_upgrade"),
                StudioMenuItem("Troubleshoot Device Connections", "troubleshoot_device"),
                StudioMenuItem("App Links Assistant", "app_links"),
                StudioMenuItem("Firebase", "firebase"),
                StudioMenuItem("Layout Inspector", "layout_inspector"),
                StudioMenuItem("Generate Javadoc...", "generate_javadoc"),
                StudioMenuItem("Create Command Line Launcher...", "create_cli_launcher"),
                StudioMenuItem("Services", "services"),
                StudioMenuItem("Markdown", "markdown"),
                StudioMenuItem("XML Actions", "xml_actions"),
                StudioMenuItem("Cling", "cling"),
                StudioMenuItem("Groovy Console", "groovy_console"),
                StudioMenuItem("Kotlin", "kotlin"),
                StudioMenuItem("", divider = true),
                StudioMenuItem("Git", "git"),
                StudioMenuItem("File Manager", "file_manager"),
                StudioMenuItem("", divider = true),
                StudioMenuItem("Download Manager", "downloads"),
            )),
            StudioMenu(tr(R.string.menu_vcs), listOf(StudioMenuItem("Git...", "git"), StudioMenuItem("File Manager", "file_manager"))),
            StudioMenu(tr(R.string.menu_window), listOf(
                StudioMenuItem("Editor", "pane_editor"),
                StudioMenuItem("Build Log", "pane_buildlog"),
                StudioMenuItem("Terminal", "pane_terminal"),
                StudioMenuItem("Project Files Drawer", "drawer"),
                StudioMenuItem("", divider = true),
                StudioMenuItem("Download Manager", "downloads"),
            )),
            StudioMenu(tr(R.string.menu_help), listOf(
                StudioMenuItem("Documentation", "documentation"),
                StudioMenuItem("Keyboard Shortcuts", "keyboard_shortcuts"),
                StudioMenuItem("About MobileStudio", "about"),
                StudioMenuItem("Crash Report", "crash_report"),
            )),
        )
    }
    var openMenu by remember { mutableStateOf<String?>(null) }
    val ide = LocalIdeColors.current

    Column(modifier = Modifier.fillMaxWidth().background(Color(ide.p.surface))) {
        // win_show_toolbar (Settings → Appearance): the 48dp row with the
        // project name / run / preview / settings buttons. The menu-drawer
        // button always stays reachable via the LeftStrip.
        if (EditorSettings.winShowToolbar(activity)) {
        Row(
            modifier = Modifier.fillMaxWidth().height(48.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier.size(48.dp).clickable(onClick = onOpenDrawer).semantics { contentDescription = "Open project" },
                contentAlignment = Alignment.Center,
            ) {
                IdeIcon(iconRes = R.drawable.ic_ide_menu, color = ide.textSoft, modifier = Modifier.size(20.dp))
            }
            Column(modifier = Modifier.weight(1f).clickable(onClick = onOpenDrawer).padding(horizontal = 4.dp)) {
                // win_show_project_name (Settings → Appearance)
                if (EditorSettings.winShowProjectName(activity)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = projectName,
                            color = ide.text,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Text("  ▾", color = ide.muted, fontSize = 10.sp)
                    }
                }
                Text(text = AppLanguage.string(activity, R.string.menu_mobile_studio), color = ide.textSoft, fontSize = 10.sp, maxLines = 1)
            }
            // 빌드 중에는 정지 버튼(빨강)으로 전환 — 성공/실패/중지 시 원복
            if (isBuilding) {
                Box(
                    modifier = Modifier.size(48.dp).background(ide.error.copy(alpha = 0.14f), RoundedCornerShape(4.dp)).clickable(onClick = onStop).semantics { contentDescription = "Stop build" },
                    contentAlignment = Alignment.Center,
                ) { IdeIcon(iconRes = R.drawable.ic_ide_stop, color = ide.error, modifier = Modifier.size(19.dp)) }
            } else {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .background(ide.success.copy(alpha = 0.14f), RoundedCornerShape(4.dp))
                        .combinedClickable(
                            onClick = onRun,
                            onLongClick = { (activity as? MainActivity)?.showBuildTaskDialog() },
                        )
                        .semantics { contentDescription = "Run build" },
                    contentAlignment = Alignment.Center,
                ) { IdeIcon(iconRes = R.drawable.ic_ide_run, color = ide.success, modifier = Modifier.size(19.dp)) }
            }
            if (showPreview) {
                Box(
                    modifier = Modifier.size(48.dp).background(ide.info.copy(alpha = 0.14f), RoundedCornerShape(4.dp)).clickable(onClick = onPreview).semantics { contentDescription = "Layout preview" },
                    contentAlignment = Alignment.Center,
                ) { Text("▤", color = ide.info, fontSize = 18.sp) }
            }
            Box(
                modifier = Modifier.size(48.dp).clickable(onClick = onOpenSettings).semantics { contentDescription = "Settings" },
                contentAlignment = Alignment.Center,
            ) { GearIcon(Modifier.size(19.dp), tint = ide.textSoft) }
        }
        }
        IdeDivider()
        // win_show_menubar (Settings → Appearance): the File/Edit/… menu row.
        if (EditorSettings.winShowMenubar(activity)) {
        Row(
            modifier = Modifier.fillMaxWidth().height(32.dp).background(Color(ide.p.surface)).horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            menus.forEach { menu ->
                Box {
                    Text(
                        text = menu.label,
                        color = if (openMenu == menu.label) ide.accent else ide.textSoft,
                        fontSize = 12.sp,
                        fontWeight = if (openMenu == menu.label) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.clickable { openMenu = if (openMenu == menu.label) null else menu.label }.padding(horizontal = 9.dp, vertical = 8.dp),
                    )
                    DropdownMenu(
                        expanded = openMenu == menu.label,
                        onDismissRequest = { openMenu = null },
                        modifier = Modifier.width(260.dp).background(Color(ide.p.card)),
                    ) {
                        menu.items.forEach { item ->
                            if (item.divider) {
                                Divider(color = ide.divider, modifier = Modifier.padding(vertical = 4.dp))
                            } else if (item.subItems.isNotEmpty()) {
                                DropdownMenuItem(
                                    text = {
                                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Text(menuLoc(activity, item.label), color = ide.text, fontSize = 12.sp)
                                            Spacer(modifier = Modifier.weight(1f))
                                            Text("›", color = ide.muted, fontSize = 13.sp)
                                        }
                                    },
                                    onClick = {
                                        openMenu = null
                                        showSubMenuDialog(activity, item.label, item.subItems, onAction)
                                    },
                                    modifier = Modifier.height(36.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp),
                                )
                            } else {
                                DropdownMenuItem(
                                    text = {
                                        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                            Text(menuLoc(activity, item.label), color = ide.text, fontSize = 12.sp)
                                            Spacer(modifier = Modifier.weight(1f))
                                            if (item.shortcut.isNotEmpty()) Text(item.shortcut, color = ide.muted, fontSize = 10.sp)
                                        }
                                    },
                                    onClick = { openMenu = null; onAction(item.action) },
                                    modifier = Modifier.height(36.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
        }
        IdeDivider()
    }
}

@Composable
private fun FileDrawer(
    host: StudioHost,
    mode: String,
    onClose: () -> Unit,
    onPickFile: (File) -> Unit,
    onOpenProject: () -> Unit,
    onRefresh: () -> Unit,
    onSwitchToFiles: () -> Unit,
    onSwitchToProjects: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activity = host.studioActivity
    val ide = LocalIdeColors.current
    Column(
        modifier = modifier.fillMaxWidth().fillMaxHeight().background(Color(ide.p.surface)).border(1.dp, Color(ide.p.border)),
    ) {
        when (mode) {
            "projects" -> ProjectsView(
                activity = activity,
                onOpenProject = onOpenProject,
                onSwitchToFiles = onSwitchToFiles,
                currentProjectDir = host.studioProjectDir,
                onClose = onClose,
            )
            "files" -> FilesView(
                activity = activity,
                onPickFile = onPickFile,
                onRefresh = onRefresh,
                onSwitchToProjects = onSwitchToProjects,
                onOpenProject = onOpenProject,
                onClose = onClose,
            )
        }
    }
}

@Composable
private fun ProjectsView(
    activity: MainActivity,
    onOpenProject: () -> Unit,
    onSwitchToFiles: () -> Unit,
    currentProjectDir: File?,
    onClose: () -> Unit,
) {
    val ide = LocalIdeColors.current
    Column(modifier = Modifier.fillMaxWidth().fillMaxHeight().background(Color(ide.p.surface))) {
        Text(
            text = AppLanguage.string(activity, R.string.tab_project),
            color = ide.muted,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
        )
        if (currentProjectDir != null) {
            Row(
                modifier = Modifier.fillMaxWidth().background(Color(ide.p.surface2)).clickable { onSwitchToFiles() }.padding(horizontal = 14.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FolderIcon(modifier = Modifier.size(15.dp))
                Spacer(modifier = Modifier.width(7.dp))
                Text(text = currentProjectDir.name, color = ide.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text("▸", color = ide.muted, fontSize = 14.sp)
            }
            Divider(color = ide.divider)
        } else {
            Box(modifier = Modifier.fillMaxWidth().background(Color(ide.p.surface2)).padding(horizontal = 14.dp, vertical = 14.dp)) {
                Text(text = AppLanguage.string(activity, R.string.sidebar_no_project_open), color = ide.textSoft, fontSize = 13.sp)
            }
            Divider(color = ide.divider)
        }

        val knownProjects = remember(currentProjectDir?.absolutePath) { getKnownProjects(activity) }
        if (knownProjects.isEmpty()) {
            Column(modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text(text = shellLoc(activity, "No projects yet. Tap 'Open Project' to add one.", "아직 프로젝트가 없습니다. '프로젝트 열기'를 눌러 추가하세요."), color = ide.muted, fontSize = 13.sp, modifier = Modifier.padding(16.dp))
            }
        } else {
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                items(knownProjects.size, key = { knownProjects[it].absolutePath }) { index ->
                    val projectDir = knownProjects[index]
                    val isCurrent = currentProjectDir != null && projectDir.absolutePath == currentProjectDir.absolutePath
                    Row(
                        modifier = Modifier.fillMaxWidth().background(if (isCurrent) Color(ide.p.selectedBg) else Color.Transparent).clickable { activity.studioOpenProject(projectDir); onSwitchToFiles() }.padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FolderIcon(modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(7.dp))
                        Text(text = projectDir.name, color = if (isCurrent) ide.accent else ide.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        if (isCurrent) Text("✓", color = ide.success, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    }
                    Divider(color = ide.divider, modifier = Modifier.padding(start = 36.dp))
                }
            }
        }

        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DrawerButton(shellLoc(activity, "Open Project", "프로젝트 열기"), onOpenProject, primary = true)
            DrawerButton(shellLoc(activity, "Close", "닫기"), onClose)
        }
    }
}

@Composable
private fun FilesView(
    activity: MainActivity,
    onPickFile: (File) -> Unit,
    onRefresh: () -> Unit,
    onSwitchToProjects: () -> Unit,
    onOpenProject: () -> Unit,
    onClose: () -> Unit,
) {
    val ide = LocalIdeColors.current
    Column(modifier = Modifier.fillMaxWidth().fillMaxHeight().background(Color(ide.p.surface))) {
        Row(
            modifier = Modifier.fillMaxWidth().background(Color(ide.p.surface2)).padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("‹", color = ide.textSoft, fontSize = 19.sp, modifier = Modifier.size(48.dp).clickable { onSwitchToProjects() }.semantics { contentDescription = "Back to projects" })
            Text(shellLoc(activity, "Files", "파일"), color = ide.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            Spacer(modifier = Modifier.weight(1f))
            Text("×", color = ide.textSoft, fontSize = 16.sp, modifier = Modifier.size(48.dp).clickable { onClose() }.semantics { contentDescription = "Close drawer" })
        }
        Row(modifier = Modifier.fillMaxWidth().clickable { onRefresh() }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            FolderIcon(modifier = Modifier.size(15.dp))
            Spacer(modifier = Modifier.width(7.dp))
            Text(text = activity.studioProjectDir?.name ?: shellLoc(activity, "No project", "프로젝트 없음"), color = ide.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text("↻", color = ide.muted, fontSize = 15.sp)
        }
        Divider(color = ide.divider)
        val treeItems = activity.studioTreeItems
        if (treeItems.isEmpty()) {
            Column(modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                Text(text = shellLoc(activity, "No files in this project.\nUse Open Project to pick a folder.", "이 프로젝트에 파일이 없습니다.\n'프로젝트 열기'로 폴더를 선택하세요."), color = ide.muted, fontSize = 13.sp, modifier = Modifier.padding(16.dp))
            }
        } else {
            LazyColumn(modifier = Modifier.weight(1f).fillMaxWidth()) {
                items(treeItems.size, key = { treeItems[it].file.absolutePath + ":" + treeItems[it].isExpanded }) { index ->
                    val item = treeItems[index]
                    FileTreeRow(
                        item = item,
                        onRename = { f -> activity.renameFile(f) },
                        onDelete = { f -> activity.deleteFile(f) },
                        onNewIn = { _ -> showNewFileDialog(activity) },
                    ) {
                        if (item.file.isDirectory) activity.studioToggleTreeFolder(item.file)
                        else onPickFile(item.file)
                    }
                }
            }
        }
        Divider(color = ide.divider)
        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DrawerButton(shellLoc(activity, "Open Project", "프로젝트 열기"), onOpenProject, primary = true)
            DrawerButton(shellLoc(activity, "Close", "닫기"), onClose)
        }
    }
}

@Composable
private fun DrawerButton(label: String, onClick: () -> Unit, primary: Boolean = false) {
    val ide = LocalIdeColors.current
    Box(
        modifier = Modifier
            .height(48.dp)
            .background(if (primary) ide.accent else Color(ide.p.surface2), RoundedCornerShape(4.dp))
            .border(if (primary) 0.5.dp else 0.5.dp, if (primary) ide.accent else Color(ide.p.border), RoundedCornerShape(4.dp))
            .clickable { onClick() }
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, color = if (primary) ide.onAccent else ide.text, fontSize = 12.sp) }
}

/**
 * In-house ad banner: rotates daily app tips/promos, dismissible for 24h.
 * Fully offline — no ad SDK, no network, no tracking.
 */
@Composable
private fun HouseAdBanner(activity: MainActivity, onAction: (String) -> Unit) {
    val ide = LocalIdeColors.current
    val context = androidx.compose.ui.platform.LocalContext.current
    // revisionValue() makes the creative re-evaluated after a dismiss/reset
    // instead of being frozen by remember for the whole activity.
    val houseAdRevision = HouseAds.revisionValue()
    val raw = remember(houseAdRevision) { HouseAds.current(activity) }
    if (raw == null) {
        // Every creative is inside its 24h dismissal window: keep a quiet
        // one-tap restore row instead of silently vanishing.
        if (HouseAds.allDismissed(activity)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(ide.p.surface))
                    .border(0.5.dp, ide.divider)
                    .clickable { HouseAds.resetDismissed(activity) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = shellLoc(activity, "Ads hidden — tap to restore", "광고 숨김 중 — 탭하면 다시 표시"),
                    color = ide.muted,
                    fontSize = 10.sp,
                )
            }
        }
        return
    }
    val current = raw.localized(context)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color(ide.p.surface))
            .border(0.5.dp, ide.divider)
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f).clickable {
            onAction(current.action)
        }) {
            Text(
                text = current.title,
                color = ide.text,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            Text(
                text = current.body,
                color = ide.textSoft,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = current.cta,
            color = ide.accent,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .padding(horizontal = 8.dp, vertical = 4.dp)
                .clickable { onAction(current.action) },
        )
        Text(
            text = "✕",
            color = ide.muted,
            fontSize = 11.sp,
            modifier = Modifier
                .clickable { HouseAds.dismiss(context, raw) }
                .padding(4.dp),
        )
    }
}

@Composable
private fun StudioStatusBar(host: StudioHost, projectName: String, problems: Int, onShowProblems: () -> Unit) {
    val ide = LocalIdeColors.current
    val activity = host.studioActivity
    // Caret position is published by LineNumberEditText into this shared state.
    val caretLine by EditorPaneState.caretLine
    val caretColumn by EditorPaneState.caretColumn
    // Language / encoding / device / git branch come from the host hooks.
    val currentFile = host.studioCurrentFile
    val language = currentFile?.extension?.lowercase().orEmpty()
    val langLabel = when (language) {
        "kt", "kts" -> "Kotlin"
        "java" -> "Java"
        "xml" -> "XML"
        "gradle" -> "Gradle"
        "py" -> "Python"
        "c", "h" -> "C"
        "cpp", "hpp" -> "C++"
        "json" -> "JSON"
        "md" -> "Markdown"
        else -> if (language.isBlank()) "--" else language
    }
    val encoding = host.studioFileEncoding
    val branch = host.studioGitBranch
    val device = host.studioConnectedDevice
    val problemsAlpha by animateFloatAsState(targetValue = if (problems > 0) 1f else 0f, animationSpec = tween(180), label = "problems-alpha")
    Row(
        modifier = Modifier.fillMaxWidth().height(26.dp).background(Color(ide.p.surface)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Project name (left) — win_show_project_name
        if (EditorSettings.winShowProjectName(activity)) {
            Text(
                text = projectName,
                color = ide.textSoft,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 10.dp).weight(1f, fill = false),
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        // Git branch chip
        if (!branch.isNullOrBlank()) {
            StatusChip(text = branch, ide = ide, color = ide.info)
            Spacer(modifier = Modifier.width(6.dp))
        }
        // Device chip
        if (!device.isNullOrBlank()) {
            StatusChip(text = device, ide = ide, color = ide.success)
            Spacer(modifier = Modifier.width(6.dp))
        }
        // Caret position — tapping opens Go-to-Line (win_show_line_col)
        if (caretLine > 0 && EditorSettings.winShowLineCol(activity)) {
            Text(
                text = shellLoc(activity, "Ln $caretLine, Col $caretColumn", "줄 $caretLine, 열 $caretColumn"),
                color = ide.accent,
                fontSize = 9.sp,
                maxLines = 1,
                modifier = Modifier.clickable { host.studioGoToLine() }.semantics { contentDescription = "Go to line" },
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        // Language
        Text(text = langLabel, color = ide.textSoft, fontSize = 9.sp, maxLines = 1)
        Spacer(modifier = Modifier.width(8.dp))
        // Encoding — tapping opens the encoding picker (UTF-8/UTF-16/...)
        Text(
            text = encoding,
            color = ide.info,
            fontSize = 9.sp,
            maxLines = 1,
            modifier = Modifier.clickable { host.studioShowEncodingDialog() }.semantics { contentDescription = "Change encoding" },
        )
        Spacer(modifier = Modifier.width(8.dp))
        // Problems badge (animated alpha)
        if (problemsAlpha > 0.01f) {
            Row(
                modifier = Modifier
                    .alpha(problemsAlpha)
                    .clip(RoundedCornerShape(3.dp))
                    .background(ide.error.copy(alpha = 0.16f))
                    .clickable(onClick = onShowProblems)
                    .semantics { contentDescription = "$problems problems" }
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("!", color = ide.error, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.width(4.dp))
                Text(text = problems.toString(), color = ide.error, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(modifier = Modifier.width(10.dp))
        }
    }
}

@Composable
private fun StatusChip(text: String, ide: com.aide.mobilestudio.ui.ide.IdeColors, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(3.dp))
            .background(color.copy(alpha = 0.14f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = text, color = color, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileTreeRow(
    item: FileItem,
    onRename: (File) -> Unit,
    onDelete: (File) -> Unit,
    onNewIn: (File) -> Unit,
    onClick: () -> Unit,
) {
    val ide = LocalIdeColors.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val isDir = item.file.isDirectory
    // mt_show_icons (Settings → Appearance): hides the type badges / folder
    // glyphs for a denser tree.
    val showIcons = EditorSettings.treeShowIcons(context)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = onClick,
                onLongClick = {
                    // Context menu: rename/delete/duplicate are implemented in
                    // the host activity — no stub toasts.
                    val actions = buildList {
                        if (!item.file.isDirectory) add("Open" to onClick)
                        add("Rename" to { onRename(item.file) })
                        add("Delete" to { onDelete(item.file) })
                        add("Copy path" to {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            cm.setPrimaryClip(android.content.ClipData.newPlainText("path", item.file.absolutePath))
                        })
                        if (item.file.isDirectory) add("New file inside" to { onNewIn(item.file) })
                    }
                    androidx.appcompat.app.AlertDialog.Builder(context, R.style.Theme_MobileStudio_Dialog)
                        .setTitle(item.file.name)
                        .setItems(actions.map { it.first }.toTypedArray()) { _, which ->
                            actions.getOrNull(which)?.second?.invoke()
                        }
                        .show()
                },
            )
            .padding(start = (10 + item.depth * 14).dp, top = 7.dp, bottom = 7.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (isDir) {
            if (showIcons) {
                Text(if (item.isExpanded) "▾" else "▸", color = ide.textSoft, fontSize = 11.sp)
                Spacer(modifier = Modifier.width(4.dp))
                FolderIcon(modifier = Modifier.size(14.dp))
            } else {
                Spacer(modifier = Modifier.width(19.dp))
            }
        } else if (showIcons) {
            Spacer(modifier = Modifier.width(15.dp))
            Text(
                text = fileBadge(item.file),
                color = fileBadgeColor(item.file),
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.background(Color(ide.p.surface2), RoundedCornerShape(2.dp)).padding(horizontal = 3.dp, vertical = 1.dp),
            )
        } else {
            Spacer(modifier = Modifier.width(19.dp))
        }
        Spacer(modifier = Modifier.width(6.dp))
        // fc_enabled + fc_source/fc_tests (Settings → File Colors): tint file
        // names by scope with the user-chosen colors.
        val path = item.file.absolutePath.replace('\\', '/')
        fun scopeColor(hex: String, fallback: androidx.compose.ui.graphics.Color): androidx.compose.ui.graphics.Color =
            runCatching { Color(android.graphics.Color.parseColor(hex)) }.getOrDefault(fallback)
        val nameColor = when {
            !EditorSettings.fileColorsEnabled(context) -> if (isDir) ide.text else ide.textSoft
            path.contains("/src/test/") -> scopeColor(EditorSettings.fcTestsColor(context), ide.warning)
            path.contains("/src/main/") || path.contains("/app/src/") ->
                scopeColor(EditorSettings.fcSourceColor(context), ide.success)
            else -> if (isDir) ide.text else ide.textSoft
        }
        Text(
            text = item.file.name,
            color = nameColor,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun fileBadge(file: File): String = when (file.extension.lowercase()) {
    "kt" -> "KT"
    "java" -> "J"
    "xml" -> "XML"
    "gradle" -> "G"
    "md" -> "MD"
    "json" -> "{}"
    else -> "·"
}

private fun fileBadgeColor(file: File): Color = when (file.extension.lowercase()) {
    "kt" -> Color(0xFF7F9EFF)
    "java" -> Color(0xFFE8A33D)
    "xml" -> Color(0xFF6FBF73)
    "gradle" -> Color(0xFF5BC0BE)
    else -> Color(0xFF999999)
}

@Composable
private fun GearIcon(modifier: Modifier = Modifier, tint: Color = Color.White) {
    Canvas(modifier = modifier) {
        val w = size.width; val c = Offset(w / 2f, w / 2f)
        val strokeW = w * 0.16f
        repeat(8) { i ->
            val ang = Math.toRadians((i * 45).toDouble())
            val r1 = w * 0.26f; val r2 = w * 0.46f
            drawLine(color = tint, start = Offset(c.x + (r1 * kotlin.math.cos(ang)).toFloat(), c.y + (r1 * kotlin.math.sin(ang)).toFloat()), end = Offset(c.x + (r2 * kotlin.math.cos(ang)).toFloat(), c.y + (r2 * kotlin.math.sin(ang)).toFloat()), strokeWidth = strokeW)
        }
        drawCircle(color = tint, radius = w * 0.30f, center = c, style = Stroke(width = strokeW))
    }
}

@Composable
private fun LeftStrip(
    context: Context,
    activePane: String,
    onProject: () -> Unit,
    onBuildLog: () -> Unit,
    onTerminal: () -> Unit,
    onIde: () -> Unit,
    onSettings: () -> Unit,
    onPythonPackages: () -> Unit,
) {
    val ide = LocalIdeColors.current
    val items = listOf(
        StudioRailItem("project", "▤", AppLanguage.string(context, R.string.tab_project), onProject),
        StudioRailItem("build", "▶", AppLanguage.string(context, R.string.tab_build), onBuildLog),
        StudioRailItem("terminal", ">_", AppLanguage.string(context, R.string.tab_shell), onTerminal),
        StudioRailItem("ai", "✦", "AI", onIde),
        StudioRailItem("python_packages", "🐍", "Python", onPythonPackages),
        StudioRailItem("settings", "⚙", AppLanguage.string(context, R.string.action_settings), onSettings),
    )
    Row(modifier = Modifier.fillMaxHeight()) {
        Column(modifier = Modifier.width(54.dp).fillMaxHeight().background(Color(ide.p.surface)), horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(modifier = Modifier.height(6.dp))
            items.forEach { item -> StudioRailButton(item = item, active = activePane == item.id, onClick = item.onClick) }
        }
        Box(modifier = Modifier.width(1.dp).fillMaxHeight().background(Color(ide.p.divider)))
    }
}

private data class StudioRailItem(val id: String, val glyph: String, val label: String, val onClick: () -> Unit)

@Composable
private fun StudioRailButton(item: StudioRailItem, active: Boolean, onClick: () -> Unit) {
    val ide = LocalIdeColors.current
    // Active state: 3dp accent bar on the LEFT edge + tinted pill background,
    // so the selected rail destination reads instantly.
    Row(
        modifier = Modifier
            .width(54.dp)
            .height(54.dp)
            .background(
                if (active) ide.accent.copy(alpha = 0.14f) else Color.Transparent,
            )
            .clickable(onClick = onClick)
            .semantics { contentDescription = item.label },
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .fillMaxHeight()
                .background(if (active) ide.accent else Color.Transparent),
        )
        Column(
            modifier = Modifier.width(51.dp).fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
        Text(
            text = item.glyph,
            color = when {
                active -> ide.accent
                item.id == "build" -> ide.success
                else -> ide.textSoft
            },
            fontSize = 16.sp,
            fontWeight = if (item.id == "terminal") FontWeight.Bold else FontWeight.Normal,
        )
            Text(text = item.label, color = if (active) ide.text else ide.textSoft, fontSize = 9.sp, maxLines = 1)
        }
    }
}

@Composable
private fun FolderIcon(modifier: Modifier = Modifier, tint: Color? = null) {
    val color = tint ?: LocalIdeColors.current.warning
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val p = Path().apply {
            moveTo(w * 0.05f, h * 0.25f); lineTo(w * 0.38f, h * 0.25f); lineTo(w * 0.46f, h * 0.38f)
            lineTo(w * 0.95f, h * 0.38f); lineTo(w * 0.95f, h * 0.85f); lineTo(w * 0.05f, h * 0.85f); close()
        }
        drawPath(p, color.copy(alpha = 0.72f))
        drawPath(p, color, style = Stroke(width = 1.dp.toPx()))
    }
}

@Composable
private fun SettingsWindowOverlay(
    activity: MainActivity,
    initialPageId: String? = null,
    onClose: () -> Unit,
) {
    val close by rememberUpdatedState(onClose)
    val controller = remember(activity) { SettingsController(activity, onClose = { close() }, initialPageId = initialPageId) }
    MobileStudioTheme {
        Box(Modifier.fillMaxSize().background(Color(0xAA000000))) {
            Box(Modifier.fillMaxSize().padding(8.dp).clip(RoundedCornerShape(6.dp)).border(1.dp, Palette.border, RoundedCornerShape(6.dp))) {
                Surface(Modifier.fillMaxSize(), color = Palette.bg) { controller.SettingsScreen() }
            }
        }
    }
}

@Composable
private fun ToolsWindowOverlay(
    host: StudioHost,
    initialTab: String,
    onClose: () -> Unit,
) {
    val close by rememberUpdatedState(onClose)
    val panel = remember(host) { ToolsPanel(host.studioActivity) { close() } }
    DisposableEffect(panel) {
        host.studioToolsPanelForResult = panel
        onDispose {
            if (host.studioToolsPanelForResult === panel) host.studioToolsPanelForResult = null
            panel.dispose()
        }
    }
    Box(Modifier.fillMaxSize().background(Color(0xAA000000))) {
        Box(Modifier.fillMaxSize().padding(8.dp).clip(RoundedCornerShape(6.dp)).border(1.dp, Color(0xFF393B40), RoundedCornerShape(6.dp))) {
            AndroidView(factory = { panel.create(initialTab) }, modifier = Modifier.fillMaxSize())
        }
    }
}

private fun showSubMenuDialog(activity: Activity, parentLabel: String, subItems: List<StudioMenuItem>, onAction: (String) -> Unit) {
    val items = subItems.filter { !it.divider && it.label.isNotEmpty() }.map { it.label }
    AlertDialog.Builder(activity)
        .setTitle(parentLabel)
        .setItems(items.toTypedArray()) { _, which ->
            val selected = subItems.filter { !it.divider && it.label.isNotEmpty() }[which]
            onAction(selected.action)
        }
        .setNegativeButton("Cancel", null)
        .show()
}

fun showNewProjectDialog(host: StudioHost) { 
    android.util.Log.d("StudioShell", "showNewProjectDialog called, setting visible=true")
    host.studioNewProjectDialogVisible = true 
}

private data class NewProjectType(val label: String, val description: String)

@Composable
private fun NewProjectDialog(
    activity: MainActivity,
    onDismiss: () -> Unit,
) {
    val host = activity as StudioHost
    val ide = LocalIdeColors.current
    val compactDialog = LocalConfiguration.current.screenWidthDp < 360
    val scope = rememberCoroutineScope()
    var selectedType by rememberSaveable { mutableStateOf(0) }  // 0=Android, 1=Java, 2=Kotlin, 3=EXE(Native), 4=MINGW Game
    var projectName by rememberSaveable { mutableStateOf("") }
    var creating by rememberSaveable { mutableStateOf(false) }
    // Default to the projects root, NOT the last opened project folder —
    // otherwise the new project is created *inside* the last project.
    var projectLocation by rememberSaveable { mutableStateOf(StorageHelper.projectsRoot(activity).absolutePath) }
    var errorMessage by rememberSaveable { mutableStateOf<String?>(null) }

    DisposableEffect(host) {
        host.studioOnNewProjectDirPicked = { path -> projectLocation = path; errorMessage = null }
        onDispose { host.studioOnNewProjectDirPicked = null }
    }

    val projectTypes = remember {
        listOf(
            NewProjectType(AppLanguage.string(activity, R.string.newproject_type_android), AppLanguage.string(activity, R.string.newproject_type_android_desc)),
            NewProjectType(AppLanguage.string(activity, R.string.newproject_type_java), AppLanguage.string(activity, R.string.newproject_type_java_desc)),
            NewProjectType(AppLanguage.string(activity, R.string.newproject_type_kotlin), AppLanguage.string(activity, R.string.newproject_type_kotlin_desc)),
            NewProjectType(AppLanguage.string(activity, R.string.newproject_type_exe), AppLanguage.string(activity, R.string.newproject_type_exe_desc)),
            NewProjectType(AppLanguage.string(activity, R.string.newproject_type_mingw), AppLanguage.string(activity, R.string.newproject_type_mingw_desc)),
        )
    }
    val previewPath = remember(projectLocation, projectName) {
        val location = projectLocation.trim()
        val name = projectName.trim()
        when {
            location.isEmpty() -> ""
            name.isEmpty() -> File(location).absolutePath
            else -> File(location, name).absolutePath
        }
    }

    fun createProject() {
        val name = projectName.trim()
        val location = projectLocation.trim()
        errorMessage = when {
            name.isEmpty() -> AppLanguage.string(activity, R.string.projects_app_name_empty)
            location.isEmpty() -> AppLanguage.string(activity, R.string.newproject_enter_location)
            else -> null
        }
        if (errorMessage != null) return
        // Validate project name: must be a valid identifier for package/derivePackage
        if (!name.matches(Regex("^[A-Za-z][A-Za-z0-9_ -]*$"))) {
            errorMessage = AppLanguage.string(activity, R.string.projects_create_failed).replace("%s", "Invalid project name")
            return
        }
        val destination = File(location, name)
        if (destination.exists()) {
            errorMessage = AppLanguage.string(activity, R.string.projects_already_exists).replace("%s", name)
            return
        }
        if (creating) return
        creating = true
        errorMessage = null
        val generator = ProjectTemplateGenerator(activity)
        // Every option produces a complete, buildable Android project skeleton
        // (settings.gradle.kts, root/app build files, Gradle wrapper, manifest,
        // MainActivity, resources). The selected type only changes the source
        // language / native layer:
        //   0 Android (Kotlin) -> EMPTY_ACTIVITY
        //   1 Java source      -> EMPTY_JAVA_ACTIVITY
        //   2 Kotlin source    -> EMPTY_ACTIVITY
        //   3 Native (C++/JNI) -> NATIVE_CPP (Android skeleton + native layer)
        //   4 MINGW Game       -> MINGW_GAME (mingw-w64 dodger game, no Android skeleton)
        val template = when (selectedType) {
            1 -> ProjectTemplateGenerator.Template.EMPTY_JAVA_ACTIVITY
            3 -> ProjectTemplateGenerator.Template.NATIVE_CPP
            4 -> ProjectTemplateGenerator.Template.MINGW_GAME
            else -> ProjectTemplateGenerator.Template.EMPTY_ACTIVITY
        }
        val safePkg = name.lowercase()
            .replace(Regex("[^a-z0-9]"), "")
            .ifEmpty { "myapp" }
        val config = ProjectTemplateGenerator.ProjectConfig(
            appName = name,
            packageName = "com.example.$safePkg",
            template = template,
            projectRoot = File(location),
        )
        scope.launch {
            val outcome = withContext(Dispatchers.IO) {
                runCatching {
                    val projectDir = generator.create(config)
                    val useJava = template == ProjectTemplateGenerator.Template.EMPTY_JAVA_ACTIVITY
                    val isMingw = template == ProjectTemplateGenerator.Template.MINGW_GAME
                    if (!isMingw) {
                        // Ensure the essential Android skeleton is present even if a
                        // template path skipped a file — guarantees a basic Android project.
                        ensureAndroidSkeleton(projectDir, name, "com.example.$safePkg", useJava = useJava)
                    }
                    // Kotlin projects always get the canonical "Hello, MobileStudio" MainActivity.
                    if (!useJava && template != ProjectTemplateGenerator.Template.NATIVE_CPP && !isMingw) {
                        writeHelloMainActivity(projectDir, "com.example.$safePkg")
                    }
                    val mainActivityFile = if (useJava) {
                        File(projectDir, "app/src/main/java/${"com.example.$safePkg".replace('.', '/')}/MainActivity.java")
                    } else if (isMingw) {
                        File(projectDir, "dodger.c")
                    } else {
                        File(projectDir, "app/src/main/kotlin/${"com.example.$safePkg".replace('.', '/')}/MainActivity.kt")
                    }
                    Triple(projectDir, useJava to isMingw, mainActivityFile)
                }
            }
            creating = false
            outcome.onSuccess { (projectDir, _, mainActivityFile) ->
                activity.studioOpenProject(projectDir)
                activity.studioPutLastProject(projectDir.absolutePath)
                // Open the generated entry file right away so the user lands in
                // the editor instead of an empty "No file selected" pane.
                if (mainActivityFile.exists()) activity.studioOpenFileAt(mainActivityFile, 1)
                // Analytics: project creation (feature category, consent gated).
                AnalyticsManager.trackProjectCreated()
                onDismiss()
                Toast.makeText(activity, AppLanguage.string(activity, R.string.projects_created).replace("%s", projectDir.toString()), Toast.LENGTH_SHORT).show()
            }.onFailure { e ->
                // Surface the full failure to logcat with ERROR tag so it can be
                // diagnosed with `adb logcat *:E` in addition to the on-screen text.
                Log.e("ProjectCreation", "Failed to create project '$name' at '$location'", e)
                errorMessage = AppLanguage.string(activity, R.string.projects_create_failed).replace("%s", e.message ?: "")
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.58f)), contentAlignment = Alignment.Center) {
        Box(modifier = Modifier.fillMaxSize().clickable(enabled = !creating, onClick = onDismiss))
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp).heightIn(max = 680.dp).clip(RoundedCornerShape(6.dp)).background(Color(ide.p.card)).border(1.dp, Color(ide.p.border), RoundedCornerShape(6.dp)),
        ) {
            Row(modifier = Modifier.fillMaxWidth().height(52.dp).background(Color(ide.p.surface)), verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f).padding(start = 16.dp)) {
                    Text(text = AppLanguage.string(activity, R.string.newproject_title), color = ide.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(text = AppLanguage.string(activity, R.string.newproject_subtitle), color = ide.textSoft, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Box(modifier = Modifier.size(48.dp).clickable(enabled = !creating, onClick = onDismiss).semantics { contentDescription = "Close" }, contentAlignment = Alignment.Center) { Text("×", color = ide.textSoft, fontSize = 20.sp) }
            }
            IdeDivider()
            Column(modifier = Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(16.dp)) {
                Text(text = AppLanguage.string(activity, R.string.newproject_project_type_label), color = ide.muted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                Spacer(modifier = Modifier.height(8.dp))
                val projectColumns = if (compactDialog) 1 else 2
                projectTypes.chunked(projectColumns).forEachIndexed { rowIdx, rowTypes ->
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowTypes.forEachIndexed { colIdx, type ->
                            val idx = rowIdx * projectColumns + colIdx
                            NewProjectTypeOption(
                                type = type,
                                selected = selectedType == idx,
                                onClick = { selectedType = idx; errorMessage = null },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (rowTypes.size == 1) Spacer(modifier = Modifier.weight(1f))
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }
                Text(text = AppLanguage.string(activity, R.string.projects_app_name), color = ide.textSoft, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Spacer(modifier = Modifier.height(6.dp))
                IdeFilterField(
                    value = projectName,
                    onValueChange = { projectName = it; errorMessage = null },
                    placeholder = AppLanguage.string(activity, R.string.newproject_placeholder_app),
                    modifier = Modifier.fillMaxWidth(),
                    imeAction = ImeAction.Next,
                )
                Spacer(Modifier.height(12.dp))
                Text(text = AppLanguage.string(activity, R.string.newproject_path_label), color = ide.textSoft, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IdeFilterField(
                        value = projectLocation,
                        onValueChange = { projectLocation = it; errorMessage = null },
                        placeholder = AppLanguage.string(activity, R.string.newproject_placeholder_folder),
                        modifier = Modifier.weight(1f),
                        imeAction = ImeAction.Done,
                    )
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .height(48.dp)
                            .background(Color(ide.p.surface2), RoundedCornerShape(4.dp))
                            .clickable { host.studioPickNewProjectDir.launch(null) }
                            .padding(horizontal = 12.dp)
                            .semantics { contentDescription = shellLoc(activity, "Browse", "찾아보기") },
                        contentAlignment = Alignment.Center,
                    ) { Text(shellLoc(activity, "Browse", "찾아보기"), color = ide.accent, fontSize = 12.sp, fontWeight = FontWeight.Medium) }
                }
                if (previewPath.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(text = previewPath, color = ide.muted, style = IdeMono.path, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (errorMessage != null) {
                    Spacer(Modifier.height(10.dp))
                    Text(text = errorMessage.orEmpty(), color = ide.error, fontSize = 11.sp)
                }
                if (creating) {
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = Color(ide.p.accent))
                        Text(
                            text = shellLoc(activity, "Creating project…", "프로젝트 생성 중…"),
                            color = ide.textSoft,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
            IdeDivider()
            Row(modifier = Modifier.fillMaxWidth().background(Color(ide.p.surface)).padding(horizontal = 12.dp, vertical = 10.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                IdeAction(text = AppLanguage.string(activity, R.string.action_cancel), onClick = onDismiss, enabled = !creating)
                Spacer(Modifier.width(8.dp))
                IdeAction(text = AppLanguage.string(activity, R.string.action_create), onClick = { createProject() }, primary = true, enabled = !creating)
            }
        }
    }
}

@Composable
private fun NewProjectTypeOption(type: NewProjectType, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val ide = LocalIdeColors.current
    Column(
        modifier = modifier.heightIn(min = 66.dp).background(if (selected) Color(ide.p.selectedBg) else Color.Transparent).border(if (selected) 1.dp else 0.5.dp, if (selected) Color(ide.p.accent) else Color(ide.p.divider), RoundedCornerShape(4.dp)).clickable(onClick = onClick).padding(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(14.dp).border(if (selected) 1.dp else 0.5.dp, if (selected) Color(ide.p.accent) else Color(ide.p.muted), RoundedCornerShape(7.dp)).background(if (selected) Color(ide.p.accent) else Color.Transparent, RoundedCornerShape(7.dp)),
                contentAlignment = Alignment.Center,
            ) {
                if (selected) Box(modifier = Modifier.size(6.dp).background(Color(ide.p.onAccent), RoundedCornerShape(3.dp)))
            }
            Spacer(Modifier.width(7.dp))
            Text(text = type.label, color = ide.text, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.height(5.dp))
        Text(text = type.description, color = ide.textSoft, fontSize = 10.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * Guarantees that a newly created project always contains the minimal set of
 * Android project files. Called after the template generator; it only fills
 * in files that are missing, so a complete template is left untouched.
 */
/** Writes (or overwrites) the Kotlin MainActivity so every Kotlin project
 *  opens on a simple "Hello, MobileStudio" screen. */
private fun writeHelloMainActivity(projectDir: File, packageName: String) {
    val pkgPath = packageName.replace('.', '/')
    val file = File(projectDir, "app/src/main/kotlin/$pkgPath/MainActivity.kt")
    file.parentFile?.mkdirs()
    file.writeText("""
        package $packageName

        import android.os.Bundle
        import android.widget.TextView
        import androidx.appcompat.app.AppCompatActivity

        class MainActivity : AppCompatActivity() {
            override fun onCreate(savedInstanceState: Bundle?) {
                super.onCreate(savedInstanceState)
                val textView = TextView(this).apply {
                    text = "Hello, MobileStudio"
                    textSize = 20f
                    gravity = android.view.Gravity.CENTER
                }
                setContentView(textView)
            }
        }
    """.trimIndent())
}

private fun ensureAndroidSkeleton(projectDir: File, appName: String, packageName: String, useJava: Boolean = false) {
    fun writeIfMissing(rel: String, content: String) {
        val f = File(projectDir, rel)
        if (f.exists()) return
        f.parentFile?.mkdirs()
        f.writeText(content.trimIndent())
    }
    val pkgPath = packageName.replace('.', '/')
    // Gradle build structure
    writeIfMissing("settings.gradle.kts", """
        pluginManagement {
            repositories { google(); mavenCentral(); gradlePluginPortal() }
        }
        dependencyResolutionManagement {
            repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
            repositories { google(); mavenCentral() }
        }
        rootProject.name = "$appName"
        include(":app")
    """)
    writeIfMissing("build.gradle.kts", """
        plugins {
            id("com.android.application") version "8.13.0" apply false
            id("org.jetbrains.kotlin.android") version "2.0.20" apply false
        }
    """)
    writeIfMissing("gradle.properties", """
        android.useAndroidX=true
        android.nonTransitiveRClass=true
        org.gradle.jvmargs=-Xmx1536m
    """)
    writeIfMissing("app/build.gradle.kts", """
        plugins {
            id("com.android.application")
            id("org.jetbrains.kotlin.android")
        }
        android {
            namespace = "$packageName"
            compileSdk = 34
            defaultConfig {
                applicationId = "$packageName"
                minSdk = 24
                targetSdk = 34
                versionCode = 1
                versionName = "1.0"
            }
        }
        dependencies {
            implementation("androidx.core:core-ktx:1.12.0")
            implementation("androidx.appcompat:appcompat:1.6.1")
            implementation("com.google.android.material:material:1.11.0")
        }
    """)
    // Android manifest
    writeIfMissing("app/src/main/AndroidManifest.xml", """
        <?xml version="1.0" encoding="utf-8"?>
        <manifest xmlns:android="http://schemas.android.com/apk/res/android">
            <application
                android:allowBackup="true"
                android:label="$appName"
                android:theme="@style/Theme.$appName">
                <activity android:name=".MainActivity" android:exported="true">
                    <intent-filter>
                        <action android:name="android.intent.action.MAIN" />
                        <category android:name="android.intent.category.LAUNCHER" />
                    </intent-filter>
                </activity>
            </application>
        </manifest>
    """)
    // MainActivity — only generate Kotlin one when there is no Java source
    // already created by the template (otherwise duplicate class -> build fails).
    val hasJavaActivity = File(projectDir, "app/src/main/java/$pkgPath/MainActivity.java").exists()
    if (!useJava && !hasJavaActivity) {
        writeIfMissing("app/src/main/kotlin/$pkgPath/MainActivity.kt", """
            package $packageName

            import android.os.Bundle
            import android.widget.TextView
            import androidx.appcompat.app.AppCompatActivity

            class MainActivity : AppCompatActivity() {
                override fun onCreate(savedInstanceState: Bundle?) {
                    super.onCreate(savedInstanceState)
                    val textView = TextView(this).apply {
                        text = "Hello, MobileStudio"
                        textSize = 20f
                        gravity = android.view.Gravity.CENTER
                    }
                    setContentView(textView)
                }
            }
        """)
    }
    // Basic resources
    writeIfMissing("app/src/main/res/values/strings.xml", """
        <resources>
            <string name="app_name">$appName</string>
        </resources>
    """)
    writeIfMissing("app/src/main/res/values/themes.xml", """
        <resources>
            <style name="Theme.$appName" parent="Theme.MaterialComponents.DayNight.DarkActionBar" />
        </resources>
    """)
}

private fun createProjectFiles(projectDir: File, projectName: String, projectType: String) {
    if (!projectDir.exists() && !projectDir.mkdirs()) throw IllegalStateException("Cannot create ${projectDir.absolutePath}")
    when (projectType) {
        "Android Application" -> {
            File(projectDir, "app").mkdirs()
            File(projectDir, "app/src/main/java").mkdirs()
            File(projectDir, "app/src/main/res").mkdirs()
            File(projectDir, "app/build.gradle.kts").writeText("""
                plugins { id('com.android.application') id('org.jetbrains.kotlin.android') }
                android { namespace = 'com.example.${projectName.lowercase()}' compileSdk = 34 }
                dependencies { implementation(project(':app')) }
            """.trimIndent())
            File(projectDir, "settings.gradle.kts").writeText("rootProject.name = \"$projectName\"")
            val activityFile = File(projectDir, "app/src/main/java/com/example/${projectName.lowercase()}/MainActivity.kt")
            activityFile.parentFile?.mkdirs()
            activityFile.writeText("""
                package com.example.${projectName.lowercase()}

                import android.os.Bundle
                import androidx.appcompat.app.AppCompatActivity

                class MainActivity : AppCompatActivity() {
                    override fun onCreate(savedInstanceState: Bundle?) {
                        super.onCreate(savedInstanceState)
                    }
                }
            """.trimIndent())
            File(projectDir, "README.md").writeText("# $projectName\n\nAndroid Application created with MobileStudio")
        }
        "Java Application" -> {
            File(projectDir, "src").mkdirs()
            File(projectDir, "src/com/example").mkdirs()
            File(projectDir, "src/com/example/Main.java").writeText("""
                package com.example;

                public class Main {
                    public static void main(String[] args) {
                        System.out.println("Hello, $projectName!");
                    }
                }
            """.trimIndent())
            File(projectDir, "README.md").writeText("# $projectName\n\nJava Application created with MobileStudio")
        }
        "Kotlin Application" -> {
            File(projectDir, "src").mkdirs()
            File(projectDir, "src/com/example").mkdirs()
            File(projectDir, "src/com/example/Main.kt").writeText("""
                package com.example

                fun main() {
                    println("Hello, $projectName!")
                }
            """.trimIndent())
            File(projectDir, "README.md").writeText("# $projectName\n\nKotlin Application created with MobileStudio")
        }
        "EXE / Native Binary" -> {
            File(projectDir, "src").mkdirs()
            File(projectDir, "src/main.cpp").writeText("""
                #include <iostream>

                int main() {
                    std::cout << "Hello, $projectName!" << std::endl;
                    return 0;
                }
            """.trimIndent())
            File(projectDir, "README.md").writeText("# $projectName\n\nEXE / Native Binary project created with MobileStudio")
        }
    }
}

fun showNewFileDialog(activity: MainActivity) {
    val host = activity as StudioHost
    val density = activity.resources.displayMetrics.density
    fun dp(v: Int) = (v * density).toInt()
    val input = EditText(activity).apply {
        hint = "File name (e.g. Main.kt)"
        setTextColor(StudioUi.color(StudioUi.Text))
        setHintTextColor(StudioUi.color(StudioUi.Muted))
        background = StudioUi.inputBg(activity)
        setPadding(dp(8), dp(8), dp(8), dp(8))
    }
    AlertDialog.Builder(activity)
        .setTitle(shellLoc(activity, "New File", "새 파일"))
        .setView(input)
        .setPositiveButton(shellLoc(activity, "Create", "만들기")) { _, _ ->
            val name = input.text.toString().trim()
            if (name.isEmpty()) { Toast.makeText(activity, shellLoc(activity, "Enter a file name", "파일 이름을 입력하세요"), Toast.LENGTH_SHORT).show(); return@setPositiveButton }
            val projectDir = activity.studioProjectDir ?: return@setPositiveButton
            val newFile = File(projectDir, name)
            try {
                newFile.createNewFile()
                // tpl_include_author / tpl_include_date / cr_header /
                // cr_update_year (Settings → File Templates / Copyright):
                // stamp new source files with the configured header.
                val header = buildNewFileHeader(activity, name)
                if (header.isNotBlank() && name.substringAfterLast('.', "").lowercase() in
                    setOf("kt", "java", "kts", "gradle", "py", "cpp", "c", "h")
                ) {
                    val commentPrefix = when (name.substringAfterLast('.', "").lowercase()) {
                        "py", "sh" -> "# "
                        else -> "// "
                    }
                    newFile.writeText(header.lines().joinToString("\n") { commentPrefix + it } + "\n\n")
                }
                host.studioLoadFileTree(projectDir)
                activity.studioOpenFileInEditor(newFile)
                Toast.makeText(activity, shellLoc(activity, "Created: $name", "생성됨: $name"), Toast.LENGTH_SHORT).show()
            } catch (e: Exception) { Toast.makeText(activity, shellLoc(activity, "Failed: ${e.message}", "실패: ${e.message}"), Toast.LENGTH_SHORT).show() }
        }
        .setNegativeButton("Cancel", null)
        .show()
}

/** New-file header honouring tpl_include_author / tpl_include_date / cr_header. */
private fun buildNewFileHeader(activity: MainActivity, fileName: String): String {
    val lines = mutableListOf<String>()
    val copyright = EditorSettings.copyrightHeader(activity)
    if (copyright.isNotBlank()) lines += copyright.lines().filter { it.isNotBlank() }
    val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
    if (EditorSettings.templateIncludeDate(activity)) {
        lines += "Created: ${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date())}" +
            (if (EditorSettings.copyrightUpdateYear(activity)) " (${year})" else "")
    }
    if (EditorSettings.templateIncludeAuthor(activity)) {
        val author = EditorSettings.gitAccountName(activity).ifBlank { System.getProperty("user.name") ?: "MobileStudio" }
        lines += "Author: $author — $fileName"
    }
    return lines.joinToString("\n")
}

fun showNewFolderDialog(activity: MainActivity) {
    val host = activity as StudioHost
    val density = activity.resources.displayMetrics.density
    fun dp(v: Int) = (v * density).toInt()
    val input = EditText(activity).apply {
        hint = "Folder name"
        setTextColor(StudioUi.color(StudioUi.Text))
        setHintTextColor(StudioUi.color(StudioUi.Muted))
        background = StudioUi.inputBg(activity)
        setPadding(dp(8), dp(8), dp(8), dp(8))
    }
    AlertDialog.Builder(activity)
        .setTitle(shellLoc(activity, "New Folder", "새 폴더"))
        .setView(input)
        .setPositiveButton(shellLoc(activity, "Create", "만들기")) { _, _ ->
            val name = input.text.toString().trim()
            if (name.isEmpty()) { Toast.makeText(activity, shellLoc(activity, "Enter a folder name", "폴더 이름을 입력하세요"), Toast.LENGTH_SHORT).show(); return@setPositiveButton }
            val projectDir = activity.studioProjectDir ?: return@setPositiveButton
            val newDir = File(projectDir, name)
            if (newDir.mkdirs()) { host.studioLoadFileTree(projectDir); Toast.makeText(activity, shellLoc(activity, "Created: $name", "생성됨: $name"), Toast.LENGTH_SHORT).show() }
            else Toast.makeText(activity, shellLoc(activity, "Failed to create folder", "폴더를 만들지 못했습니다"), Toast.LENGTH_SHORT).show()
        }
        .setNegativeButton("Cancel", null)
        .show()
}

fun showRecentProjectsDialog(activity: MainActivity) {
    val recent = activity.studioGetRecentProjects()
    if (recent.isEmpty()) { Toast.makeText(activity, shellLoc(activity, "No recent projects", "최근 프로젝트가 없습니다"), Toast.LENGTH_SHORT).show(); return }
    val items = recent.map { it.takeLast(30).toString() }.toTypedArray()
    val adapter = ArrayAdapter<String>(activity, android.R.layout.simple_list_item_1, items)
    val fullPaths = recent.toTypedArray()
    AlertDialog.Builder(activity)
        .setTitle(shellLoc(activity, "Recent Projects", "최근 프로젝트"))
        .setAdapter(adapter, { dialog: DialogInterface?, which: Int ->
            dialog?.dismiss()
            val dir = File(fullPaths[which])
            if (dir.exists()) { activity.studioOpenProject(dir); activity.studioPutLastProject(dir.absolutePath) }
            else Toast.makeText(activity, shellLoc(activity, "Project not found: ${dir.name}", "프로젝트를 찾을 수 없음: ${dir.name}"), Toast.LENGTH_SHORT).show()
        })
        .setNegativeButton("Cancel", null)
        .show()
}

/**
 * Quick Open (Go to File): scans the project on a background thread, then
 * filters as the user types — basename matches rank first, path matches
 * after. The old version walked the whole tree on the main thread inside a
 * plain unthemed AlertDialog, which both ANR'd on large projects and ignored
 * the app theme.
 */
fun showQuickOpenDialog(activity: MainActivity) {
    val projectDir = activity.studioProjectDir ?: run {
        Toast.makeText(activity, shellLoc(activity, "No project open", "열린 프로젝트가 없습니다"), Toast.LENGTH_SHORT).show()
        return
    }
    val density = activity.resources.displayMetrics.density
    fun dp(v: Int) = (v * density).toInt()
    val ignoredDirs = setOf(".git", ".gradle", "build", ".idea", "node_modules", ".kotlin")

    val container = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    val search = android.widget.EditText(activity).apply {
        hint = "File name…"
        setSingleLine(true)
        setTextColor(StudioUi.color(StudioUi.Text))
        setHintTextColor(StudioUi.color(StudioUi.Muted))
        setBackgroundResource(android.R.color.transparent)
        setPadding(dp(16), dp(12), dp(16), dp(12))
    }
    val list = ListView(activity).apply {
        divider = null
        setPadding(0, 0, 0, dp(4))
    }
    container.addView(search)
    container.addView(
        list,
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(380)),
    )

    val dialog = AlertDialog.Builder(activity)
        .setTitle(shellLoc(activity, "Quick Open", "빠른 열기"))
        .setView(container)
        .setNegativeButton("Cancel", null)
        .show()

    val all = mutableListOf<File>()
    val adapter = object : android.widget.BaseAdapter() {
        private var rows: List<File> = emptyList()
        fun submit(next: List<File>) { rows = next; notifyDataSetChanged() }
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = (convertView as? LinearLayout) ?: LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(10), dp(16), dp(10))
                background = StudioUi.ripple(activity, StudioUi.rounded(activity, fill = StudioUi.Surface, radiusDp = 0))
                addView(TextView(activity))
                addView(TextView(activity))
            }
            val file = rows[position]
            val prefix = projectDir.absolutePath + File.separator
            val rel = file.absolutePath.removePrefix(prefix)
            val name = row.getChildAt(0) as TextView
            val path = row.getChildAt(1) as TextView
            name.text = file.name
            name.setTextColor(StudioUi.color(StudioUi.Text))
            name.textSize = 14f
            path.text = rel.substringBeforeLast('/', "").ifEmpty { "·" }
            path.setTextColor(StudioUi.color(StudioUi.TextSoft))
            path.textSize = 11f
            return row
        }
    }
    list.adapter = adapter

    fun rank(files: List<File>, query: String): List<File> {
        if (query.isBlank()) return files.take(500)
        val q = query.lowercase()
        val prefix = projectDir.absolutePath + File.separator
        data class Hit(val file: File, val score: Int, val rel: String)
        val hits = mutableListOf<Hit>()
        for (f in files) {
            val rel = f.absolutePath.removePrefix(prefix).lowercase()
            val base = rel.substringAfterLast('/')
            val score = when {
                base == q -> 0
                base.startsWith(q) -> 1
                base.contains(q) -> 2
                rel.contains(q) -> 3
                else -> continue
            }
            hits.add(Hit(f, score, rel))
        }
        return hits.sortedWith(compareBy<Hit> { it.score }.thenBy { it.rel.length }).take(200).map { it.file }
    }

    fun refresh() {
        val query = search.text?.toString()?.trim().orEmpty()
        adapter.submit(rank(all, query))
    }

    search.addTextChangedListener(object : android.text.TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
        override fun onTextChanged(s: CharSequence?, st: Int, b: Int, a: Int) {}
        override fun afterTextChanged(s: android.text.Editable?) { refresh() }
    })
    search.setOnEditorActionListener { _, actionId, _ ->
        if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE ||
            actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        ) {
            val top = (list.adapter as? android.widget.BaseAdapter)
                ?.let { it.count > 0 }
            if (top == true) {
                dialog.dismiss()
                activity.studioOpenFileInEditor(rank(all, search.text?.toString()?.trim().orEmpty()).first())
            }
            true
        } else false
    }
    list.setOnItemClickListener { _, _, position, _ ->
        val file = adapter.getItem(position) ?: return@setOnItemClickListener
        dialog.dismiss()
        activity.studioOpenFileInEditor(file)
    }

    // Scan off the main thread; the dialog is already interactive with an
    // empty list, results stream in when the walk finishes.
    activity.studioScope.launch(kotlinx.coroutines.Dispatchers.IO) {
        val found = mutableListOf<File>()
        val stack = ArrayDeque<File>()
        stack.add(projectDir)
        while (stack.isNotEmpty() && found.size < 20_000) {
            val dir = stack.removeFirst()
            val entries = runCatching { dir.listFiles() }.getOrNull() ?: continue
            for (entry in entries.sortedBy { it.name.lowercase() }) {
                if (entry.isDirectory) {
                    if (entry.name !in ignoredDirs) stack.add(entry)
                } else if (entry.isFile) {
                    found.add(entry)
                }
            }
        }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            all.clear()
            all.addAll(found)
            refresh()
            if (found.isEmpty()) Toast.makeText(activity, shellLoc(activity, "No files found", "파일을 찾을 수 없습니다"), Toast.LENGTH_SHORT).show()
        }
    }
}

fun showRecentFilesDialog(activity: MainActivity) {
    val recent = activity.studioGetRecentFiles()
    if (recent.isEmpty()) { Toast.makeText(activity, shellLoc(activity, "No recent files", "최근 파일이 없습니다"), Toast.LENGTH_SHORT).show(); return }
    val items = recent.map { it.takeLast(40).toString() }.toTypedArray()
    val adapter = ArrayAdapter<String>(activity, android.R.layout.simple_list_item_1, items)
    val fullPaths = recent.toTypedArray()
    AlertDialog.Builder(activity)
        .setTitle(shellLoc(activity, "Recent Files", "최근 파일"))
        .setAdapter(adapter, { dialog: DialogInterface?, which: Int ->
            val file = File(fullPaths[which])
            if (file.exists()) activity.studioOpenFileInEditor(file)
            else Toast.makeText(activity, shellLoc(activity, "File not found: ${file.name}", "파일을 찾을 수 없음: ${file.name}"), Toast.LENGTH_SHORT).show()
        })
        .setNegativeButton("Cancel", null)
        .show()
}

fun showProjectStatsDialog(activity: MainActivity) {
    val projectDir = activity.studioProjectDir ?: return
    val progress = android.app.ProgressDialog(activity).apply {
        setTitle(AppLanguage.string(activity, R.string.stats_title))
        setMessage(shellLoc(activity, "Calculating…", "계산 중…"))
        isIndeterminate = true
        setCancelable(false)
        show()
    }
    activity.studioScope.launch(kotlinx.coroutines.Dispatchers.IO) {
        var fileCount = 0
        var lineCount = 0L
        var dirCount = 0
        projectDir.walkTopDown().forEach { f ->
            if (f.isDirectory) dirCount++
            else if (f.isFile && !f.path.contains("/.git/") && !f.path.contains("/.gradle/") && !f.path.contains("/build/")) {
                fileCount++
                try { lineCount += f.readLines().size } catch (_: Exception) {}
            }
        }
        withContext(kotlinx.coroutines.Dispatchers.Main) {
            runCatching { progress.dismiss() }
            val density = activity.resources.displayMetrics.density
            fun dp(v: Int) = (v * density).toInt()
            val layout = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(16), dp(16), dp(16))
            }
            layout.addView(TextView(activity).apply {
                text = AppLanguage.string(activity, R.string.stats_title)
                setTextColor(StudioUi.color(StudioUi.Text))
                textSize = 16f
                setTypeface(Typeface.DEFAULT_BOLD)
                setPadding(0, 0, 0, dp(8))
            })
            layout.addView(TextView(activity).apply {
                text = AppLanguage.string(activity, R.string.stats_summary)
                    .replace("%d", fileCount.toString())
                    .replace("%d", dirCount.toString())
                    .replace("%d", lineCount.toString())
                setTextColor(StudioUi.color(StudioUi.Text))
                textSize = 14f
                setTypeface(Typeface.create("monospace", Typeface.NORMAL))
                setPadding(0, 0, 0, dp(8))
            })
            AlertDialog.Builder(activity)
                .setTitle(AppLanguage.string(activity, R.string.stats_title))
                .setView(layout)
                .setPositiveButton(shellLoc(activity, "OK", "확인"), null)
                .show()
        }
    }
}

fun showFindInFilesDialog(activity: MainActivity) {
    val projectDir = activity.studioProjectDir ?: return
    val density = activity.resources.displayMetrics.density
    fun dp(v: Int) = (v * density).toInt()
    val queryInput = EditText(activity).apply { hint = shellLoc(activity, "Search text", "검색할 텍스트"); setPadding(dp(8), dp(8), dp(8), dp(8)) }
    val layout = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(16, 16, 16, 16)
        addView(TextView(activity).apply {
            text = AppLanguage.string(activity, R.string.find_in_files_title)
            setTextColor(StudioUi.color(StudioUi.Text))
            textSize = 14f
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(0, 0, 0, dp(8))
        })
        addView(queryInput)
    }
    AlertDialog.Builder(activity)
        .setTitle(AppLanguage.string(activity, R.string.find_in_files_title))
        .setView(layout)
        .setPositiveButton(shellLoc(activity, "Search", "검색")) { _, _ ->
            val query = queryInput.text.toString().trim()
            if (query.isBlank()) return@setPositiveButton
            val progress = android.app.ProgressDialog(activity).apply {
                setTitle(AppLanguage.string(activity, R.string.find_in_files_title))
                setMessage(shellLoc(activity, "Searching…", "검색 중…"))
                isIndeterminate = true
                setCancelable(false)
                show()
            }
            activity.studioScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                val results = mutableListOf<String>()
                projectDir.walkTopDown().forEach { f ->
                    if (results.size >= 200) return@forEach
                    if (f.isFile && !f.path.contains("/.git/") && !f.path.contains("/.gradle/") && !f.path.contains("/build/")) {
                        try {
                            val lines = f.readText(Charsets.UTF_8).lines()
                            for ((idx, l) in lines.withIndex()) {
                                if (l.contains(query, ignoreCase = true)) {
                                    results.add("${f.relativeTo(projectDir).path}:${idx + 1}: ${l.take(60).trim()}")
                                    if (results.size >= 200) break
                                }
                            }
                        } catch (_: Exception) {}
                    }
                }
                withContext(kotlinx.coroutines.Dispatchers.Main) {
                    runCatching { progress.dismiss() }
                    if (results.isEmpty()) Toast.makeText(activity, shellLoc(activity, "No results found", "결과를 찾을 수 없습니다"), Toast.LENGTH_SHORT).show()
                    else AlertDialog.Builder(activity).setTitle(shellLoc(activity, "Results (${results.size})", "결과 (${results.size})")).setMessage(results.joinToString("\n")).setPositiveButton(shellLoc(activity, "OK", "확인"), null).show()
                }
            }
        }
        .setNegativeButton("Cancel", null)
        .show()
}

private fun getKnownProjects(activity: MainActivity): List<File> {
    val projects = linkedSetOf<File>()
    activity.studioGetRecentProjects().asSequence().map(::File).filter { it.isDirectory }.forEach(projects::add)
    File(activity.filesDir, "workspace").listFiles()?.asSequence()?.filter { it.isDirectory }?.forEach(projects::add)
    return projects.toList()
}


@Composable
private fun LogcatPane(activity: MainActivity) {
    val ide = LocalIdeColors.current
    val lines = remember { mutableStateListOf<Pair<String, String>>() } // level -> raw line
    var paused by remember { mutableStateOf(false) }
    var levelFilter by remember { mutableStateOf(EditorSettings.logcatLevel(activity)) }
    var modeLabel by remember { mutableStateOf("") }
    // Settings → Logcat: text/app filter and column visibility, applied live.
    var textFilter by remember { mutableStateOf(EditorSettings.logcatFilterText(activity)) }
    var appFilter by remember { mutableStateOf(EditorSettings.logcatFilterApp(activity)) }
    val showTimestamp = EditorSettings.logcatShowTimestamp(activity)
    val showLevel = EditorSettings.logcatShowLevel(activity)
    val manager = remember {
        com.aide.mobilestudio.LogcatManager(
            activity,
            onLine = { raw, _ ->
                val level = when {
                    raw.contains(" E/") || raw.startsWith("E/") -> "E"
                    raw.contains(" W/") || raw.startsWith("W/") -> "W"
                    raw.contains(" I/") || raw.startsWith("I/") -> "I"
                    raw.contains(" D/") || raw.startsWith("D/") -> "D"
                    else -> "V"
                }
                lines.add(level to raw)
                if (lines.size > 1000) lines.removeAt(0)
            },
            onError = { err -> lines.add("E" to ("logcat: $err")) },
            onMode = { m -> modeLabel = m },
        )
    }
    DisposableEffect(manager) {
        manager.start()
        onDispose { manager.stop() }
    }
    LaunchedEffect(paused) {
        if (paused) manager.pause() else manager.resume()
    }

    val levels = listOf("V", "D", "I", "W", "E")
    val levelRank = mapOf("V" to 0, "D" to 1, "I" to 2, "W" to 3, "E" to 4)
    val minRank = levelRank[levelFilter] ?: 0
    val visible = lines.filter { (level, raw) ->
        (levelRank[level] ?: 0) >= minRank &&
            (textFilter.isBlank() || raw.contains(textFilter, ignoreCase = true)) &&
            (appFilter.isBlank() || raw.contains(appFilter, ignoreCase = true))
    }
    val scrollState = rememberScrollState()
    LaunchedEffect(visible.size) { scrollState.scrollTo(scrollState.maxValue) }

    Column(modifier = Modifier.fillMaxSize().background(Color(ide.p.editorBg))) {
        // Filter / control bar
        Row(
            modifier = Modifier.fillMaxWidth().height(34.dp).background(Color(ide.p.surface)).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            levels.forEach { lv ->
                Box(
                    modifier = Modifier
                        .padding(end = 4.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (levelFilter == lv) ide.accent.copy(alpha = 0.22f) else Color(ide.p.surface2))
                        .clickable { levelFilter = lv }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    contentAlignment = Alignment.Center,
                ) { Text(lv, color = if (levelFilter == lv) ide.accent else ide.textSoft, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
            }
            Spacer(modifier = Modifier.weight(1f))
            if (modeLabel.isNotBlank()) {
                Text(modeLabel, color = ide.muted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            }
            Text(if (paused) "▶" else "❚❚", color = if (paused) ide.success else ide.warning, fontSize = 12.sp, modifier = Modifier.clickable { paused = !paused }.padding(6.dp))
            Text("✕", color = ide.textSoft, fontSize = 14.sp, modifier = Modifier.clickable { lines.clear() }.padding(6.dp))
            Text("⧉", color = ide.textSoft, fontSize = 13.sp, modifier = Modifier.clickable {
                val text = visible.joinToString("\n") { it.second }
                val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("logcat", text))
                Toast.makeText(activity, shellLoc(activity, "Logcat copied", "로그캣을 복사했습니다"), Toast.LENGTH_SHORT).show()
            }.padding(6.dp))
        }
        // Live text filter row (logcat_filter_text / logcat_filter_app).
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(ide.p.surface))
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = textFilter,
                onValueChange = { textFilter = it },
                singleLine = true,
                textStyle = TextStyle(color = ide.text, fontSize = 10.sp, fontFamily = FontFamily.Monospace),
                cursorBrush = SolidColor(ide.accent),
                decorationBox = { inner ->
                    Box {
                        if (textFilter.isEmpty()) Text(shellLoc(activity, "filter text…", "필터 텍스트…"), color = ide.muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                        inner()
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .background(Color(ide.p.surface2), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            )
            Spacer(modifier = Modifier.width(4.dp))
            BasicTextField(
                value = appFilter,
                onValueChange = { appFilter = it },
                singleLine = true,
                textStyle = TextStyle(color = ide.text, fontSize = 10.sp, fontFamily = FontFamily.Monospace),
                cursorBrush = SolidColor(ide.accent),
                decorationBox = { inner ->
                    Box {
                        if (appFilter.isEmpty()) Text(shellLoc(activity, "app/tag…", "앱/태그…"), color = ide.muted, fontSize = 10.sp, fontFamily = FontFamily.Monospace)
                        inner()
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .background(Color(ide.p.surface2), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
        Box(modifier = Modifier.fillMaxSize().verticalScroll(scrollState).padding(8.dp)) {
            if (visible.isEmpty()) {
                Text(shellLoc(activity, "Waiting for logcat output…", "로그캣 출력을 기다리는 중…"), color = ide.muted, style = IdeMono.log)
            } else {
                Column {
                    visible.forEach { (level, raw) ->
                        val color = when (level) {
                            "E" -> ide.error
                            "W" -> ide.warning
                            "I" -> ide.info
                            else -> ide.textSoft
                        }
                        // logcat_show_timestamp / logcat_show_level strip the
                        // corresponding prefix columns from the rendered line.
                        var text = raw
                        if (!showLevel) {
                            text = text.replace(Regex("(?m)^([VDEIWF])/\\s*"), "")
                        }
                        if (!showTimestamp) {
                            text = text.replace(Regex("^\\d{2}-\\d{2}\\s+\\d{2}:\\d{2}:\\d{2}\\.\\d+\\s+"), "")
                        }
                        Text(text = text, color = color, style = IdeMono.log, fontSize = 10.sp)
                    }
                }
            }
        }
    }
}

/** Pairs of (display label, action id) shown in the command palette. */
private data class PaletteCommand(val label: String, val action: String)

@Composable
private fun CommandPaletteOverlay(
    activity: MainActivity,
    onRun: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val ide = LocalIdeColors.current
    val commands = remember {
        listOf(
            PaletteCommand(AppLanguage.string(activity, R.string.action_new_file), "new_file"),
            PaletteCommand(AppLanguage.string(activity, R.string.newproject_title), "new_project"),
            PaletteCommand(AppLanguage.string(activity, R.string.action_open_project), "open_project"),
            PaletteCommand(AppLanguage.string(activity, R.string.action_save), "save"),
            PaletteCommand(AppLanguage.string(activity, R.string.action_settings), "settings"),
            PaletteCommand(AppLanguage.string(activity, R.string.tab_build), "pane_buildlog"),
            PaletteCommand(AppLanguage.string(activity, R.string.tab_problems), "pane_problems"),
            PaletteCommand(AppLanguage.string(activity, R.string.tab_shell), "pane_terminal"),
            PaletteCommand(AppLanguage.string(activity, R.string.tab_logcat), "pane_logcat"),
            PaletteCommand(shellLoc(activity, "Run 'app'", "'app' 실행"), "run"),
            PaletteCommand(shellLoc(activity, "Build", "빌드"), "build"),
            PaletteCommand(shellLoc(activity, "Stop Build", "빌드 중지"), "stop_build"),
            PaletteCommand(shellLoc(activity, "Find", "찾기"), "find"),
            PaletteCommand(AppLanguage.string(activity, R.string.find_in_files_title), "find_in_files"),
            PaletteCommand(shellLoc(activity, "Git", "Git"), "git"),
            PaletteCommand(shellLoc(activity, "Device Manager", "기기 관리자"), "device_manager"),
            PaletteCommand(shellLoc(activity, "SDK Manager", "SDK 관리자"), "sdk_manager"),
            PaletteCommand(shellLoc(activity, "File Manager", "파일 관리자"), "file_manager"),
            PaletteCommand(shellLoc(activity, "Terminal", "터미널"), "terminal"),
            PaletteCommand(shellLoc(activity, "Recent Projects", "최근 프로젝트"), "recent_projects"),
            PaletteCommand(shellLoc(activity, "Go to File… (Quick Open)", "파일로 이동… (빠른 열기)"), "quick_open"),
            PaletteCommand(AppLanguage.string(activity, R.string.stats_title), "project_stats"),
        )
    }
    var query by remember { mutableStateOf("") }
    val results = remember(query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) commands else commands.filter { it.label.lowercase().contains(q) }
    }
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }

    Box(
        modifier = Modifier.fillMaxSize().background(Color(0x88000000)).clickable(enabled = true, onClick = onDismiss),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 48.dp, start = 16.dp, end = 16.dp)
                .heightIn(max = 480.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(ide.p.card))
                .border(1.dp, ide.border, RoundedCornerShape(8.dp))
                .clickable(enabled = false) {},
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().background(Color(ide.p.surface)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("›", color = ide.accent, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(8.dp))
                BasicTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    cursorBrush = SolidColor(ide.accent),
                    textStyle = TextStyle(color = ide.text, fontSize = 14.sp),
                    modifier = Modifier.weight(1f).focusRequester(focusRequester),
                    decorationBox = { inner ->
                        if (query.isEmpty()) Text(shellLoc(activity, "Type a command…", "명령을 입력하세요…"), color = ide.muted, fontSize = 14.sp)
                        inner()
                    },
                )
            }
            IdeDivider()
            Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(8.dp)) {
                if (results.isEmpty()) {
                    Text(shellLoc(activity, "No matching commands", "일치하는 명령 없음"), color = ide.muted, fontSize = 12.sp, modifier = Modifier.padding(12.dp))
                } else {
                    results.forEach { cmd ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(4.dp))
                                .clickable { onRun(cmd.action) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(cmd.label, color = ide.text, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }
}

fun openPythonPackageManager(ctx: Context) {
    PythonPackageManagerActivity.start(ctx)
}
