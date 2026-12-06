package com.aide.mobilestudio

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aide.mobilestudio.ui.ide.IdeAction
import com.aide.mobilestudio.ui.ide.IdeColors
import com.aide.mobilestudio.ui.ide.IdeDimens
import com.aide.mobilestudio.ui.ide.IdeDot
import com.aide.mobilestudio.ui.ide.IdeDrawerMenu
import com.aide.mobilestudio.ui.ide.IdeMainLayout
import com.aide.mobilestudio.ui.ide.IdeMenuGroup
import com.aide.mobilestudio.ui.ide.IdeMenuItem
import com.aide.mobilestudio.ui.ide.IdeMono
import com.aide.mobilestudio.ui.ide.IdeStatusStrip
import com.aide.mobilestudio.ui.ide.LocalIdeColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class AndroidShellActivity : AppCompatActivity() {
    companion object {
        private const val EXTRA_CWD = "cwd"
        private const val MAX_LINES = 2_000

        fun start(context: Context, cwd: File?) {
            context.startActivity(
                Intent(context, AndroidShellActivity::class.java)
                    .putExtra(EXTRA_CWD, cwd?.absolutePath)
            )
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val lines = mutableStateListOf<TerminalLine>()
    private var cwdState by mutableStateOf<File?>(null)
    private var inputState by mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(""))
    private var runningState by mutableStateOf(false)
    private var activeJob: Job? = null

    /** Sent commands for ↑/↓ recall, oldest first; index walks from the end. */
    private val commandHistory = mutableListOf<String>()
    private var historyIndex = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // term_confirm_exit (Settings → Terminal): a running command asks
        // before the screen closes and kills it.
        onBackPressedDispatcher.addCallback(
            this,
            object : androidx.activity.OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (EditorSettings.terminalConfirmExit(this@AndroidShellActivity) && runningState) {
                        AlertDialog.Builder(this@AndroidShellActivity)
                            .setTitle("Exit terminal?")
                            .setMessage("A command is still running. Stop it and exit?")
                            .setPositiveButton("Exit") { _, _ -> finish() }
                            .setNegativeButton("Stay", null)
                            .show()
                    } else {
                        finish()
                    }
                }
            },
        )
        cwdState = resolveInitialCwd()
        appendLine(TerminalKind.Info, "MobileStudio AndroidShell")
        appendLine(TerminalKind.Info, "cwd=${cwdState?.absolutePath}")
        appendLine(TerminalKind.Info, "Type 'tools help' for the package manager.")
        setContent {
            AndroidShellScreen(
                cwd = cwdState?.absolutePath.orEmpty(),
                input = inputState,
                running = runningState,
                lines = lines,
                onInputChange = { inputState = it },
                onRun = { runInput(asAi = false) },
                onAskAi = { runInput(asAi = true) },
                onStop = { stopActiveJob() },
                onHistoryUp = { recallHistory(-1) },
                onHistoryDown = { recallHistory(+1) },
                onClear = {
                    lines.clear()
                    appendLine(TerminalKind.Info, "cwd=${cwdState?.absolutePath}")
                },
                onFinish = { finish() }
            )
        }
    }

    /** ↑/↓ through sent commands; a fresh edit restarts from the newest. */
    private fun recallHistory(step: Int) {
        if (commandHistory.isEmpty()) return
        historyIndex = (historyIndex + step).coerceIn(0, commandHistory.size - 1)
        val text = commandHistory[commandHistory.size - 1 - historyIndex]
        inputState = androidx.compose.ui.text.input.TextFieldValue(
            text,
            androidx.compose.ui.text.TextRange(text.length),
        )
    }

    override fun onDestroy() {
        activeJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun runInput(asAi: Boolean) {
        val raw = inputState.text.trim()
        if (raw.isBlank() || runningState) return
        inputState = androidx.compose.ui.text.input.TextFieldValue("")
        historyIndex = -1
        if (commandHistory.lastOrNull() != raw) commandHistory.add(raw)
        if (asAi || raw.startsWith("ai ", ignoreCase = true)) {
            appendLine(TerminalKind.Info, "AI is disabled. Use OpenCode (opencode) CLI instead.")
            return
        }
        appendLine(TerminalKind.Command, "$ $raw")
        when {
            raw == "clear" -> {
                lines.clear()
                appendLine(TerminalKind.Info, "cwd=${cwdState?.absolutePath}")
            }
            raw == "pwd" -> appendLine(TerminalKind.Output, cwdState?.absolutePath.orEmpty())
            raw.startsWith("cd ") -> changeDirectory(raw.removePrefix("cd ").trim())
            // tools 패키지 관리자 (런타임 도구 + GitHub 레포)
            raw == "tools" || raw.startsWith("tools ") -> runToolsCommand(raw)
            // clang 도구 설치 (기존 명령 유지)
            raw.startsWith("tool install ") -> runToolInstall(raw)
            // Java/Kotlin 스크립트 실행 (python 스타일)
            matchesKotlinRun(raw) -> runKotlinScript(raw)
            matchesJavaRun(raw)   -> runJavaScript(raw)
            matchesLuaRun(raw)    -> runLuaScript(raw)
            // 그 외 모든 명령어는 쉘에서 실행
            else -> runShellCommand(raw)
        }
    }

    /**
     * `tools` — the shell package manager, mirroring the IDE terminal:
     * list / installed / install <name> / install <owner>/<repo>[@tag].
     */
    private fun runToolsCommand(raw: String) {
        val parts = raw.split("\\s+".toRegex())
        when {
            parts.size == 1 || parts.getOrNull(1) == "help" -> {
                appendLine(TerminalKind.Info, "Usage:")
                appendLine(TerminalKind.Info, "  tools list                    — available tools")
                appendLine(TerminalKind.Info, "  tools installed               — GitHub-installed tools")
                appendLine(TerminalKind.Info, "  tools install <name>          — bundled tool (tree, jq, htop, nano, …)")
                appendLine(TerminalKind.Info, "  tools install <owner>/<repo>  — latest release from a GitHub repo")
                appendLine(TerminalKind.Info, "  tools install <owner>/<repo>@<tag>")
            }
            parts.getOrNull(1) == "list" -> {
                for ((name, desc, installed) in RuntimeToolsInstaller.listTools(this)) {
                    appendLine(if (installed) TerminalKind.Success else TerminalKind.Output,
                        "  ${if (installed) "[x]" else "[ ]"} $name — $desc")
                }
            }
            parts.getOrNull(1) == "installed" -> {
                val gh = RuntimeToolsInstaller.installedFromGitHub(this)
                if (gh.isEmpty()) appendLine(TerminalKind.Output, "  (none)")
                else gh.forEach { appendLine(TerminalKind.Output, "  $it") }
            }
            parts.getOrNull(1) == "install" -> {
                val target = parts.getOrNull(2)?.trim().orEmpty()
                if (target.isEmpty()) {
                    appendLine(TerminalKind.Error, "tools install: missing argument (name or owner/repo)")
                    return
                }
                val ghSpec = Regex("^[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+(@\\S+)?$").find(target) != null
                scope.launch(Dispatchers.IO) {
                    val ok = if (ghSpec) {
                        RuntimeToolsInstaller.installFromGitHub(this@AndroidShellActivity, target) { msg ->
                            runOnUiThread { appendLine(TerminalKind.Output, "  $msg") }
                        }
                    } else {
                        RuntimeToolsInstaller.installTool(this@AndroidShellActivity, target) { msg ->
                            runOnUiThread { appendLine(TerminalKind.Output, "  $msg") }
                        }
                    }
                    runOnUiThread {
                        appendLine(if (ok) TerminalKind.Success else TerminalKind.Error,
                            if (ok) "[OK] $target installed" else "[FAIL] $target install failed")
                    }
                }
            }
            else -> appendLine(TerminalKind.Error, "tools: unknown subcommand '${parts[1]}' (try: tools help)")
        }
    }

    /** Legacy `tool install <clang-tool>` → DownloadCenter clang toolchain. */
    private fun runToolInstall(raw: String) {
        val toolName = raw.removePrefix("tool install ").trim()
        appendLine(TerminalKind.Info, "Installing clang tool: $toolName …")
        DownloadCenter.installTool(toolName, this) { success ->
            appendLine(if (success) TerminalKind.Success else TerminalKind.Error,
                if (success) "[OK] $toolName installed" else "[FAIL] $toolName install failed")
        }
    }

    /** Returns true for: `kotlin foo.kt [args]` or `kotlinc foo.kt [args]` */
    private fun matchesKotlinRun(raw: String): Boolean {
        val tok = raw.trim().split("\\s+".toRegex(), limit = 2)
        val cmd = tok.firstOrNull()?.lowercase() ?: return false
        if (cmd != "kotlin" && cmd != "kotlinc") return false
        val rest = tok.getOrNull(1) ?: return false
        val file = rest.trim().split("\\s+".toRegex()).firstOrNull() ?: return false
        return file.endsWith(".kt", ignoreCase = true) ||
                file.endsWith(".kts", ignoreCase = true)
    }

    /** Returns true for: `java Foo.java [args]` */
    private fun matchesJavaRun(raw: String): Boolean {
        val tok = raw.trim().split("\\s+".toRegex(), limit = 2)
        if (tok.firstOrNull()?.lowercase() != "java") return false
        val rest = tok.getOrNull(1) ?: return false
        val file = rest.trim().split("\\s+".toRegex()).firstOrNull() ?: return false
        return file.endsWith(".java", ignoreCase = true)
    }

    /**
     * Kotlin script runner:
     *  .kts  → kotlinc -script foo.kts [args]           (direct interpreter mode)
     *  .kt   → kotlinc foo.kt -include-runtime -d out.jar && java -jar out.jar [args]
     *
     * exec_redirect.so is set as LD_PRELOAD in buildShellEnv; java/kotlinc in
     * filesDir execute via memfd_create even on noexec partitions.
     */
    private fun runKotlinScript(raw: String) {
        val parts     = raw.trim().split("\\s+".toRegex())
        val filePart  = parts.drop(1).firstOrNull() ?: return
        val extraArgs = parts.drop(2).joinToString(" ")

        val cwd      = cwdState ?: resolveInitialCwd()
        val fileObj  = if (filePart.startsWith("/")) File(filePart) else File(cwd, filePart)
        val tmp      = File(cacheDir, "ktscript").apply { mkdirs() }
        val env      = buildShellEnv(cwd)
        val kotlincBin = findKotlinc(env["PATH"])

        if (kotlincBin == null) {
            appendLine(TerminalKind.Error,
                "kotlinc not found. Install via Build Tools > Toolchain, or place kotlinc in PATH.")
            return
        }

        val cmd = if (fileObj.extension.equals("kts", ignoreCase = true)) {
            // .kts ? direct script mode
            buildString {
                append(quote(kotlincBin)); append(" -script ")
                append(quote(fileObj.absolutePath))
                if (extraArgs.isNotBlank()) { append(' '); append(extraArgs) }
            }
        } else {
            // .kt ? compile-then-run
            val jar = File(tmp, "${fileObj.nameWithoutExtension}.jar")
            buildString {
                append(quote(kotlincBin)); append(' ')
                append(quote(fileObj.absolutePath))
                append(" -include-runtime -d ")
                append(quote(jar.absolutePath))
                append(" && java -jar ")
                append(quote(jar.absolutePath))
                if (extraArgs.isNotBlank()) { append(' '); append(extraArgs) }
            }
        }

        appendLine(TerminalKind.Info, "> kotlin-run: $cmd")
        runShellCommand(cmd)
    }

    /**
     * Java source runner:
     *  javac Foo.java -d /cache/jscript && java -cp /cache/jscript Foo [args]
     *
     * exec_redirect.so handles noexec for javac/java binaries.
     */
    private fun runJavaScript(raw: String) {
        val parts     = raw.trim().split("\\s+".toRegex())
        val filePart  = parts.drop(1).firstOrNull() ?: return
        val extraArgs = parts.drop(2).joinToString(" ")

        val cwd      = cwdState ?: resolveInitialCwd()
        val fileObj  = if (filePart.startsWith("/")) File(filePart) else File(cwd, filePart)
        val tmp      = File(cacheDir, "jscript").apply { mkdirs() }
        val className = fileObj.nameWithoutExtension

        val cmd = buildString {
            append("javac ")
            append(quote(fileObj.absolutePath))
            append(" -d ")
            append(quote(tmp.absolutePath))
            append(" && java -cp ")
            append(quote(tmp.absolutePath))
            append(' ')
            append(className)
            if (extraArgs.isNotBlank()) { append(' '); append(extraArgs) }
        }

        appendLine(TerminalKind.Info, "> java-run: $cmd")
        runShellCommand(cmd)
    }

    /** Returns true only when the native Lua 5.4 interpreter is unavailable. */
    private fun matchesLuaRun(raw: String): Boolean {
        val tok = raw.trim().split("\\s+".toRegex(), limit = 2)
        val cmd = tok.firstOrNull()?.lowercase() ?: return false
        if (cmd != "lua") return false
        // Prefer the packaged native interpreter: it matches `luac`'s 5.4
        // bytecode and handles every option (-e, stdin, REPL) through the
        // shell. The in-process LuaJ runner is only a fallback for builds
        // where liblua.so is missing.
        val native = runCatching { File(LuaTools.sync(this), "lua") }.getOrNull()
        if (native?.exists() == true) return false
        return true
    }

    /**
     * Lua script runner using LuaJ (in-process, no external binary needed).
     * Supports: `lua script.lua [args]`
     * Also: `lua -e "code"` for inline code.
     * Captures print() output and displays it.
     */
    private fun runLuaScript(raw: String) {
        val parts = raw.trim().split("\\s+".toRegex())
        if (parts.size < 2) {
            appendLine(TerminalKind.Error, "Usage: lua <file.lua> [args] or lua -e \"code\"")
            return
        }
        val cwd = cwdState ?: resolveInitialCwd()
        scope.launch(Dispatchers.IO) {
            try {
                val globals = org.luaj.vm2.lib.jse.JsePlatform.standardGlobals()

                // Capture print() output in buffer (can't use withContext in non-suspend invoke)
                val outputLines = mutableListOf<String>()
                globals["print"] = object : org.luaj.vm2.lib.VarArgFunction() {
                    override fun invoke(args: org.luaj.vm2.Varargs): org.luaj.vm2.LuaValue {
                        val sb = StringBuilder()
                        for (i in 1..args.narg()) {
                            if (i > 1) sb.append('\t')
                            sb.append(args.checkjstring(i))
                        }
                        outputLines.add(sb.toString())
                        return org.luaj.vm2.LuaValue.NIL
                    }
                }

                val argTable = org.luaj.vm2.LuaValue.tableOf()
                val isInline = parts[1] == "-e"
                val luaCode: String
                val scriptArgs: List<String>

                if (isInline) {
                    luaCode = parts.drop(2).joinToString(" ")
                    scriptArgs = emptyList()
                } else {
                    val filePart = parts[1]
                    val fileObj = if (filePart.startsWith("/")) File(filePart) else File(cwd, filePart)
                    if (!fileObj.exists()) {
                        withContext(Dispatchers.Main) {
                            appendLine(TerminalKind.Error, "File not found: ${fileObj.absolutePath}")
                        }
                        return@launch
                    }
                    luaCode = fileObj.readText()
                    scriptArgs = parts.drop(2)
                }

                for ((i, arg) in scriptArgs.withIndex()) {
                    argTable.set(i + 1, arg)
                }
                globals["arg"] = argTable

                withContext(Dispatchers.Main) {
                    appendLine(TerminalKind.Info, "> lua ${if (isInline) "-e ..." else parts[1]}")
                }

                val chunk = globals.load(luaCode)
                chunk.call()

                // Post all captured output
                for (line in outputLines) {
                    withContext(Dispatchers.Main) {
                        appendLine(TerminalKind.Output, line)
                    }
                }

                withContext(Dispatchers.Main) {
                    appendLine(TerminalKind.Success, "[lua completed]")
                }
            } catch (e: Exception) {
                val msg = e.message ?: e.javaClass.simpleName
                withContext(Dispatchers.Main) {
                    appendLine(TerminalKind.Error, "Lua error: $msg")
                }
            }
        }
    }

    /** Locates a usable kotlinc binary by searching PATH then common toolchain dirs. */
    private fun findKotlinc(path: String?): String? {
        val names = listOf("kotlinc", "kotlinc-jvm", "kotlin")
        for (dir in (path ?: "").split(":").filter { it.isNotBlank() }) {
            for (name in names) {
                val f = File(dir, name)
                if (f.canExecute()) return f.absolutePath
            }
        }
        // Fallback: look in common toolchain location
        val toolchainBin = File(filesDir, "toolchain/kotlin/bin")
        for (name in names) {
            val f = File(toolchainBin, name)
            if (f.isFile) return f.absolutePath    // exec_redirect handles noexec
        }
        return null
    }

    private fun runShellCommand(
        command: String,
        onDone: (() -> Unit)? = null
    ) {
        val current = cwdState ?: resolveInitialCwd()
        activeJob = scope.launch {
            runningState = true
            val result = withContext(Dispatchers.IO) {
                ShellRunner.runSh(
                    context = this@AndroidShellActivity,
                    command = command,
                    cwd = current,
                    env = buildShellEnv(current),
                    timeoutMs = 0L
                ) { line ->
                    runOnUiThread { appendLine(classifyLine(line), stripAnsiLine(line)) }
                }
            }
            appendLine(if (result.exitCode == 0) TerminalKind.Success else TerminalKind.Error, "exit=${result.exitCode} runner=${result.strategy}")
            if (result.error.isNotBlank()) appendLine(TerminalKind.Error, "error=${result.error}")
            runningState = false
            activeJob = null
            onDone?.invoke()
        }
    }



    private fun changeDirectory(rawPath: String) {
        val target = when {
            rawPath.isBlank() || rawPath == "~" -> filesDir
            File(rawPath).isAbsolute -> File(rawPath)
            else -> File(cwdState ?: filesDir, rawPath)
        }
        val canonical = runCatching { target.canonicalFile }.getOrDefault(target)
        if (canonical.isDirectory) {
            cwdState = canonical
            appendLine(TerminalKind.Info, "cwd=${canonical.absolutePath}")
        } else {
            appendLine(TerminalKind.Error, "cd: no such directory: $rawPath")
        }
    }

    private fun stopActiveJob() {
        activeJob?.cancel()
        activeJob = null
        runningState = false
        appendLine(TerminalKind.Error, "^C")
    }

    private fun appendLine(kind: TerminalKind, text: String) {
        lines += TerminalLine(kind, text)
        while (lines.size > MAX_LINES) lines.removeAt(0)
        // Feed the VT100 emulator with kind-colored ANSI so the Termux-style
        // screen renders the same transcript with real colors.
        val ansi = when (kind) {
            TerminalKind.Command -> "\u001B[36m"
            TerminalKind.Error -> "\u001B[31m"
            TerminalKind.Success -> "\u001B[32m"
            TerminalKind.Warning -> "\u001B[33m"
            TerminalKind.Info -> "\u001B[90m"
            else -> ""
        }
        runCatching {
            shellEmulator.processString("$ansi$text\u001B[0m\n")
        }
    }

    /** VT100 screen backing the transcript (rendered by TerminalScreenView). */
    private val shellEmulator by lazy {
        com.aide.mobilestudio.terminal.TerminalEmulator(cols = 80, rows = 24)
    }

    /** Strips ANSI escape sequences (CSI/OSC) that garble TUI apps like opencode. */
    private fun stripAnsiLine(s: String): String =
        s.replace(Regex("\u001B\\[[0-9;?]*[ -/]*[@-~]|\u001B\\][^\u0007\u001B]*(\u0007|\u001B\\\\)"), "")

    private fun classifyLine(line: String): TerminalKind = when {
        line.contains("error", ignoreCase = true) || line.contains("failed", ignoreCase = true) -> TerminalKind.Error
        line.contains("warning", ignoreCase = true) -> TerminalKind.Warning
        line.contains("success", ignoreCase = true) || line.contains("BUILD SUCCESSFUL") -> TerminalKind.Success
        else -> TerminalKind.Output
    }

    private fun resolveInitialCwd(): File {
        val explicit = intent.getStringExtra(EXTRA_CWD)
            ?.let { File(it) }
            ?.takeIf { it.isDirectory }
        if (explicit != null) return explicit
        return File(filesDir, "MobileStudio").apply { mkdirs() }
    }

    private fun buildShellEnv(current: File): Map<String, String> {
        val toolchain = ToolchainManager(this)
        val jdk = toolchain.activeJdkHome()
            ?: toolchain.resolveJdkHome(File(filesDir, "toolchain/jdk/lib/jvm/java-17-openjdk"))
            ?: toolchain.resolveJdkHome(File(filesDir, "toolchain/jdk/jdk-21"))
        val sdk = toolchain.activeDir(ToolchainManager.Kind.SDK)
            ?: File(filesDir, "toolchain/sdk/android-34").takeIf { it.exists() }
        val ndk = toolchain.activeDir(ToolchainManager.Kind.NDK)
        val ndkDirs = collectInstalledNdkDirs(sdk, ndk)
        val cmake = toolchain.activeDir(ToolchainManager.Kind.CMAKE)
        val gradle = toolchain.activeDir(ToolchainManager.Kind.GRADLE)
        val python = toolchain.activeDir(ToolchainManager.Kind.PYTHON)
        val nativeToolShell = prepareNativeToolShimScript()
        val nativeLibDir = applicationInfo.nativeLibraryDir
        val tmp = File(cacheDir, "android_shell_tmp").apply { mkdirs() }
        val runtimeToolsBin = RuntimeToolsInstaller.binDir(this).takeIf { it.isDirectory }
        val pathParts = buildList {
            // Tool auto-resolution: every known tool found anywhere (with its
            // libraries wired) resolves through the wrapper farm first.
            runCatching { ToolResolver.syncWrappers(this@AndroidShellActivity) }
            add(ToolResolver.autowrapDir(this@AndroidShellActivity).absolutePath)
            add("/system/bin")
            add("/system/xbin")
            add(current.absolutePath)
            runtimeToolsBin?.let { add(it.absolutePath) }
            jdk?.let { add(File(it, "bin").absolutePath) }
            gradle?.let { add(File(it, "bin").absolutePath) }
            sdk?.let {
                add(File(it, "platform-tools").absolutePath)
                add(File(it, "cmdline-tools/latest/bin").absolutePath)
                add(File(it, "cmdline-tools/bin").absolutePath)
            }
            cmake?.let { add(File(it, "bin").absolutePath) }
            ndkDirs.forEach { add(File(it, "toolchains/llvm/prebuilt/linux-x86_64/bin").absolutePath) }
            python?.let {
                add(File(it, "bin").absolutePath)
                add(File(it, "local/bin").absolutePath)
            }
            runCatching { LuaTools.sync(this@AndroidShellActivity) }
                .getOrNull()
                ?.let { add(it.absolutePath) }
        }.distinct().joinToString(":")
        val ldParts = buildList {
            jdk?.let {
                add(File(it, "lib/server").absolutePath)
                add(File(it, "lib").absolutePath)
                add(File(it, "lib/jli").absolutePath)
            }
            cmake?.let {
                add(File(it, "bin").absolutePath)
                add(File(it, "lib").absolutePath)
            }
            add(nativeLibDir)
            add("/system/lib64")
            add("/system/lib")
        }.distinct().joinToString(":")
        return buildMap {
            put("HOME", filesDir.absolutePath)
            put("TMPDIR", tmp.absolutePath)
            put("PATH", pathParts)
            put("LD_LIBRARY_PATH", ldParts)
            put("MOBILESTUDIO_NATIVE_TOOL_SHELL", nativeToolShell.absolutePath)
            put("MOBILESTUDIO_NATIVE_LIB_DIR", nativeLibDir)
            put("MOBILESTUDIO_APK_PATH", applicationInfo.sourceDir)
            put("MOBILESTUDIO_CODE_CACHE", codeCacheDir.absolutePath)
            File(nativeLibDir, "libexec_redirect.so").takeIf { it.exists() }?.let {
                put("LD_PRELOAD", it.absolutePath)
            }
            jdk?.let { put("JAVA_HOME", it.absolutePath) }
            sdk?.let {
                put("ANDROID_HOME", it.absolutePath)
                put("ANDROID_SDK_ROOT", it.absolutePath)
            }
            ndk?.let {
                put("ANDROID_NDK_HOME", it.absolutePath)
                put("ANDROID_NDK_ROOT", it.absolutePath)
            }
            put("MOBILESTUDIO_LLVM_SEARCH_ROOTS", ndkDirs.joinToString(":") { it.absolutePath })
            gradle?.let { put("GRADLE_HOME", it.absolutePath) }
            python?.let {
                put("PYTHONHOME", it.absolutePath)
                put("PYTHONUSERBASE", File(filesDir, "toolchain/python-user").apply { mkdirs() }.absolutePath)
                put("PIP_CACHE_DIR", File(cacheDir, "pip").apply { mkdirs() }.absolutePath)
            }
            put("GRADLE_USER_HOME", File(filesDir, ".gradle").apply { mkdirs() }.absolutePath)
            // Do not force daemon OFF here; project/user gradle.properties governs.
            put("GRADLE_OPTS", "-Djava.io.tmpdir=${tmp.absolutePath}")
        }
    }

    private fun collectInstalledNdkDirs(sdk: File?, activeNdk: File?): List<File> {
        val candidates = buildList {
            activeNdk?.let { add(it) }
            File(filesDir, "toolchain/ndk").listFiles()?.forEach { if (it.isDirectory) add(it) }
            File(filesDir, "toolchain/sdk").listFiles()?.forEach { sdkDir ->
                if (sdkDir.isDirectory) {
                    File(sdkDir, "ndk").listFiles()?.forEach { if (it.isDirectory) add(it) }
                }
            }
            sdk?.let {
                File(it, "ndk").listFiles()?.forEach { ndkDir -> if (ndkDir.isDirectory) add(ndkDir) }
            }
        }
        return candidates
            .map { runCatching { it.canonicalFile }.getOrDefault(it) }
            .distinctBy { it.absolutePath }
            .filter { File(it, "source.properties").exists() || File(it, "toolchains/llvm").exists() }
    }

    private fun prepareNativeToolShimScript(): File {
        val script = File(codeCacheDir, "android_shell_native_tool_shim.sh")
        val text = """
            #!/system/bin/sh
            unset LD_PRELOAD
            TOOL="${'$'}1"
            shift
            APP_PROCESS=/system/bin/app_process64
            [ -x "${'$'}APP_PROCESS" ] || APP_PROCESS=/system/bin/app_process
            export CLASSPATH=${quote(applicationInfo.sourceDir)}
            export MOBILESTUDIO_APK_PATH=${quote(applicationInfo.sourceDir)}
            export MOBILESTUDIO_NATIVE_LIB_DIR=${quote(applicationInfo.nativeLibraryDir)}
            exec "${'$'}APP_PROCESS" /system/bin --application --nice-name=mobilestudio_android_shell_tool com.aide.mobilestudio.NativeBuildToolShim "${'$'}TOOL" "${'$'}@"
        """.trimIndent() + "\n"
        if (!script.exists() || script.readText() != text) {
            script.writeText(text)
        }
        script.setReadable(true, false)
        script.setExecutable(true, false)
        return script
    }

    private fun quote(value: String): String = "'" + value.replace("'", "'\"'\"'") + "'"
}

