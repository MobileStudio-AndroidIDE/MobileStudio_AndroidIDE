package com.aide.mobilestudio

import com.aide.mobilestudio.analysis.ClangdAnalyzer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-parsing tests for the clangd LSP completion response (no process). */
class ClangdCompletionParsingTest {

    private fun listResult(vararg items: JSONObject): JSONObject =
        JSONObject().put("isIncomplete", false).put("items", JSONArray(items.toList()))

    private fun item(label: String, kind: Int = 3, detail: String = "", insert: String? = null): JSONObject =
        JSONObject().apply {
            put("label", label)
            put("kind", kind)
            if (detail.isNotBlank()) put("detail", detail)
            if (insert != null) put("insertText", insert)
        }

    @Test
    fun `parses CompletionList items with kind names`() {
        val result = listResult(
            item("printf", kind = 3, detail = "int printf(const char*, ...)"),
            item("std", kind = 9),
        )
        val completions = ClangdAnalyzer.parseCompletionResponse(result)
        assertEquals(2, completions.size)
        assertEquals("printf", completions[0].label)
        assertEquals("function", completions[0].kind)
        assertEquals("int printf(const char*, ...)", completions[0].detail)
        assertEquals("printf", completions[0].insertText) // falls back to label
        assertEquals("module", completions[1].kind)
    }

    @Test
    fun `parses bare array result and textEdit insert text`() {
        val withEdit = item("cout").apply {
            put("textEdit", JSONObject().put("newText", "std::cout"))
        }
        val completions = ClangdAnalyzer.parseCompletionResponse(JSONArray().put(withEdit))
        assertEquals(1, completions.size)
        assertEquals("std::cout", completions[0].insertText)
    }

    @Test
    fun `prefix filters case-insensitively`() {
        val result = listResult(item("Print"), item("printf"), item("scan"))
        val completions = ClangdAnalyzer.parseCompletionResponse(result, prefix = "pri")
        assertEquals(listOf("Print", "printf"), completions.map { it.label })
        assertTrue(ClangdAnalyzer.parseCompletionResponse(result, prefix = "zzz").isEmpty())
    }

    @Test
    fun `null and malformed results are empty`() {
        assertTrue(ClangdAnalyzer.parseCompletionResponse(null).isEmpty())
        assertTrue(ClangdAnalyzer.parseCompletionResponse(JSONObject()).isEmpty())
        assertTrue(ClangdAnalyzer.parseCompletionResponse("nope").isEmpty())
        // Blank labels are skipped, duplicates collapsed.
        val dupes = listResult(item(""), item("foo"), item("foo"))
        assertEquals(listOf("foo"), ClangdAnalyzer.parseCompletionResponse(dupes).map { it.label })
    }
}
