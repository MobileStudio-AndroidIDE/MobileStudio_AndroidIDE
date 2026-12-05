package com.aide.mobilestudio

import android.content.Context
import android.system.Os
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

object RuntimeToolsInstaller {

    private const val TAG = "RuntimeTools"
    private const val GITHUB_BASE = "https://github.com/MobileStudio-AndroidIDE/MobileStudio_AndroidIDE/releases/download"
    private const val TOOLS_VERSION = "studio-tools-v1"
    private const val TOOLS_ARCHIVE = "studio-tools-arm64.tar.gz"
    private const val TOOLS_SHA256 = "d95dac2b41db25ac17b3eb1c70667a637309dfeebe2347e53f0ff9e1622dbc00"

    data class ToolInfo(
        val name: String,
        val description: String,
        val binaries: List<String>,
        val isStatic: Boolean = true
    )

    val ALL_TOOLS = mapOf(
        "tree" to ToolInfo("tree", "디렉토리 구조 표시", listOf("tree")),
        "jsonpp" to ToolInfo("jsonpp", "JSON 프리티프린터", listOf("jsonpp")),
        "watch" to ToolInfo("watch", "명령어 반복 실행", listOf("watch")),
        "b64" to ToolInfo("b64", "Base64 인코더/디코더", listOf("b64")),
        "urlcodec" to ToolInfo("urlcodec", "URL 인코더/디코더", listOf("urlcodec")),
        "hexview" to ToolInfo("hexview", "헥스 뷰어", listOf("hexview")),
        "seq" to ToolInfo("seq", "숫자 시퀀스 생성", listOf("seq")),
        "realpath" to ToolInfo("realpath", "절대 경로 해석", listOf("realpath")),
        "nano" to ToolInfo("nano", "텍스트 편집기", listOf("nano"), isStatic = false),
        "less" to ToolInfo("less", "페이저", listOf("less"), isStatic = false),
        "jq" to ToolInfo("jq", "JSON 프로세서", listOf("jq"), isStatic = false),
        "htop" to ToolInfo("htop", "프로세스 뷰어", listOf("htop"), isStatic = false),
        "file" to ToolInfo("file", "파일 타입 감지", listOf("file"), isStatic = false),
        "strace" to ToolInfo("strace", "시스템콜 추적", listOf("strace"), isStatic = false)
    )

    // Legacy tools (from assets)
    data class ToolDef(
        val name: String,
        val packageName: String,
        val binaryNames: List<String>
    )

    val LEGACY_TOOLS = listOf(
        ToolDef("busybox", "busybox", listOf("busybox")),
        ToolDef("curl", "curl", listOf("curl")),
        ToolDef("ripgrep", "ripgrep", listOf("rg")),
        ToolDef("git", "git", listOf("git")),
        ToolDef("tar", "tar", listOf("tar")),
        ToolDef("unzip", "unzip", listOf("unzip", "funzip"))
    )

    private const val RUNTIME_TOOLS_DIR = "toolchain/runtime-tools"

    fun toolsDir(context: Context): File = File(context.filesDir, RUNTIME_TOOLS_DIR)
    fun binDir(context: Context): File = File(toolsDir(context), "bin")
    fun libDir(context: Context): File = File(toolsDir(context), "lib")
    fun pythonDir(context: Context): File = File(toolsDir(context), "python")

    val BIN_FILES = listOf("busybox", "curl", "funzip", "git", "rg", "tar", "unzip", "adb")
    val LIB_FILES = listOf("libbusybox.so.1.38.0", "libandroid-selinux.so", "libpcre2-8.so")
    val PYTHON_FILES = listOf(
        "libpython3.so", "libpyroot3.so", "libpywhls.so",
        "libastyle.so", "libtermux.so", "libapplet_clear.so"
    )

    fun areAllToolsInstalled(context: Context): Boolean {
        val bin = binDir(context)
        if (!bin.isDirectory) return false
        for (name in BIN_FILES) {
            if (!File(bin, name).isFile) return false
        }
        // Applet wrappers embed the applet name (`exec linker64 busybox mkdir
        // "$@"`); older installs wrote a nameless form that turned
        // `mkdir -p x` into `busybox -p x`.  Stale content must re-trigger
        // installAll so setupBusybox rewrites the wrappers in place.
        val mkdir = File(bin, "mkdir")
        if (mkdir.isFile) {
            val text = runCatching { mkdir.readText() }.getOrDefault("")
            if (!text.contains("busybox mkdir \"\$@\"")) return false
        }
        val lib = libDir(context)
        if (!lib.isDirectory) return false
        for (name in LIB_FILES) {
            if (!File(lib, name).isFile) return false
        }
        return true
    }