private data class TerminalLine(
    val kind: TerminalKind,
    val text: String
)

private enum class TerminalKind {
    Command,
    Output,
    Ai,
    Info,
    Success,
    Warning,
    Error
}

/** Line-mode shell keys — same layout as the IDE terminal, adapted actions. */
private enum class ShellExtraKey(val label: String) {
    ESC("ESC"), IME("≡"), TAB("⇕"), HOME("HOME"), UP("↑"), END("END"), PGUP("PGUP"),
    PASTE("⇄"), CTRL("CTRL"), ALT("ALT"), LEFT("←"), DOWN("↓"), RIGHT("→"), PGDN("PGDN"),
}

private val SHELL_KEY_ROW_1 = listOf(
    ShellExtraKey.ESC, ShellExtraKey.IME, ShellExtraKey.TAB, ShellExtraKey.HOME,
    ShellExtraKey.UP, ShellExtraKey.END, ShellExtraKey.PGUP,
)
private val SHELL_KEY_ROW_2 = listOf(
    ShellExtraKey.PASTE, ShellExtraKey.CTRL, ShellExtraKey.ALT, ShellExtraKey.LEFT,
    ShellExtraKey.DOWN, ShellExtraKey.RIGHT, ShellExtraKey.PGDN,
)

@Composable
private fun AndroidShellScreen(
    cwd: String,
    input: androidx.compose.ui.text.input.TextFieldValue,
    running: Boolean,
    lines: List<TerminalLine>,
    onInputChange: (androidx.compose.ui.text.input.TextFieldValue) -> Unit,
    onRun: () -> Unit,
    onAskAi: () -> Unit,
    onStop: () -> Unit,
    onHistoryUp: () -> Unit,
    onHistoryDown: () -> Unit,
    onClear: () -> Unit,
    onFinish: () -> Unit
) {
    val ide = LocalIdeColors.current
    val listState = rememberLazyListState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val composableScope = androidx.compose.runtime.rememberCoroutineScope()

    // Terminals stay pinned to the newest line.
    LaunchedEffect(lines.size) {
        if (lines.isNotEmpty()) listState.scrollToItem(lines.lastIndex)
    }

    fun insertAtCursor(text: String) {
        val start = input.selection.start.coerceIn(0, input.text.length)
        val end = input.selection.end.coerceIn(0, input.text.length)
        val lo = minOf(start, end)
        val hi = maxOf(start, end)
        val nextText = input.text.substring(0, lo) + text + input.text.substring(hi)
        val cursor = lo + text.length
        onInputChange(
            androidx.compose.ui.text.input.TextFieldValue(nextText, androidx.compose.ui.text.TextRange(cursor)),
        )
    }

    fun moveCursor(delta: Int) {
        val cursor = (input.selection.end + delta).coerceIn(0, input.text.length)
        onInputChange(
            input.copy(selection = androidx.compose.ui.text.TextRange(cursor)),
        )
    }

    fun handleExtraKey(key: ShellExtraKey) {
        when (key) {
            ShellExtraKey.ESC -> onInputChange(
                androidx.compose.ui.text.input.TextFieldValue(""),
            )
            ShellExtraKey.IME -> {
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
                imm?.toggleSoftInput(0, 0)
            }
            ShellExtraKey.TAB -> insertAtCursor("\t")
            ShellExtraKey.HOME -> { composableScope.launch { listState.scrollToItem(0) } }
            ShellExtraKey.UP -> onHistoryUp()
            ShellExtraKey.END -> { if (lines.isNotEmpty()) composableScope.launch { listState.scrollToItem(lines.lastIndex) } }
            ShellExtraKey.PGUP -> {
                val target = (listState.firstVisibleItemIndex - 10).coerceAtLeast(0)
                composableScope.launch { listState.scrollToItem(target) }
            }
            ShellExtraKey.PASTE -> {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                val text = cm?.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                if (text.isNotEmpty()) insertAtCursor(text)
            }
            // Line mode: CTRL+C interrupts a running job, otherwise aborts
            // the current line exactly like a real shell prompt.
            ShellExtraKey.CTRL -> { if (running) onStop() else onInputChange(androidx.compose.ui.text.input.TextFieldValue("")) }
            ShellExtraKey.ALT -> { /* no modifier target in line mode */ }
            ShellExtraKey.LEFT -> moveCursor(-1)
            ShellExtraKey.DOWN -> onHistoryDown()
            ShellExtraKey.RIGHT -> moveCursor(+1)
            ShellExtraKey.PGDN -> {
                val target = (listState.firstVisibleItemIndex + 10).coerceAtMost(lines.lastIndex.coerceAtLeast(0))
                composableScope.launch { listState.scrollToItem(target) }
            }
        }
    }

    IdeMainLayout(
        title = "Android Shell",
        subtitle = cwd,
        subtitleMono = true,
        showBack = true,
        onBack = onFinish,
        drawerContent = {
            IdeDrawerMenu(
                listOf(
                    IdeMenuGroup(
                        "Shell",
                        listOf(
                            if (running) {
                                IdeMenuItem("Stop", danger = true, onClick = { onStop() })
                            } else {
                                IdeMenuItem("Run", onClick = { onRun() })
                            },
                            IdeMenuItem("Clear output", onClick = { onClear() }),
                            IdeMenuItem("Ask AI", onClick = { onAskAi() }),
                            IdeMenuItem("Close", onClick = { onFinish() }),
                        ),
                    ),
                ),
            )
        },
        topActions = {
            IdeAction(text = "Clear", onClick = onClear)
        },
        secondaryActions = {
            if (running) {
                IdeAction(
                    text = "Stop",
                    onClick = onStop,
                    danger = true,
                    iconRes = R.drawable.ic_ide_stop,
                    iconSize = 12.dp,
                )
            } else {
                IdeAction(
                    text = "Run",
                    onClick = onRun,
                    primary = true,
                    iconRes = R.drawable.ic_ide_run,
                    iconSize = 14.dp,
                )
                Spacer(Modifier.width(4.dp))
                IdeAction(text = "AI", onClick = onAskAi)
            }
        },
        statusBar = {
            IdeStatusStrip(
                left = {
                    IdeDot(if (running) ide.warning else ide.success)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        if (running) "running…" else "shell ready",
                        style = MaterialTheme.typography.bodySmall,
                        color = ide.textSoft,
                        maxLines = 1,
                    )
                },
                right = {
                    Text("${lines.size} lines", style = IdeMono.log, color = ide.muted)
                },
            )
        },
    ) {
        // Full-bleed console: Termux-style VT100 screen (colors, cursor,
        // scrollback) driven by the shellEmulator fed from appendLine().
        // weight(1f) keeps the prompt strip and status bar visible below it.
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(Color(ide.p.editorBg))
        ) {
            androidx.compose.ui.viewinterop.AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    com.aide.mobilestudio.terminal.TerminalScreenView(ctx).apply {
                        fontSizeSp = EditorSettings.terminalFontSize(ctx).toFloat()
                    }
                },
                update = { view ->
                    view.fontSizeSp = EditorSettings.terminalFontSize(view.context).toFloat()
                },
            )
        }

        // --- Termux-style extra keys (2 rows) ---
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(ide.p.surface))
                .padding(horizontal = 4.dp, vertical = 4.dp),
        ) {
            ShellKeysRow(keys = SHELL_KEY_ROW_1, onKey = ::handleExtraKey)
            Spacer(Modifier.height(3.dp))
            ShellKeysRow(keys = SHELL_KEY_ROW_2, onKey = ::handleExtraKey)
        }

        // Prompt strip.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(ide.p.bg))
                .border(0.5.dp, ide.divider)
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("$", style = IdeMono.terminal, color = ide.accent)
            Spacer(Modifier.width(6.dp))
            androidx.compose.foundation.text.BasicTextField(
                value = input,
                onValueChange = onInputChange,
                modifier = Modifier.weight(1f),
                maxLines = 4,
                textStyle = IdeMono.terminal.copy(color = ide.text),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(ide.accent),
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrect = false,
                    keyboardType = KeyboardType.Ascii,
                    imeAction = ImeAction.None
                ),
                decorationBox = { inner ->
                    Box {
                        if (input.text.isEmpty()) {
                            Text(
                                "command",
                                style = IdeMono.terminal.copy(color = ide.muted),
                            )
                        }
                        inner()
                    }
                },
            )
            Spacer(Modifier.width(6.dp))
        }
    }
}

