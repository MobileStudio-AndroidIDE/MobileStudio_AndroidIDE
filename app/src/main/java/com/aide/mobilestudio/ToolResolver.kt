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
            val raw = spec.rawWrapper?.invoke(context)
            val content = raw ?: run {
                val real = find(context, tool)
                if (real != null) spec.wrapper(real) else spec.missingWrapper(tool)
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
        /** Non-null: the full wrapper script is built by this lambda. */
        val rawWrapper: ((Context) -> String)? = null,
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
        // Gradle — MUST use the same JDK + GRADLE_USER_HOME + JVM args as the
        // Build button, otherwise shell-launched Gradle gets "Java heap space"
        // or daemon conflicts. The wrapper exports the exact env that
        // GradleRunner would set, then reads the synced gradle.properties.
        put("gradle", ToolSpec(
            env = { ctx ->
                val home = BuildToolchain.gradleHome(ctx)
                val userHome = BuildToolchain.gradleUserHome(ctx)
                runCatching { BuildToolchain.syncGradleProperties(ctx) }
                val jvmArgs = BuildToolsConfig.buildGradleJvmArgsString(ctx)
                listOf(
                    "export GRADLE_HOME='${home.absolutePath}'",
                    "export GRADLE_USER_HOME='${userHome.absolutePath}'",
                    "export ORG_GRADLE_PROJECT_mobilestudio_shell=true",
                    // GRADLE_OPTS is picked up by the gradle launcher for JVM args
                    "export GRADLE_OPTS='$jvmArgs -Dorg.gradle.daemon=false'",
                )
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
        // Python family — pure-sh bootstrap: extracts the bundled stdlib on
        // first run (unzip from the APK) and execs libpyexec.so straight from
        // nativeLibraryDir (system-extracted = exec allowed, W^X safe).
        // No app_process/Java hop; REPL stdin + live pip progress work.
        for (tool in listOf("python", "python3", "pip", "pip3")) {
            put(tool, ToolSpec(
                installHint = "Build Tools → Python",
                rawWrapper = { ctx ->
                    pythonWrapper(ctx, if (tool.startsWith("pip")) "pip" else "python")
                },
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

    /** BUNDLE_VERSION must match PyBridge.BUNDLE_VERSION. */
    private const val PY_BUNDLE_VERSION = "2026.12.05.2"

    /**
     * Pure-sh python wrapper: first-run bootstrap (unzip the stdlib bundle out
     * of the APK) + direct libpyexec.so exec with the full PyBridge env.
     * [mode] "python" runs the interpreter; "pip" runs `-m pip`.
     */
    private fun pythonWrapper(ctx: Context, mode: String): String {
        val files = ctx.filesDir.absolutePath
        val cache = ctx.cacheDir.absolutePath
        val native = ctx.applicationInfo.nativeLibraryDir
        val apk = ctx.applicationInfo.sourceDir
        val pyRoot = "$files/ms-python"
        val pipArgs = if (mode == "pip") "-m pip " else ""
        // Raw strings don't process backslash escapes, so shell dollars are
        // written as ${D} and substituted once at the end.
        val d = "$"
        return """
            #!/system/bin/sh
            # Generated by ToolResolver — bundled CPython bootstrap ($mode)
            APK='$apk'
            FILES='$files'
            PYROOT='$pyRoot'
            NATIVE='$native'
            BUNDLE_VER='$PY_BUNDLE_VERSION'
            export PYTHONHOME="${d}PYROOT"
            export PYTHONPATH="${d}PYROOT/lib/python3.13/site-packages"
            export PYTHONUSERBASE="${d}PYROOT/user"
            # Native wheel deps (chaquopy-openblas etc.) live in site-packages
            # subdirs — without them numpy/scipy dlopen fails on missing libs.
            export LD_LIBRARY_PATH="${d}NATIVE:${d}PYTHONPATH:${d}PYTHONPATH/chaquopy/lib:${d}{LD_LIBRARY_PATH:-}"
            export MS_NATIVE_LIB_DIR="${d}NATIVE"
            export MOBILESTUDIO_NATIVE_LIB_DIR="${d}NATIVE"
            export PATH="${d}PYROOT/bin:/system/bin:/system/xbin"
            export HOME="${d}FILES"
            export TMPDIR='$cache'
            export PIP_CONFIG_FILE="${d}PYROOT/pip.conf"
            export PIP_CACHE_DIR='$cache/pip-cache'

            if [ ! -f "${d}PYROOT/.bundle-${d}BUNDLE_VER" ]; then
                echo "python: preparing runtime (first run, ~8MB)..." >&2
                CACHE='$cache/py-bootstrap'
                rm -rf "${d}CACHE"; mkdir -p "${d}CACHE" "${d}PYROOT" || exit 1
                unzip -o -q "${d}APK" 'assets/mobilestudio-python.zip' -d "${d}CACHE" 2>/dev/null \
                    || busybox unzip -o -q "${d}APK" 'assets/mobilestudio-python.zip' -d "${d}CACHE" || {
                        echo "python: unzip failed (install runtime-tools first)" >&2; exit 1; }
                unzip -o -q "${d}CACHE/assets/mobilestudio-python.zip" -d "${d}PYROOT" 2>/dev/null \
                    || busybox unzip -o -q "${d}CACHE/assets/mobilestudio-python.zip" -d "${d}PYROOT" || {
                        echo "python: extract failed" >&2; exit 1; }
                rm -rf "${d}CACHE"
                touch "${d}PYROOT/.bundle-${d}BUNDLE_VER" "${d}PYROOT/.science-${d}BUNDLE_VER"
            fi

            if [ ! -f "${d}NATIVE/libpyexec.so" ]; then
                echo "python: libpyexec.so missing from this build" >&2
                exit 1
            fi

            exec "${d}NATIVE/libpyexec.so" $pipArgs"${d}@"
        """.trimIndent() + "\n"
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