    fun installAll(context: Context, onProgress: (String) -> Unit) {
        val errors = mutableListOf<String>()

        onProgress("Copying binaries...")
        copyFiles(context, "tools/bin", BIN_FILES, binDir(context), errors)
        chmod755(binDir(context))

        onProgress("Copying libraries...")
        copyFiles(context, "tools/lib", LIB_FILES, libDir(context), errors)

        val busybox = File(binDir(context), "busybox")
        if (busybox.exists()) {
            onProgress("Setting up busybox...")
            setupBusybox(context, busybox.absolutePath, errors)
            chmod755(libDir(context))
        }

        onProgress("Copying Python...")
        copyFiles(context, "tools/python", PYTHON_FILES, pythonDir(context), errors)
        chmod755(pythonDir(context))

        onProgress("Installing studio tools...")
        installStudioToolsFromGitHub(context, onProgress, errors)

        if (errors.isEmpty()) {
            onProgress("Tools ready")
        } else {
            onProgress("Tools ready (${errors.size} warnings)")
        }
    }

    /**
     * Install a specific tool from GitHub releases.
     * Called from StudioShell: tools install tree
     */
    fun installTool(context: Context, toolName: String, onProgress: (String) -> Unit): Boolean {
        val toolInfo = ALL_TOOLS[toolName]
        if (toolInfo == null) {
            onProgress("Unknown tool: $toolName")
            onProgress("Available tools: ${ALL_TOOLS.keys.joinToString(", ")}")
            return false
        }

        val bin = binDir(context)
        val marker = File(bin, ".$toolName-installed")
        if (marker.exists()) {
            onProgress("$toolName already installed")
            return true
        }

        onProgress("Installing $toolName from GitHub...")
        val errors = mutableListOf<String>()

        try {
            downloadAndExtractTools(context, onProgress, errors)

            // Set up linker64 wrapper for dynamic tools
            if (!toolInfo.isStatic) {
                val libDir = libDir(context)
                for (binary in toolInfo.binaries) {
                    val toolFile = File(bin, binary)
                    if (toolFile.exists()) {
                        createLinker64Wrapper(toolFile, libDir, errors)
                    }
                }
            }

            chmod755(bin)
            marker.writeText(TOOLS_VERSION)
            onProgress("$toolName installed successfully")
            return true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to install $toolName: ${e.message}")
            onProgress("Failed to install $toolName: ${e.message}")
            return false
        }
    }

    /**
     * List all available tools with their installation status
     */
    fun listTools(context: Context): List<Triple<String, String, Boolean>> {
        val bin = binDir(context)
        return ALL_TOOLS.map { (name, info) ->
            val installed = File(bin, ".$name-installed").exists() ||
                           info.binaries.all { File(bin, it).exists() }
            Triple(name, info.description, installed)
        }
    }

    // ------------------------------------------------------------------
    // tools install <owner>/<repo> — install from an arbitrary GitHub repo
    // ------------------------------------------------------------------

    /** Directories excluded when walking an extracted release for binaries. */
    private val GH_IGNORED_DIRS = setOf(
        "docs", "doc", "share", "include", "man", "licenses", "test", "tests",
    )

    /** Archive extensions a release asset may use. */
    private val GH_ARCHIVES = listOf("tar.gz", "tgz", "tar.xz", "tar.bz2", "zip")