/** One row of shell extra keys, each equal width. */
@Composable
private fun ShellKeysRow(
    keys: List<ShellExtraKey>,
    onKey: (ShellExtraKey) -> Unit,
) {
    val ide = LocalIdeColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(3.dp),
    ) {
        for (key in keys) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(30.dp)
                    .background(Color(ide.p.surface2), RoundedCornerShape(5.dp))
                    .clickable { onKey(key) }
                    .border(0.5.dp, ide.border, RoundedCornerShape(5.dp)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = key.label,
                    fontSize = 10.sp,
                    color = Color(ide.p.textSoft),
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun TerminalText(line: TerminalLine, ide: com.aide.mobilestudio.ui.ide.IdeColors) {
    // term_font_size (Settings → Terminal), applied per line so a settings
    // change repaints on the next output line without restarting.
    val termFontSize = EditorSettings.terminalFontSize(
        androidx.compose.ui.platform.LocalContext.current,
    )
    val color = when (line.kind) {
        TerminalKind.Command -> Color(ide.p.termCommand)
        TerminalKind.Ai -> ide.info
        TerminalKind.Info -> ide.muted
        TerminalKind.Success -> Color(ide.p.termExitCode)
        TerminalKind.Warning -> ide.warning
        TerminalKind.Error -> ide.error
        TerminalKind.Output -> ide.text
    }
    Text(
        text = line.text,
        color = color,
        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
        fontSize = termFontSize.sp,
        lineHeight = (termFontSize * 1.35f).sp
    )
}
