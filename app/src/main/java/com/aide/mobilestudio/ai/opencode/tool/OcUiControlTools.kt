package com.aide.mobilestudio.ai.opencode.tool

import com.aide.mobilestudio.ShellRunner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * UI control tools — the AI can inspect, click, scroll, and type in the
 * app's own UI. Uses `uiautomator dump` for reading the view tree and
 * `input tap/swipe/text` for dispatching touch/key events at the system
 * level. Both work on-device without adb (the device IS the host).
 *
 * Example flow:
 *   AI: ui_inspect  →  "Button 'Build' at [590,251][638,333]"
 *   AI: ui_tap(x=614, y=292)  →  Build button pressed
 *   AI: ui_inspect  →  build log appeared
 */
class UiInspectTool : OcTool {
    override val name = "ui_inspect"

    override fun description(ctx: ToolContext): String =
        "Dumps the current screen's UI hierarchy: every visible view with its type, text, " +
            "content description, and touch bounds. Use this to discover what buttons, inputs, " +
            "and labels are on screen before clicking or typing. Returns a compact element list."

    override fun parameters(): JSONObject = JSONObject().apply {
        put("type", "object")
        put("properties", JSONObject().apply {
            put("filter", JSONObject().put("type", "string").put(
                "description", "Optional: only return elements whose text/desc contains this string (case-insensitive).",
            ))
        })
    }

    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolResult {
        val dumpFile = "/data/local/tmp/ms_ui_dump.xml"
        var dumpError: String? = null
        val dump = withContext(Dispatchers.IO) {
            val result = ShellRunner.runSh(
                ctx.androidContext, "uiautomator dump $dumpFile", ctx.worktree,
                shellEnv(ctx, ctx.worktree), 30_000,
            ) { }
            if (result?.exitCode != 0) {
                dumpError = result?.error ?: "exit ${result?.exitCode}"
                ""
            } else {
                File(dumpFile).let { f ->
                    if (f.isFile) f.readText() else {
                        // Fallback: read via cat
                        val sb = StringBuilder()
                        ShellRunner.runSh(ctx.androidContext, "cat $dumpFile", ctx.worktree,
                            shellEnv(ctx, ctx.worktree), 10_000) { line -> sb.appendLine(line) }
                        sb.toString()
                    }
                }
            }
        }
        dumpError?.let { return ToolResult("uiautomator dump failed: $it", isError = true) }
        if (dump.isBlank()) return ToolResult("UI dump is empty", isError = true)

        val filter = args.optString("filter", "").trim()
        val elements = parseUiElements(dump, filter)
        if (elements.isBlank()) {
            return ToolResult("No matching UI elements found" +
                (if (filter.isNotBlank()) " for filter '$filter'" else "") + ".")
        }
        return ToolResult(elements)
    }

    /** Parses uiautomator XML into a compact element list. */
    private fun parseUiElements(xml: String, filter: String): String {
        val out = StringBuilder()
        val nodeRegex = Regex("""<node[^>]*>""")
        for (match in nodeRegex.findAll(xml)) {
            val node = match.value
            fun attr(k: String): String =
                Regex("""$k="([^"]*)"""").find(node)?.groupValues?.get(1) ?: ""
            val text = attr("text")
            val desc = attr("content-desc")
            val cls = attr("class").substringAfterLast('.')
            val bounds = attr("bounds")
            val clickable = attr("clickable") == "true"
            val resourceId = attr("resource-id").substringAfterLast('/')
            if (text.isBlank() && desc.isBlank() && !clickable) continue
            val label = text.ifBlank { desc }
            if (filter.isNotBlank() &&
                !label.contains(filter, ignoreCase = true) &&
                !resourceId.contains(filter, ignoreCase = true)
            ) continue
            // Extract center coordinates from bounds "[x1,y1][x2,y2]"
            val nums = Regex("""\d+""").findAll(bounds).map { it.value.toInt() }.toList()
            if (nums.size < 4) continue
            val cx = (nums[0] + nums[2]) / 2
            val cy = (nums[1] + nums[3]) / 2
            out.appendLine("  [$cls] \"$label\" pos=($cx,$cy) bounds=$bounds" +
                (if (clickable) " [clickable]" else "") +
                (if (resourceId.isNotBlank()) " id=$resourceId" else ""))
        }
        return out.toString()
    }
}

class UiTapTool : OcTool {
    override val name = "ui_tap"

    override fun description(ctx: ToolContext): String =
        "Taps the screen at the given coordinates (or finds a UI element by text and taps its center). " +
            "Use ui_inspect first to discover what is on screen and where elements are."

    override fun parameters(): JSONObject = JSONObject().apply {
        put("type", "object")
        put("properties", JSONObject().apply {
            put("x", JSONObject().put("type", "integer").put("description", "X coordinate."))
            put("y", JSONObject().put("type", "integer").put("description", "Y coordinate."))
            put("text", JSONObject().put("type", "string").put(
                "description", "Alternative: find a UI element containing this text and tap its center.",
            ))
        })
    }

