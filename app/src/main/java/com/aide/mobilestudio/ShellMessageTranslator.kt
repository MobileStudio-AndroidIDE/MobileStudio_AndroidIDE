package com.aide.mobilestudio

import android.content.Context

/**
 * Ubuntu-style translation of common shell messages for the terminal pane.
 *
 * Linux distributions localize libc/toolbox error strings ("No such file or
 * directory" → "그런 디렉터리나 파일이 없습니다"); this brings the same
 * experience to the in-app terminal. Only known fixed phrases are replaced —
 * file paths, command names and everything else pass through untouched, so
 * scripts, prompts and program output are never corrupted.
 *
 * Phrases are translated for Korean inline; every other language resolves the
 * English source through the offline AppLanguage packs (falling back to
 * English when a pack has no entry). Enable/disable via
 * [EditorSettings.shellTranslateMessages] (Settings → Terminal).
 */
object ShellMessageTranslator {

    /** Fixed multi-word phrases, replaced verbatim wherever they appear. */
    private val PHRASES: List<Pair<String, String>> = listOf(
        "No such file or directory" to "그런 파일이나 디렉터리가 없습니다",
        "command not found" to "명령을 찾을 수 없음",
        "Permission denied" to "권한이 거부되었습니다",
        "Operation not permitted" to "작업이 허가되지 않았습니다",
        "Directory not empty" to "디렉터리가 비어 있지 않습니다",
        "No space left on device" to "기기에 남은 공간이 없습니다",
        "Read-only file system" to "읽기 전용 파일 시스템입니다",
        "Connection refused" to "연결이 거부되었습니다",
        "Network is unreachable" to "네트워크에 접근할 수 없습니다",
        "Invalid argument" to "잘못된 인수입니다",
        "No such process" to "그런 프로세스가 없습니다",
        "Not a directory" to "디렉터리가 아닙니다",
        "Is a directory" to "디렉터리입니다",
        "File exists" to "파일이 이미 있습니다",
        "Syntax error" to "구문 오류",
        "Segmentation fault" to "세그멘테이션 오류(메모리 접근 위반)",
    )

    /**
     * Standalone words that must not match inside longer words (a path named
     * "undecided" must never become "und죽음"), so they go through word-boundary
     * regexes instead of plain replacement.
     */
    private val WORDS: List<Pair<String, String>> = listOf(
        "died" to "죽음",
        "Killed" to "강제 종료됨",
        "Terminated" to "종료됨",
        "Aborted" to "비정상 종료됨",
    )

    /** Pre-compiled word-boundary patterns for [WORDS] (never per-call). */
    private val wordPatterns: List<Pair<Regex, String>> = WORDS.map { (en, ko) ->
        Regex("""\b${Regex.escape(en)}\b""") to ko
    }

    /**
     * Translates one PTY chunk. Called on the render path, so it never touches
     * the network and never allocates regexes per call beyond the word set.
     */
    fun translate(context: Context, chunk: String): String {
        if (chunk.isEmpty()) return chunk
        val code = AppLanguage.current(context).code
        if (code == "en") return chunk
        if (code == "ko") {
            var out = chunk
            for ((en, ko) in PHRASES) out = out.replace(en, ko)
            for ((pattern, ko) in wordPatterns) out = pattern.replace(out, ko)
            return out
        }
        var out = chunk
        for ((en, _) in PHRASES) {
            val localized = AppLanguage.literalOffline(context, en)
            if (localized != en) out = out.replace(en, localized)
        }
        return out
    }
}
