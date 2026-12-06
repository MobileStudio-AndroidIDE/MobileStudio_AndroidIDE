package com.aide.mobilestudio

import android.content.Context
import java.io.File

/**
 * Tool auto-resolution for every shell (PTY terminal, AndroidShell, AI bash).
 *
 * For each well-known tool (java, clang, python, git, gradle, cmake, …) this
 * scans every place the app might have put it — active toolchain versions,
 * alternate installs, GitHub-installed farms, bundled runtime dirs — and
 * generates a wrapper script on a PATH-front directory that:
 *
 *  1. pins the real absolute binary path (wherever it was found)
 *  2. exports the tool's required env (JAVA_HOME, LD_LIBRARY_PATH with
 *     lib/server+lib/jli for the JDK, LLVM lib dirs, PYTHONHOME, …)
 *  3. execs the real binary (LD_PRELOAD=exec_redirect is already in the
 *     shell env, so app-data ELFs launch through the memfd bypass)
 *
 * A tool that exists anywhere therefore "just works" from any shell with its
 * libraries connected, and a tool that is genuinely missing prints exactly
 * where to install it instead of a bare "not found".
 */
object ToolResolver {

    private val TAG = "ToolResolver"

    fun autowrapDir(context: Context): File =
        File(context.filesDir, "toolchain/autowrap/bin")

    /** All directories a tool binary might live in, most specific first. */
    fun toolDirs(context: Context): List<File> {
        val files = context.filesDir
        val dirs = mutableListOf<File>()
        // JDKs — every install, active first (ToolchainManager order varies).
        File(files, "toolchain/jdk").listFiles()
            ?.filter { it.isDirectory }
            ?.sortedByDescending { it.lastModified() }
            ?.forEach { dirs.add(File(it, "bin")) }
        ToolchainManager(context).activeDir(ToolchainManager.Kind.JDK)
            ?.let { dirs.add(File(it, "bin")) }
        // Gradle
        dirs.add(File(BuildToolchain.gradleHome(context), "bin"))
        // NDK LLVM (both arm64 layout and prebuilt/*/bin)
        NdkToolchain.discoverInstalled(context).forEach { ndk ->
            dirs.add(NdkToolchain.llvmBinDir(ndk))
        }
        // Standalone Android-hosted LLVM
        dirs.add(File(files, "toolchain/llvm/bin"))
        // CMake
        BuildToolchain.cmakeDir(context, BuildToolchain.sdkDir(context))
            ?.let { dirs.add(File(it, "bin")) }
        // Python
        ToolchainManager(context).activeDir(ToolchainManager.Kind.PYTHON)?.let { py ->
            dirs.add(File(py, "bin"))
            dirs.add(File(py, "local/bin"))
        }
        RuntimeToolsInstaller.pythonDir(context).takeIf { it.isDirectory }?.let { dirs.add(it) }
        // Runtime tools (busybox applets, git, curl, rg…)
        dirs.add(RuntimeToolsInstaller.binDir(context))
        // StudioShellTools farms + per-tool dirs
        dirs.add(StudioShellTools.binFarmDir(context))
        StudioShellTools.installedBinDirs(context).forEach { dirs.add(it) }
        // Lua
        runCatching { LuaTools.sync(context) }.getOrNull()?.let { dirs.add(it) }
        // APK-native tools (aapt2 proxy, pty tools…)
        dirs.add(File(context.applicationInfo.nativeLibraryDir))
        // SDK platform-tools (adb)
        BuildToolchain.sdkDir(context)?.let { dirs.add(File(it, "platform-tools")) }
        // Current PATH entries last (catches anything already reachable)
        System.getenv("PATH")?.split(":")?.forEach { dirs.add(File(it)) }
        return dirs.filter { it.isDirectory }.distinctBy { it.canonicalPath }
    }

    /** Finds the first executable [name] across every known tool location. */
    fun find(context: Context, name: String): File? {
        for (dir in toolDirs(context)) {
            val f = File(dir, name)
            if (f.isFile && f.canExecute()) return f
            // Some distributions ship without the exec bit (extracted zips).
            if (f.isFile && f.length() > 0 && f.absolutePath.contains("/toolchain/")) {
                runCatching { f.setExecutable(true, false) }
                return f
            }
        }
        return null
    }

    /**
     * Wrappers generated for the well-known catalog. Returns the number of
     * wrappers (re)written; safe to call before every shell start.
     */
    fun syncWrappers(context: Context): Int {
        val bin = autowrapDir(context)
        bin.mkdirs()
        var written = 0
        for ((tool, spec) in catalog()) {
            val real = find(context, tool)
            val content = if (real != null) {
                spec.wrapper(real)
            } else {
                spec.missingWrapper(tool)
            } ?: continue
            val f = File(bin, tool)
            if (!f.exists() || f.readText() != content) {
                f.writeText(content)
                written++
            }
            runCatching { android.system.Os.chmod(f.absolutePath, 0b111_101_101) }
            f.setExecutable(true, false)
        }
        return written
    }

    // ------------------------------------------------------------------
    // Per-tool wiring
    // ------------------------------------------------------------------

    private class ToolSpec(
        /** Extra env lines the wrapper exports before exec. */
        val env: (Context) -> List<String> = { emptyList() },
        /** Non-null: launch via `app_process … <class>` (Java tool entry). */
        val appProcess: String? = null,
        /** Where to point the user when the tool is genuinely missing. */
        val installHint: String,
    )