    /**
     * Install binaries from a GitHub repository's latest (or tagged) release.
     *
     * @param repoSpec `owner/repo` or `owner/repo@tag` (tag picks that release)
     *
     * Asset selection prefers Android arm64 archives; the extracted `bin/`
     * directory — or failing that, every extension-less executable-looking
     * file — is copied into [binDir] so the shell PATH picks it up. Returns
     * false with a human-readable reason when nothing usable is found.
     */
    fun installFromGitHub(context: Context, repoSpec: String, onProgress: (String) -> Unit): Boolean {
        val spec = repoSpec.trim().trimStart('@')
        val (repoPath, tag) = spec.split('@', limit = 2).let { parts ->
            (parts.getOrNull(0)?.trim().orEmpty()) to parts.getOrNull(1)?.trim()
        }
        val parts = repoPath.split('/')
        if (parts.size != 2 || parts.any { it.isBlank() }) {
            onProgress("Invalid repo: $repoSpec (expected owner/repo[@tag])")
            return false
        }
        val owner = parts[0]
        val repo = parts[1]
        val apiBase = if (tag.isNullOrBlank()) {
            "https://api.github.com/repos/$owner/$repo/releases/latest"
        } else {
            "https://api.github.com/repos/$owner/$repo/releases/tags/$tag"
        }

        onProgress("Resolving release: $owner/$repo${tag?.let { "@$it" } ?: " (latest)"}")
        val releaseJson = try {
            fetchJson(apiBase)
        } catch (e: Exception) {
            onProgress("GitHub API failed: ${e.message}")
            return false
        }
        val tagName = releaseJson?.optString("tag_name").orEmpty()
        val assets = releaseJson?.optJSONArray("assets")
        if (assets == null || assets.length() == 0) {
            onProgress("No release assets found for $owner/$repo${tagName.ifEmpty { "" }}")
            return false
        }

        // Score every asset; best arm64 Android archive wins.
        data class Asset(val name: String, val url: String, val size: Long, val score: Int)
        val candidates = mutableListOf<Asset>()
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val name = a.optString("name")
            val url = a.optString("browser_download_url")
            if (url.isBlank()) continue
            val lower = name.lowercase()
            var score = 0
            if (lower.contains("arm64") || lower.contains("aarch64")) score += 4
            if (lower.contains("android")) score += 2
            if (lower.contains("linux")) score += 1
            if (lower.endsWith(".tar.gz") || lower.endsWith(".tgz")) score += 3
            if (lower.endsWith(".zip")) score += 2
            if (lower.endsWith(".tar.xz") || lower.endsWith(".tar.bz2")) score += 2
            // Reject obvious foreign-platform artifacts.
            if (lower.contains("windows") || lower.contains(".exe") ||
                lower.contains("macos") || lower.contains("darwin") ||
                lower.contains("x86_64") || lower.contains("amd64")) score -= 5
            if (score <= 0) continue
            candidates.add(Asset(name, url, a.optLong("size", 0L), score))
        }
        val best = candidates.maxByOrNull { it.score }
        if (best == null) {
            onProgress("No arm64/Android archive in release assets:")
            for (i in 0 until assets.length()) {
                assets.optJSONObject(i)?.let { onProgress("  - ${it.optString("name")}") }
            }
            return false
        }