    override fun riskHint(args: JSONObject, ctx: ToolContext): RiskHint = RiskHint.MODIFY

    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolResult {
        val x = if (args.has("x")) args.optInt("x") else null
        val y = if (args.has("y")) args.optInt("y") else null
        val text = args.optString("text", "").trim()

        if (x != null && y != null) {
            return tap(ctx, x, y)
        }
        if (text.isNotBlank()) {
            // Find the element by text via ui_inspect
            val dumpResult = UiInspectTool().execute(JSONObject().put("filter", text), ctx)
            if (dumpResult.isError) return dumpResult
            // Parse the first match's coordinates
            val coordRegex = Regex("""pos=\((\d+),(\d+)\)""")
            val match = coordRegex.find(dumpResult.output)
            if (match == null) {
                return ToolResult("No element found with text '$text'", isError = true)
            }
            val cx = match.groupValues[1].toInt()
            val cy = match.groupValues[2].toInt()
            return tap(ctx, cx, cy)
        }
        return ToolResult("Error: provide x,y or text", isError = true)
    }

    private suspend fun tap(ctx: ToolContext, x: Int, y: Int): ToolResult {
        val result = withContext(Dispatchers.IO) {
            ShellRunner.runSh(
                ctx.androidContext, "input tap $x $y", ctx.worktree,
                shellEnv(ctx, ctx.worktree), 10_000,
            ) { }
        }
        return if (result?.exitCode == 0) {
            ToolResult("Tapped ($x, $y)")
        } else {
            ToolResult("input tap failed: ${result?.error ?: "exit ${result?.exitCode}"}", isError = true)
        }
    }
}

class UiScrollTool : OcTool {
    override val name = "ui_scroll"

    override fun description(ctx: ToolContext): String =
        "Scrolls the screen up or down by swiping. direction: 'up' (scrolls content up = see more below) " +
            "or 'down' (scrolls content down = see above)."

    override fun parameters(): JSONObject = JSONObject().apply {
        put("type", "object")
        put("properties", JSONObject().apply {
            put("direction", JSONObject().put("type", "string").put(
                "description", "Scroll direction: 'up' or 'down'. Defaults to 'up'.",
            ))
        })
    }

    override fun riskHint(args: JSONObject, ctx: ToolContext): RiskHint = RiskHint.MODIFY

    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolResult {
        val direction = args.optString("direction", "up").lowercase()
        // Swipe from bottom-to-top scrolls content up (reveals below).
        val (x1, y1, x2, y2) = if (direction == "down") {
            listOf(360, 400, 360, 1100)  // swipe down = see above
        } else {
            listOf(360, 1100, 360, 400)  // swipe up = see below
        }
        val result = withContext(Dispatchers.IO) {
            ShellRunner.runSh(
                ctx.androidContext, "input swipe $x1 $y1 $x2 $y2 300", ctx.worktree,
                shellEnv(ctx, ctx.worktree), 10_000,
            ) { }
        }
        return if (result?.exitCode == 0) {
            ToolResult("Scrolled $direction")
        } else {
            ToolResult("input swipe failed", isError = true)
        }
    }
}

class UiTypeTool : OcTool {
    override val name = "ui_type"

    override fun description(ctx: ToolContext): String =
        "Types text into the currently focused input field. Tap an input field first with ui_tap, " +
            "then use this to enter text."

    override fun parameters(): JSONObject = JSONObject().apply {
        put("type", "object")
        put("properties", JSONObject().apply {
            put("text", JSONObject().put("type", "string").put(
                "description", "The text to type. Use \\n for enter.",
            ))
        })
    }

    override fun riskHint(args: JSONObject, ctx: ToolContext): RiskHint = RiskHint.MODIFY

    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolResult {
        val text = args.optString("text", "")
        if (text.isBlank()) return ToolResult("Error: text is empty", isError = true)
        // input text doesn't handle spaces — replace with %s
        val escaped = text.replace(" ", "%s").replace("\"", "\\\"")
        val result = withContext(Dispatchers.IO) {
            ShellRunner.runSh(
                ctx.androidContext, "input text \"$escaped\"", ctx.worktree,
                shellEnv(ctx, ctx.worktree), 10_000,
            ) { }
        }
        // input text %s → literal space handled by the input command
        return if (result?.exitCode == 0) {
            ToolResult("Typed: $text")
        } else {
            ToolResult("input text failed", isError = true)
        }
    }
}

class UiBackTool : OcTool {
    override val name = "ui_back"

    override fun description(ctx: ToolContext): String =
        "Presses the system Back button."

    override fun parameters(): JSONObject = JSONObject().apply {
        put("type", "object")
        put("properties", JSONObject())
    }

    override fun riskHint(args: JSONObject, ctx: ToolContext): RiskHint = RiskHint.MODIFY

    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolResult {
        val result = withContext(Dispatchers.IO) {
            ShellRunner.runSh(
                ctx.androidContext, "input keyevent KEYCODE_BACK", ctx.worktree,
                shellEnv(ctx, ctx.worktree), 10_000,
            ) { }
        }
        return if (result?.exitCode == 0) ToolResult("Back pressed")
        else ToolResult("input keyevent failed", isError = true)
    }
}
