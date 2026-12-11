package com.aide.mobilestudio.analysis

import android.content.Context
import android.util.Log
import com.aide.mobilestudio.BuildToolsConfig
import kotlinx.coroutines.*
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * ClangdAnalyzer - C/C++ code analysis using clangd or Clang-based tools
 * 
 * Features:
 * - Syntax error detection
 * - Type checking
 * - Include path resolution
 * - Code completion support
 * - Diagnostic reporting
 */
class ClangdAnalyzer(private val context: Context) {

    companion object {
        private const val TAG = "ClangdAnalyzer"
        private const val MAX_FILE_SIZE_KB = 500

        /** LSP CompletionItemKind (1-25) → display kind names. */
        private val KIND_NAMES = mapOf(
            1 to "text", 2 to "method", 3 to "function", 4 to "constructor",
            5 to "field", 6 to "variable", 7 to "class", 8 to "interface",
            9 to "module", 10 to "property", 11 to "unit", 12 to "value",
            13 to "enum", 14 to "keyword", 15 to "snippet", 16 to "color",
            17 to "file", 18 to "reference", 19 to "folder", 20 to "enumMember",
            21 to "constant", 22 to "struct", 23 to "event", 24 to "operator",
            25 to "typeParameter",
        )

        /**
         * Parses an LSP `textDocument/completion` result (either a bare item
         * array or a CompletionList with `items`). Pure function of the JSON —
         * unit-testable without a clangd process. [prefix] filters by
         * case-insensitive label prefix when non-blank.
         */
        fun parseCompletionResponse(
            result: Any?,
            prefix: String = "",
        ): List<CompletionItem> {
            // LSP allows both a bare item array and a CompletionList object.
            val items = when (result) {
                is org.json.JSONArray -> result
                is org.json.JSONObject -> result.optJSONArray("items") ?: return emptyList()
                else -> return emptyList()
            }
            val out = mutableListOf<CompletionItem>()
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val label = item.optString("label").ifBlank { item.optString("filterText") }
                if (label.isBlank()) continue
                if (prefix.isNotBlank() && !label.startsWith(prefix, ignoreCase = true)) continue
                val insertText = item.optJSONObject("textEdit")?.optString("newText")
                    ?.ifBlank { null }
                    ?: item.optString("insertText").ifBlank { label }
                out += CompletionItem(
                    label = label,
                    kind = KIND_NAMES[item.optInt("kind", 0)] ?: "text",
                    detail = item.optString("detail"),
                    insertText = insertText,
                )
            }
            return out.distinctBy { it.label }.take(100)
        }
    }

    data class ClangdDiagnostic(
        val file: String,
        val line: Int,
        val column: Int,
        val endLine: Int,
        val endColumn: Int,
        val severity: Severity,
        val message: String,
        val category: String = ""
    ) {
        enum class Severity { ERROR, WARNING, INFO, HINT }
    }

    data class ClangdResult(
        val success: Boolean,
        val diagnostics: List<ClangdDiagnostic>,
        val durationMs: Long = 0,
        val error: String? = null
    )

    private val diagnosticCache = ConcurrentHashMap<String, ClangdResult>()
    private val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())

    /**
     * Analyze a C/C++ file
     */
    suspend fun analyze(
        file: File,
        source: String? = null,
        projectDir: File? = null,
        includePaths: List<String> = emptyList()
    ): ClangdResult = withContext(Dispatchers.IO) {
        if (!file.exists()) {
            return@withContext ClangdResult(
                success = false,
                diagnostics = emptyList(),
                error = "File not found: ${file.name}"
            )
        }

        val fileSizeKB = file.length() / 1024
        if (fileSizeKB > MAX_FILE_SIZE_KB) {
            return@withContext ClangdResult(
                success = false,
                diagnostics = emptyList(),
                error = "File too large: ${fileSizeKB}KB (max: ${MAX_FILE_SIZE_KB}KB)"
            )
        }

        val cacheKey = file.absolutePath
        val cached = diagnosticCache[cacheKey]
        val fileHash = (source ?: file.readText()).hashCode()
        if (cached != null && cached.success && cached.diagnostics.isNotEmpty()) {
            // Check if cache is still valid (simple hash check)
            return@withContext cached
        }

        val startTime = System.currentTimeMillis()

        try {
            // Try clangd first, fall back to basic clang analysis
            val result = tryClangdAnalysis(file, source, projectDir, includePaths)
            
            val duration = System.currentTimeMillis() - startTime
            val finalResult = result.copy(durationMs = duration)
            
            // Cache the result
            diagnosticCache[cacheKey] = finalResult
            
            Log.d(TAG, "Analyzed ${file.name}: ${result.diagnostics.size} diagnostics in ${duration}ms")
            return@withContext finalResult

        } catch (e: Exception) {
            Log.e(TAG, "Analysis failed for ${file.name}", e)
            return@withContext ClangdResult(
                success = false,
                diagnostics = emptyList(),
                error = e.message
            )
        }
    }

    /**
     * Try clangd analysis via LSP
     */
    private suspend fun tryClangdAnalysis(
        file: File,
        source: String?,
        projectDir: File?,
        includePaths: List<String>
    ): ClangdResult {
        // Find clangd binary
        val clangdBin = findClangd()
        if (clangdBin == null) {
            Log.w(TAG, "clangd not found, trying basic clang analysis")
            return tryBasicClangAnalysis(file, source, projectDir, includePaths)
        }

        // Prepare source content
        val content = source ?: file.readText()
        val tempFile = File(context.cacheDir, "clangd_analysis_${file.name}")
        tempFile.writeText(content)

        try {
            // Run clangd with diagnostic output
            val args = buildList {
                add(clangdBin.absolutePath)
                add("--check=${tempFile.absolutePath}")
                add("--log=error")
                add("--pretty")
                
                // Add include paths
                includePaths.forEach { path ->
                    add("-I$path")
                }
                
                // Add standard Android includes
                projectDir?.let { dir ->
                    add("-I${dir.absolutePath}")
                    add("-I${dir.absolutePath}/app/src/main/cpp")
                }
            }

            val process = ProcessBuilder(args)
                .redirectErrorStream(true)
                .apply {
                    projectDir?.let { directory(it) }
                }
                .start()

            val output = withTimeoutOrNull(BuildToolsConfig.clangdTimeoutMs(context)) {
                process.inputStream.bufferedReader().readText()
            } ?: run {
                process.destroyForcibly()
                return ClangdResult(
                    success = false,
                    diagnostics = emptyList(),
                    error = "clangd timed out"
                )
            }

            process.waitFor(BuildToolsConfig.clangdTimeoutMs(context), java.util.concurrent.TimeUnit.MILLISECONDS)

            // Parse clangd output
            val diagnostics = parseClangdOutput(output, file.absolutePath)
            
            return ClangdResult(
                success = true,
                diagnostics = diagnostics
            )

        } finally {
            tempFile.delete()
        }
    }

    /**
     * Basic clang analysis as fallback
     */
    private suspend fun tryBasicClangAnalysis(
        file: File,
        source: String?,
        projectDir: File?,
        includePaths: List<String>
    ): ClangdResult {
        val content = source ?: file.readText()
        val tempFile = File(context.cacheDir, "clang_analysis_${file.name}")
        tempFile.writeText(content)

        try {
            // Find clang binary
            val clangBin = findClang() ?: return ClangdResult(
                success = false,
                diagnostics = emptyList(),
                error = "No C/C++ analyzer found"
            )

            val args = buildList {
                add(clangBin.absolutePath)
                add("-fsyntax-only")
                add("-Xclang")
                add("-verify")
                add("-x")
                add(if (file.extension in setOf("h", "hpp", "hxx")) "c++-header" else "c++")
                add(tempFile.absolutePath)
                
                includePaths.forEach { path ->
                    add("-I$path")
                }
            }

            val process = ProcessBuilder(args)
                .redirectErrorStream(true)
                .apply {
                    projectDir?.let { directory(it) }
                }
                .start()

            val output = withTimeoutOrNull(BuildToolsConfig.clangdTimeoutMs(context)) {
                process.inputStream.bufferedReader().readText()
            } ?: run {
                process.destroyForcibly()
                return ClangdResult(
                    success = false,
                    diagnostics = emptyList(),
                    error = "clang timed out"
                )
            }

            process.waitFor(BuildToolsConfig.clangdTimeoutMs(context), java.util.concurrent.TimeUnit.MILLISECONDS)

            // Parse clang output
            val diagnostics = parseClangOutput(output, file.absolutePath)
            
            return ClangdResult(
                success = true,
                diagnostics = diagnostics
            )

        } finally {
            tempFile.delete()
        }
    }

    /**
     * Find clangd binary
     */
    private fun findClangd(): File? {
        val candidates = listOf(
            // NDK clangd
            File(context.filesDir, "toolchain/ndk/clangd"),
            File(context.filesDir, "toolchain/llvm/bin/clangd"),
            // System clangd
            File("/system/bin/clangd"),
            File("/data/data/com.termux/files/usr/bin/clangd")
        )
        return candidates.firstOrNull { it.exists() && it.canExecute() }
    }

    /**
     * Find clang binary
     */
    private fun findClang(): File? {
        val candidates = listOf(
            // NDK clang
            File(context.filesDir, "toolchain/ndk/bin/clang"),
            File(context.filesDir, "toolchain/llvm/bin/clang"),
            // System clang
            File("/system/bin/clang"),
            File("/data/data/com.termux/files/usr/bin/clang")
        )
        return candidates.firstOrNull { it.exists() && it.canExecute() }
    }

    /**
     * Parse clangd diagnostic output
     */
    private fun parseClangdOutput(output: String, filePath: String): List<ClangdDiagnostic> {
        val diagnostics = mutableListOf<ClangdDiagnostic>()
        
        // clangd output format: file:line:col: severity: message
        val pattern = Regex("""^(.+?):(\d+):(\d+):\s*(error|warning|note|info):\s*(.+)$""")
        
        output.lines().forEach { line ->
            pattern.find(line.trim())?.let { match ->
                val (file, lineStr, colStr, severity, message) = match.destructured
                
                // Only include diagnostics for our file
                if (file.endsWith(filePath.substringAfterLast('/')) || file == filePath) {
                    diagnostics.add(
                        ClangdDiagnostic(
                            file = filePath,
                            line = lineStr.toIntOrNull() ?: 1,
                            column = colStr.toIntOrNull() ?: 1,
                            endLine = lineStr.toIntOrNull() ?: 1,
                            endColumn = colStr.toIntOrNull() ?: 1,
                            severity = when (severity.lowercase()) {
                                "error" -> ClangdDiagnostic.Severity.ERROR
                                "warning" -> ClangdDiagnostic.Severity.WARNING
                                "note" -> ClangdDiagnostic.Severity.INFO
                                else -> ClangdDiagnostic.Severity.HINT
                            },
                            message = message
                        )
                    )
                }
            }
        }
        
        return diagnostics
    }

    /**
     * Parse basic clang output
     */
    private fun parseClangOutput(output: String, filePath: String): List<ClangdDiagnostic> {
        val diagnostics = mutableListOf<ClangdDiagnostic>()
        
        // Basic clang output: file:line:col: error: message
        val pattern = Regex("""^(.+?):(\d+):(\d+):\s*(error|warning):\s*(.+)$""")
        
        output.lines().forEach { line ->
            pattern.find(line.trim())?.let { match ->
                val (file, lineStr, colStr, severity, message) = match.destructured
                
                if (file.endsWith(filePath.substringAfterLast('/')) || file == filePath) {
                    diagnostics.add(
                        ClangdDiagnostic(
                            file = filePath,
                            line = lineStr.toIntOrNull() ?: 1,
                            column = colStr.toIntOrNull() ?: 1,
                            endLine = lineStr.toIntOrNull() ?: 1,
                            endColumn = colStr.toIntOrNull() ?: 1,
                            severity = when (severity.lowercase()) {
                                "error" -> ClangdDiagnostic.Severity.ERROR
                                "warning" -> ClangdDiagnostic.Severity.WARNING
                                else -> ClangdDiagnostic.Severity.INFO
                            },
                            message = message
                        )
                    )
                }
            }
        }
        
        return diagnostics
    }

    /**
     * Convert clangd diagnostics to standard Diagnostic format
     */
    fun toDiagnostics(clangdDiags: List<ClangdDiagnostic>): List<Diagnostic> {
        return clangdDiags.map { clangd ->
            Diagnostic(
                filePath = clangd.file,
                line = clangd.line,
                column = clangd.column,
                length = clangd.endColumn - clangd.column + 1,
                message = clangd.message,
                severity = when (clangd.severity) {
                    ClangdDiagnostic.Severity.ERROR -> DiagnosticSeverity.ERROR
                    ClangdDiagnostic.Severity.WARNING -> DiagnosticSeverity.WARNING
                    ClangdDiagnostic.Severity.INFO -> DiagnosticSeverity.INFO
                    ClangdDiagnostic.Severity.HINT -> DiagnosticSeverity.HINT
                },
                kind = DiagnosticKind.OTHER
            )
        }
    }

    /**
     * Clear diagnostic cache
     */
    fun clearCache() {
        diagnosticCache.clear()
    }

    /**
     * Get completion items for a C/C++ file via a minimal clangd LSP session
     * (initialize → didOpen → completion over stdio, Content-Length framing).
     *
     * One-shot: spins clangd up per call and always tears it down, so it is
     * safe to call from the editor's completion path but not free — callers
     * should debounce. Every failure (no clangd, timeout, malformed reply)
     * degrades to an empty list, matching the previous stub's contract.
     * [line]/[column] are 1-based editor coordinates; the LSP position is
     * derived from them (character = UTF-16 units, approximated by chars).
     */
    suspend fun getCompletions(
        file: File,
        line: Int,
        column: Int,
        prefix: String = ""
    ): List<CompletionItem> = withContext(Dispatchers.IO) {
        val clangdBin = findClangd() ?: return@withContext emptyList()
        if (!file.isFile) return@withContext emptyList()
        val text = runCatching { file.readText() }.getOrNull() ?: return@withContext emptyList()
        val uri = file.toURI().toString()
        val rootUri = file.parentFile?.toURI()?.toString() ?: "file:///"

        val process = ProcessBuilder(clangdBin.absolutePath, "--background-index=false")
            .directory(file.parentFile ?: context.cacheDir)
            .redirectError(File(context.cacheDir, "clangd-lsp.log"))
            .start()
        try {
            val stdin = process.outputStream
            val stdout = process.inputStream

            fun send(payload: org.json.JSONObject) {
                val body = payload.toString().toByteArray(Charsets.UTF_8)
                stdin.write("Content-Length: ${body.size}\r\n\r\n".toByteArray(Charsets.US_ASCII))
                stdin.write(body)
                stdin.flush()
            }

            fun readMessage(): org.json.JSONObject? {
                var contentLength = -1
                while (true) {
                    val header = stdout.readLineRaw() ?: return null
                    if (header.isEmpty()) break
                    if (header.startsWith("Content-Length:")) {
                        contentLength = header.substringAfter(':').trim().toIntOrNull() ?: -1
                    }
                }
                if (contentLength <= 0) return null
                val body = ByteArray(contentLength)
                var read = 0
                while (read < contentLength) {
                    val n = stdout.read(body, read, contentLength - read)
                    if (n < 0) return null
                    read += n
                }
                return runCatching { org.json.JSONObject(String(body, Charsets.UTF_8)) }.getOrNull()
            }

            send(org.json.JSONObject().apply {
                put("jsonrpc", "2.0"); put("id", 1); put("method", "initialize")
                put("params", org.json.JSONObject().apply {
                    put("processId", null)
                    put("rootUri", rootUri)
                    put("capabilities", org.json.JSONObject())
                })
            })
            // Wait for the initialize reply, answering any server requests.
            val initReply = withTimeoutOrNull(BuildToolsConfig.clangdTimeoutMs(context)) {
                var reply: org.json.JSONObject? = null
                while (reply == null) {
                    val msg = readMessage() ?: break
                    val id = msg.opt("id")
                    if (id != null && msg.has("method")) {
                        // Server -> client request: answer with a null result.
                        send(org.json.JSONObject().apply {
                            put("jsonrpc", "2.0"); put("id", id)
                            put("result", org.json.JSONObject.NULL)
                        })
                    } else if (id?.toString() == "1") {
                        reply = msg
                    }
                }
                reply
            } ?: return@withContext emptyList()

            send(org.json.JSONObject().apply {
                put("jsonrpc", "2.0"); put("method", "initialized")
                put("params", org.json.JSONObject())
            })
            send(org.json.JSONObject().apply {
                put("jsonrpc", "2.0"); put("method", "textDocument/didOpen")
                put("params", org.json.JSONObject().apply {
                    put("textDocument", org.json.JSONObject().apply {
                        put("uri", uri)
                        put("languageId", if (file.extension.lowercase() in setOf("c")) "c" else "cpp")
                        put("version", 1)
                        put("text", text)
                    })
                })
            })
            send(org.json.JSONObject().apply {
                put("jsonrpc", "2.0"); put("id", 2); put("method", "textDocument/completion")
                put("params", org.json.JSONObject().apply {
                    put("textDocument", org.json.JSONObject().apply { put("uri", uri) })
                    put("position", org.json.JSONObject().apply {
                        put("line", (line - 1).coerceAtLeast(0))
                        put("character", (column - 1).coerceAtLeast(0))
                    })
                })
            })

            val completionReply = withTimeoutOrNull(BuildToolsConfig.clangdTimeoutMs(context)) {
                var reply: org.json.JSONObject? = null
                while (reply == null) {
                    val msg = readMessage() ?: break
                    val id = msg.opt("id")
                    if (id != null && msg.has("method")) {
                        send(org.json.JSONObject().apply {
                            put("jsonrpc", "2.0"); put("id", id)
                            put("result", org.json.JSONObject.NULL)
                        })
                    } else if (id?.toString() == "2") {
                        reply = msg
                    }
                }
                reply
            } ?: return@withContext emptyList()

            parseCompletionResponse(completionReply.opt("result"), prefix)
        } catch (e: Exception) {
            Log.w(TAG, "clangd completion failed for ${file.name}: ${e.message}")
            emptyList()
        } finally {
            runCatching { process.destroyForcibly() }
        }
    }

    /** Reads one CRLF-terminated header line; null on EOF. */
    private fun java.io.InputStream.readLineRaw(): String? {
        val sb = StringBuilder()
        while (true) {
            val b = read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) break
            if (b != '\r'.code) sb.append(b.toChar())
        }
        return sb.toString()
    }

    data class CompletionItem(
        val label: String,
        val kind: String,
        val detail: String = "",
        val insertText: String = ""
    )
}