        onProgress("Downloading ${best.name} (${if (best.size > 0) "${best.size / 1024 / 1024}MB" else "?"})")
        val tmpFile = File(context.cacheDir, "gh-${repo}-${best.name.replace(Regex("[^A-Za-z0-9._-]"), "_")}")
        try {
            downloadFile(best.url, tmpFile, onProgress)

            onProgress("Extracting ${best.name}...")
            val extractDir = File(context.cacheDir, "gh-${repo}-extract")
            extractDir.deleteRecursively()
            extractDir.mkdirs()
            val lower = best.name.lowercase()
            when {
                lower.endsWith(".zip") -> extractZip(tmpFile, extractDir)
                lower.endsWith(".tar.xz") || lower.endsWith(".tar.bz2") || lower.endsWith(".tar.gz") || lower.endsWith(".tgz") ->
                    extractArchiveWithBusybox(context, tmpFile, extractDir, lower)
                else -> {
                    onProgress("Unsupported archive format: ${best.name}")
                    return false
                }
            }
            tmpFile.delete()

            // Locate binaries: a bin/ dir first, else extension-less files.
            val binaries = collectBinaries(extractDir)
            if (binaries.isEmpty()) {
                onProgress("No executables found in ${best.name}")
                extractDir.deleteRecursively()
                return false
            }

            val repoBin = File(File(File(toolsDir(context), "github"), repo), "bin")
            repoBin.mkdirs()
            val bin = binDir(context)
            bin.mkdirs()
            var installed = 0
            for (src in binaries) {
                val dst = File(bin, src.name)
                src.copyTo(dst, overwrite = true)
                runCatching { Os.chmod(dst.absolutePath, 0b111_101_101) }
                dst.setExecutable(true, false)
                src.copyTo(File(repoBin, src.name), overwrite = true)
                installed++
            }
            File(bin, ".gh-$owner-$repo-installed").writeText(best.url)
            extractDir.deleteRecursively()
            onProgress("Installed $installed tool(s) from $owner/$repo${
                if (tagName.isNotEmpty()) " ($tagName)" else ""
            }: ${binaries.joinToString(", ") { it.name }}")
            return true
        } catch (e: Exception) {
            Log.w(TAG, "GitHub install failed: ${e.message}")
            onProgress("Install failed: ${e.message}")
            tmpFile.delete()
            return false
        }
    }

    /** Names of tools installed via `tools install owner/repo`. */
    fun installedFromGitHub(context: Context): List<String> {
        return binDir(context).listFiles()
            ?.filter { it.name.startsWith(".gh-") && it.name.endsWith("-installed") }
            ?.map { it.name.removePrefix(".gh-").removeSuffix("-installed") }
            .orEmpty()
    }

    /** Small JSON fetch for the GitHub releases API. */
    private fun fetchJson(urlStr: String): JSONObject? {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.connectTimeout = 20_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "MobileStudio-Tools")
        conn.connect()
        if (conn.responseCode !in 200..299) {
            throw Exception("HTTP ${conn.responseCode}")
        }
        val body = conn.inputStream.bufferedReader().use { it.readText() }
        conn.disconnect()
        return JSONObject(body)
    }

    /**
     * Depth-first search for binaries under an extracted archive: a directory
     * literally named `bin` wins; otherwise every extension-less file larger
     * than 8KB counts (release executables are rarely named like sources).
     */
    private fun collectBinaries(extractDir: File): List<File> {
        val queue = ArrayDeque<File>()
        queue.add(extractDir)
        while (queue.isNotEmpty()) {
            val dir = queue.removeFirst()
            val entries = dir.listFiles() ?: continue
            for (e in entries) {
                if (e.isDirectory) {
                    if (e.name == "bin" && e.listFiles()?.any { it.isFile } == true) {
                        return e.listFiles()!!.filter { it.isFile }
                    }
                    if (e.name !in GH_IGNORED_DIRS) queue.add(e)
                }
            }
        }
        val found = mutableListOf<File>()
        extractDir.walkTopDown().forEach { f ->
            if (f.isFile && !f.name.contains('.') && f.length() > 8_192) found.add(f)
        }
        return found
    }

    /**
     * tar.xz / tar.bz2 / tar.gz extraction through the bundled busybox, which
     * understands every compression the release assets realistically use
     * (java.util.zip only speaks zip; tar needs an external tool anyway).
     */
    private fun extractArchiveWithBusybox(
        context: Context,
        archive: File,
        targetDir: File,
        lowerName: String,
    ) {
        val flag = when {
            lowerName.endsWith(".tar.xz") -> "-xJf"
            lowerName.endsWith(".tar.bz2") -> "-xjf"
            else -> "-xzf"
        }
        val tarBin = File(binDir(context), "tar")
        val pb: ProcessBuilder = if (tarBin.isFile) {
            ProcessBuilder("/system/bin/sh", tarBin.absolutePath, flag, archive.absolutePath, "-C", targetDir.absolutePath)
        } else {
            // Runtime tools not installed yet: system tar handles gz on most
            // devices; for xz/bz2 fall back to busybox from the lib dir.
            ProcessBuilder("/system/bin/sh", "-c",
                "tar $flag '${archive.absolutePath}' -C '${targetDir.absolutePath}'")
        }
        pb.redirectErrorStream(true)
        val proc = pb.start()
        val out = proc.inputStream.bufferedReader().readText()
        val exit = proc.waitFor()
        if (exit != 0) throw Exception("extract failed (exit $exit): ${out.take(300)}")
    }

    /** Plain zip extraction (no compression-stdlib dependency). */
    private fun extractZip(zip: File, targetDir: File) {
        java.util.zip.ZipInputStream(zip.inputStream().buffered()).use { zis ->
            var entry = zis.nextEntry
            val canonicalTarget = targetDir.canonicalFile
            while (entry != null) {
                val out = File(targetDir, entry.name)
                // Zip-slip guard.
                if (!out.canonicalFile.path.startsWith(canonicalTarget.path)) {
                    throw Exception("blocked zip entry outside target: ${entry.name}")
                }
                if (entry.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { zis.copyTo(it) }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
    }

    /**
     * Download tools from GitHub releases and extract to runtime-tools/bin/
     */
    private fun downloadAndExtractTools(context: Context, onProgress: (String) -> Unit, errors: MutableList<String>) {
        val bin = binDir(context)
        val versionMarker = File(bin, ".$TOOLS_VERSION")

        // Check if already installed with current version
        if (versionMarker.exists() && bin.listFiles()?.isNotEmpty() == true) {
            onProgress("Studio tools already installed (version $TOOLS_VERSION)")
            return
        }

        val url = "$GITHUB_BASE/$TOOLS_VERSION/$TOOLS_ARCHIVE"
        onProgress("Downloading studio tools from GitHub...")
        onProgress("URL: $url")

        val tmpFile = File(context.cacheDir, TOOLS_ARCHIVE)
        try {
            downloadFile(url, tmpFile, onProgress)

            // Verify SHA-256 if possible
            onProgress("Extracting tools...")
            val extractDir = File(context.cacheDir, "studio-tools-extract")
            extractDir.mkdirs()
                JdkDownloader.extractTarGz(tmpFile, extractDir, { msg -> onProgress("  $msg") })
            tmpFile.delete()

            // Copy extracted files to binDir
            val extractedBin = File(extractDir, "bin")
            if (extractedBin.isDirectory) {
                for (f in extractedBin.listFiles() ?: emptyArray()) {
                    if (f.isFile) {
                        f.copyTo(File(bin, f.name), overwrite = true)
                        f.setExecutable(true, false)
                    }
                }
            }
            extractDir.deleteRecursively()

            // Mark as installed
            versionMarker.writeText(TOOLS_VERSION)
            onProgress("Studio tools installed (version $TOOLS_VERSION)")
        } catch (e: Exception) {
            tmpFile.delete()
            throw e
        }
    }

    /**
     * Install studio tools from bundled studio-tools-arm64.tar.gz (fallback if GitHub unavailable).
     */
    private fun installStudioToolsFromGitHub(context: Context, onProgress: (String) -> Unit, errors: MutableList<String>) {
        val bin = binDir(context)
        val marker = File(bin, ".$TOOLS_VERSION")
        if (marker.exists() && bin.listFiles()?.isNotEmpty() == true) return

        try {
            downloadAndExtractTools(context, onProgress, errors)

            // Set up linker64 wrappers for dynamic binaries
            val libDir = libDir(context)
            for ((name, info) in ALL_TOOLS) {
                if (!info.isStatic) {
                    for (binary in info.binaries) {
                        val toolFile = File(bin, binary)
                        if (toolFile.exists()) {
                            createLinker64Wrapper(toolFile, libDir, errors)
                        }
                    }
                }
            }

            chmod755(bin)
            onProgress("Studio tools installed")
        } catch (e: Exception) {
            Log.w(TAG, "GitHub download failed, trying bundled assets: ${e.message}")
            onProgress("GitHub download failed, trying bundled assets...")
            installStudioToolsFromAssets(context, onProgress, errors)
        }
    }

    /**
     * Fallback: install from bundled assets (for offline usage)
     */
    private fun installStudioToolsFromAssets(context: Context, onProgress: (String) -> Unit, errors: MutableList<String>) {
        val bin = binDir(context)
        val marker = File(bin, ".$TOOLS_VERSION")
        if (marker.exists()) return

        try {
            context.assets.open("studio-tools/$TOOLS_ARCHIVE").use { input ->
                val tmpFile = File(context.cacheDir, TOOLS_ARCHIVE)
                tmpFile.outputStream().use { output -> input.copyTo(output) }

                val extractDir = File(context.cacheDir, "studio-tools-extract")
                extractDir.mkdirs()
            JdkDownloader.extractTarGz(tmpFile, extractDir, { msg -> onProgress("  $msg") })
                tmpFile.delete()

                val extractedBin = File(extractDir, "bin")
                if (extractedBin.isDirectory) {
                    for (f in extractedBin.listFiles() ?: emptyArray()) {
                        if (f.isFile) {
                            f.copyTo(File(bin, f.name), overwrite = true)
                            f.setExecutable(true, false)
                        }
                    }
                }
                extractDir.deleteRecursively()
            }

            val libDir = libDir(context)
            for ((name, info) in ALL_TOOLS) {
                if (!info.isStatic) {
                    for (binary in info.binaries) {
                        val toolFile = File(bin, binary)
                        if (toolFile.exists()) {
                            createLinker64Wrapper(toolFile, libDir, errors)
                        }
                    }
                }
            }

            chmod755(bin)
            marker.writeText(TOOLS_VERSION)
            onProgress("Studio tools installed from assets")
        } catch (e: Exception) {
            Log.w(TAG, "Studio tools install failed: ${e.message}")
            errors.add("studio-tools: ${e.message}")
        }
    }

    private fun createLinker64Wrapper(binaryFile: File, libDir: File, errors: MutableList<String>) {
        val realFile = File(binaryFile.parentFile, "${binaryFile.name}.real")
        if (realFile.exists()) return

        try {
            binaryFile.renameTo(realFile)
            val libPath = "${libDir.absolutePath}\${LD_LIBRARY_PATH:+:\$LD_LIBRARY_PATH}"
            val wrapperContent = """#!/system/bin/sh
LD_LIBRARY_PATH=$libPath exec /system/bin/linker64 ${realFile.absolutePath} "$@"
"""
            binaryFile.writeText(wrapperContent)
            binaryFile.setExecutable(true, false)
            Os.chmod(binaryFile.absolutePath, 0b111_101_101)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to create linker64 wrapper for $binaryFile: ${e.message}")
            errors.add("wrapper-${binaryFile.name}: ${e.message}")
        }
    }

    private fun downloadFile(urlStr: String, target: File, onProgress: (String) -> Unit) {
        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.connectTimeout = 30_000
        conn.readTimeout = 60_000
        conn.connect()

        if (conn.responseCode != 200) {
            throw Exception("HTTP ${conn.responseCode} for $urlStr")
        }

        val total = conn.contentLength
        conn.inputStream.use { input ->
            FileOutputStream(target).use { output ->
                val buf = ByteArray(8192)
                var read: Int
                var totalRead = 0
                while (input.read(buf).also { read = it } != -1) {
                    output.write(buf, 0, read)
                    totalRead += read
                    if (total > 0) {
                        val pct = (totalRead * 100) / total
                        onProgress("Downloaded $pct% ($totalRead / $total)")
                    }
                }
            }
        }
        conn.disconnect()
    }

    private fun setupBusybox(context: Context, busyboxPath: String, errors: MutableList<String>) {
        val bin = binDir(context)
        val lib = libDir(context)
        val wrapper = File(bin, "busybox-wrapper.sh")
        val wrapperContent = """#!/system/bin/sh
LD_LIBRARY_PATH=${lib.absolutePath}${File.pathSeparator}${'$'}{LD_LIBRARY_PATH:-} exec /system/bin/linker64 ${busyboxPath} "${'$'}@"
"""
        if (!wrapper.exists() || wrapper.readText() != wrapperContent) {
            wrapper.writeText(wrapperContent)
            runCatching { Os.chmod(wrapper.absolutePath, 0b111_101_101) }
            wrapper.setExecutable(true, false)
        }

        val appletDir = File(bin, "applets")
        appletDir.mkdirs()
        try {
            val libPath = "${lib.absolutePath}${File.pathSeparator}${'$'}{LD_LIBRARY_PATH:-}"
            val pb = ProcessBuilder(
                "/system/bin/sh", "-c",
                "LD_LIBRARY_PATH=$libPath /system/bin/linker64 $busyboxPath --install ${appletDir.absolutePath}"
            )
            pb.directory(toolsDir(context))
            pb.redirectErrorStream(true)
            val proc = pb.start()
            val output = proc.inputStream.bufferedReader().readText()
            val exit = proc.waitFor()
            if (exit != 0) {
                Log.w(TAG, "busybox --install exit=$exit: $output")
                errors.add("busybox --install: exit=$exit")
            }
        } catch (e: Exception) {
            Log.w(TAG, "busybox --install failed: ${e.message}")
            errors.add("busybox --install: ${e.message}")
        }

        val commonApplets = listOf(
            "sh", "ls", "cat", "cp", "mv", "rm", "mkdir", "rmdir", "pwd", "echo", "printf",
            "test", "true", "false",
            "head", "tail", "sort", "uniq", "wc", "cut", "tr", "sed", "awk", "grep", "egrep", "fgrep",
            "diff", "cmp", "tee", "xargs",
            "chmod", "chown", "chgrp", "ln", "find", "du", "df", "touch", "stat",
            "readlink", "basename", "dirname",
            "tar", "gzip", "gunzip", "zcat", "bzip2", "bunzip2", "xz", "unzip", "funzip", "zip",
            "wget", "curl", "ping", "ifconfig", "netstat", "nslookup", "scp",
            "ps", "kill", "killall", "nice", "nohup", "sleep",
            "export", "source", "eval", "exec", "set", "unset", "alias", "env", "which", "type",
            "uname", "hostname", "id", "whoami", "groups", "logname",
            "mount", "umount", "fdisk", "losetup",
            "date", "cal", "yes", "factor", "clear", "reset",
            "hexdump", "od", "xxd", "strings",
            "vi", "vim", "ed",
            "more",
            "ar", "strings", "nm", "readelf", "objdump", "strip"
        )
        for (applet in commonApplets) {
            val f = File(bin, applet)
            // Each applet wrapper must pass its own applet name: when the shell
            // runs `mkdir -p x`, the script is invoked as `mkdir` with $@="-p x",
            // so `exec busybox "$@"` would call `busybox -p x` ("-p: applet not
            // found").  Rewrite when stale — older installs wrote the nameless
            // form.
            val appletLibPath = "${lib.absolutePath}${File.pathSeparator}" +
                "${'$'}{LD_LIBRARY_PATH:-}"
            val appletContent = """#!/system/bin/sh
LD_LIBRARY_PATH=$appletLibPath exec /system/bin/linker64 $busyboxPath $applet "${'$'}@"
"""
            if (!f.exists() || f.readText() != appletContent) {
                f.writeText(appletContent)
                runCatching { Os.chmod(f.absolutePath, 0b111_101_101) }
                f.setExecutable(true, false)
            }
        }
    }

    fun execBusybox(context: Context, applet: String, vararg args: String): Process {
        val wrapper = File(binDir(context), "busybox-wrapper.sh")
        val fullArgs = listOf("/system/bin/sh", wrapper.absolutePath, applet) + args.toList()
        return ProcessBuilder(fullArgs)
            .directory(toolsDir(context))
            .redirectErrorStream(true)
            .start()
    }

    private fun chmod755(dir: File) {
        for (f in dir.listFiles() ?: return) {
            if (!f.isFile) continue
            try {
                Os.chmod(f.absolutePath, 0b111_101_101)
            } catch (_: Exception) {
                f.setExecutable(true, false)
            }
        }
    }

    private fun copyFiles(
        context: Context,
        assetPrefix: String,
        fileNames: List<String>,
        destDir: File,
        errors: MutableList<String>
    ) {
        destDir.mkdirs()
        for (name in fileNames) {
            val child = File(destDir, name)
            val assetPath = "$assetPrefix/$name"

            var copied = try {
                context.assets.open(assetPath).use { input ->
                    child.outputStream().use { output ->
                        input.copyTo(output)
                    }
                }
                child.setExecutable(true, false)
                true
            } catch (e: Exception) {
                false
            }

            if (!copied) {
                val nativeLibDir = context.applicationInfo.nativeLibraryDir
                val src = File(nativeLibDir, name)
                if (src.exists()) {
                    try {
                        src.copyTo(child, overwrite = true)
                        child.setExecutable(true, false)
                        copied = true
                    } catch (_: Exception) {}
                }
            }

            if (!copied && (name == "libandroid-selinux.so" || name == "libpcre2-8.so")) {
                // libpcre2-8.so ships in Termux's `pcre2` package — there is
                // no `libpcre2` package, that lookup always failed with
                // "Package not found" and left busybox unable to link.
                val pkgName = if (name == "libandroid-selinux.so") "libandroid-selinux" else "pcre2"
                Log.i(TAG, "Attempting to download missing $name from Termux repo...")
                try {
                    val installer = JreGradleInstaller(context, {}, {})
                    val method = installer.javaClass.getDeclaredMethod("installTermuxLib", String::class.java, File::class.java, List::class.java)
                    method.isAccessible = true
                    method.invoke(installer, pkgName, destDir, listOf(name))
                    if (child.exists()) copied = true
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to auto-download $name: ${e.message}")
                }
            }

            if (!copied) {
                errors.add("$name: Not found in assets or native libs")
            }
        }
    }

    fun allBinDirPaths(context: Context): List<String> {
        val dirs = mutableListOf<String>()
        val bin = binDir(context)
        if (bin.isDirectory) dirs.add(bin.absolutePath)
        return dirs
    }
}