    private fun jdkHome(context: Context): File? = find(context, "java")?.parentFile?.parentFile

    private fun jdkEnv(context: Context): List<String> {
        val home = jdkHome(context) ?: return emptyList()
        return listOf(
            "export JAVA_HOME='${home.absolutePath}'",
            "export LD_LIBRARY_PATH='${home.absolutePath}/lib:${home.absolutePath}/lib/server:${home.absolutePath}/lib/jli:\${LD_LIBRARY_PATH:-}'",
        )
    }

    private fun llvmEnv(context: Context): List<String> {
        val home = find(context, "clang")?.parentFile?.parentFile ?: return emptyList()
        return listOf(
            "export LLVM_HOME='${home.absolutePath}'",
            "export LD_LIBRARY_PATH='${home.absolutePath}/lib:\${LD_LIBRARY_PATH:-}'",
        )
    }

    private fun catalog(): Map<String, ToolSpec> = buildMap {
        // JDK family — JAVA_HOME + lib/server & lib/jli so libjli.so resolves.
        for (tool in listOf("java", "javac", "jar", "keytool", "jshell", "javap")) {
            put(tool, ToolSpec(env = ::jdkEnv, installHint = "Build Tools → Toolchain → JDK"))
        }
        // Gradle
        put("gradle", ToolSpec(
            env = { ctx ->
                val home = BuildToolchain.gradleHome(ctx)
                listOf("export GRADLE_HOME='${home.absolutePath}'")
            },
            installHint = "Build Tools → Gradle",
        ))
        // LLVM family — LLVM_HOME + its lib dir.
        for (tool in listOf(
            "clang", "clang++", "clangd", "clang-tidy", "clang-format",
            "lld", "ld.lld", "lldb", "llvm-ar", "llvm-nm", "llvm-objdump",
            "llvm-readelf", "llvm-strip", "llvm-ranlib",
        )) {
            put(tool, ToolSpec(env = ::llvmEnv, installHint = "Build Tools → LLVM / NDK"))
        }
        // Python family — runs through PyToolMain (app_process), which wires
        // PYTHONHOME/MS_NATIVE_LIB_DIR and streams stdio live (REPL 포함).
        // mode: python* → "run", pip* → "pip".
        for (tool in listOf("python", "python3", "pip", "pip3")) {
            val mode = if (tool.startsWith("pip")) "pip" else "run"
            put(tool, ToolSpec(
                env = { ctx ->
                    listOf(
                        "export CLASSPATH='${ctx.applicationInfo.sourceDir}'",
                        "export MS_PY_MODE='$mode'",
                    )
                },
                appProcess = "com.aide.mobilestudio.python.PyToolMain",
                installHint = "Build Tools → Python",
            ))
        }
        // CMake/Ninja
        put("cmake", ToolSpec(env = ::llvmEnv, installHint = "Build Tools → CMake"))
        put("ninja", ToolSpec(env = { emptyList() }, installHint = "Build Tools → CMake (bundled)"))
        // Git / adb / busybox applets live in runtime-tools: their lib dir is
        // already on LD_LIBRARY_PATH via the farm, wrapper just pins the path.
        put("git", ToolSpec(env = { emptyList() }, installHint = "Build Tools → Runtime Tools"))
        put("adb", ToolSpec(env = { emptyList() }, installHint = "Build Tools → SDK → platform-tools"))
        // Lua (symlink farm already on PATH; wrapper pins it for safety)
        put("lua", ToolSpec(env = { emptyList() }, installHint = "Bundled — re-install the app"))
        put("luac", ToolSpec(env = { emptyList() }, installHint = "Bundled — re-install the app"))
    }

    private fun ToolSpec.wrapper(real: File): String {
        val envLines = env(anyContextSafe()).joinToString("\n")
        if (appProcess != null) {
            // Java-hosted tool: launch through app_process with the APK on
            // the classpath. MS_PY_MODE (exported via envLines) selects the
            // PyToolMain mode; the class re-reads it from the environment.
            return buildString {
                appendLine("#!/system/bin/sh")
                appendLine("# Generated by ToolResolver — app_process tool: $appProcess")
                if (envLines.isNotBlank()) appendLine(envLines)
                appendLine("export CLASSPATH='${anyContextSafe().applicationInfo.sourceDir}'")
                appendLine("exec app_process /system/bin --application --nice-name=ms_tool '$appProcess' \"\$@\"")
            }
        }
        return buildString {
            appendLine("#!/system/bin/sh")
            appendLine("# Generated by ToolResolver — real binary: ${real.absolutePath}")
            if (envLines.isNotBlank()) appendLine(envLines)
            appendLine("exec '${real.absolutePath.replace("'", "'\\''")}' \"\$@\"")
        }
    }

    private fun ToolSpec.missingWrapper(tool: String): String? {
        if (installHint.isBlank()) return null
        return buildString {
            appendLine("#!/system/bin/sh")
            appendLine("echo \"$tool: not installed. Install it via $installHint.\" >&2")
            appendLine("exit 127")
        }
    }

    private fun anyContextSafe(): Context =
        appContextInstance ?: throw IllegalStateException("EditorSettings.init not called")

    @Volatile private var appContextInstance: Context? = null

    fun init(context: Context) { appContextInstance = context.applicationContext }
}
