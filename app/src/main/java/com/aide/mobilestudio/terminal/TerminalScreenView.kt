package com.aide.mobilestudio.terminal

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max

/**
 * Termux-style terminal screen: renders a [TerminalEmulator] grid cell-by-cell
 * with colors, bold/underline/reverse, a blinking block cursor, scrollback
 * (vertical drag) and automatic cols/rows fitting from the view size.
 *
 * The view owns only rendering + gesture scrolling; all input goes through
 * the host (PTY writes). [onGridResized] tells the host to resize the PTY so
 * readline/apps agree with the visible grid.
 */
class TerminalScreenView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    val emulator = TerminalEmulator(cols = 80, rows = 24)

    /** Host hook: the grid dimensions changed → resize the PTY. */
    var onGridResized: ((cols: Int, rows: Int) -> Unit)? = null

    /**
     * Direct-typing input (Termux style — no separate composer). The host
     * wires these to the PTY: onTextInput applies latched modifiers, onEnter
     * writes "\n", onEscapeSeq sends a raw escape, onBackspace writes 0x7F.
     */
    var onTextInput: ((String) -> Unit)? = null
    var onBackspace: (() -> Unit)? = null
    var onEnter: (() -> Unit)? = null
    var onEscapeSeq: ((String) -> Unit)? = null

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.MONOSPACE
        textSize = 34f
        isSubpixelText = true
    }
    private val bgPaint = Paint().apply { style = Paint.Style.FILL }
    private val cursorPaint = Paint().apply {
        style = Paint.Style.FILL
        color = 0x5580C0F5.toInt()
    }

    private var cellW = 0f
    private var cellH = 0f
    var visibleRows = 24
        private set
    private var scrollOffset = 0 // lines into scrollback (0 = live screen)

    /** Blinking cursor — Termux paces it at ~500ms. */
    private var cursorVisible = true
    private val blinkRunnable = object : Runnable {
        override fun run() {
            cursorVisible = !cursorVisible
            invalidate()
            postDelayed(this, 530)
        }
    }

    init {
        emulator.onScreenUpdate = { postInvalidateOnAnimation() }
        isFocusable = true
        isFocusableInTouchMode = true

        val detector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onScroll(
                e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float,
            ): Boolean {
                val back = emulator.getScrollBackSize()
                if (back == 0) return true
                val lineDelta = (dy / max(cellH, 1f)).toInt()
                if (lineDelta == 0) return true
                scrollOffset = (scrollOffset - lineDelta).coerceIn(0, back)
                invalidate()
                return true
            }

            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (scrollOffset != 0) {
                    scrollOffset = 0
                    invalidate()
                }
                // Termux behavior: tapping the screen focuses it and opens the
                // soft keyboard — typing goes straight into the PTY.
                requestFocus()
                showSoftInput()
                performClick()
                return true
            }
        })
        setOnTouchListener { v, event ->
            detector.onTouchEvent(event)
            if (event.actionMasked == MotionEvent.ACTION_UP) v.performClick()
            true
        }
    }

    fun showSoftInput() {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE)
                as? android.view.inputmethod.InputMethodManager
        runCatching { imm?.showSoftInput(this, 0) }
    }

    override fun onCheckIsTextEditor(): Boolean = true

    /**
     * IME bridge: soft-keyboard text flows to the PTY the same way hardware
     * keys do. No separate composer field — the screen IS the input.
     */
    override fun onCreateInputConnection(outAttrs: android.view.inputmethod.EditorInfo):
            android.view.inputmethod.InputConnection? {
        outAttrs.inputType = android.text.InputType.TYPE_NULL
        outAttrs.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_NONE or
            android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN or
            android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI
        return object : android.view.inputmethod.BaseInputConnection(this, false) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                val t = text?.toString().orEmpty()
                if (t.isNotEmpty()) onTextInput?.invoke(t)
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                repeat(beforeLength.coerceAtLeast(0)) { onBackspace?.invoke() }
                return true
            }

            override fun sendKeyEvent(event: android.view.KeyEvent?): Boolean {
                val e = event ?: return false
                if (e.action == android.view.KeyEvent.ACTION_DOWN) {
                    when (e.keyCode) {
                        android.view.KeyEvent.KEYCODE_ENTER -> { onEnter?.invoke(); return true }
                        android.view.KeyEvent.KEYCODE_DEL -> { onBackspace?.invoke(); return true }
                        android.view.KeyEvent.KEYCODE_DPAD_UP -> { onEscapeSeq?.invoke("\u001B[A"); return true }
                        android.view.KeyEvent.KEYCODE_DPAD_DOWN -> { onEscapeSeq?.invoke("\u001B[B"); return true }
                        android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> { onEscapeSeq?.invoke("\u001B[C"); return true }
                        android.view.KeyEvent.KEYCODE_DPAD_LEFT -> { onEscapeSeq?.invoke("\u001B[D"); return true }
                    }
                    val ch = e.unicodeChar
                    if (ch in 1..0xFFFF && ch.toChar() != '\n') onTextInput?.invoke(ch.toChar().toString())
                }
                return true
            }

            override fun performEditorAction(actionCode: Int): Boolean {
                onEnter?.invoke()
                return true
            }
        }
    }

    /** Hardware keyboard: printable chars + Enter + Del + ctrl-combos. */
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        val e = event ?: return super.onKeyDown(keyCode, event)
        val ctrl = e.metaState and android.view.KeyEvent.META_CTRL_ON != 0
        val alt = e.metaState and android.view.KeyEvent.META_ALT_ON != 0
        when (keyCode) {
            android.view.KeyEvent.KEYCODE_ENTER -> { onEnter?.invoke(); return true }
            android.view.KeyEvent.KEYCODE_DEL -> { onBackspace?.invoke(); return true }
            android.view.KeyEvent.KEYCODE_DPAD_UP -> { onEscapeSeq?.invoke(applyMods("\u001B[A", ctrl, alt)); return true }
            android.view.KeyEvent.KEYCODE_DPAD_DOWN -> { onEscapeSeq?.invoke(applyMods("\u001B[B", ctrl, alt)); return true }
            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> { onEscapeSeq?.invoke(applyMods("\u001B[C", ctrl, alt)); return true }
            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> { onEscapeSeq?.invoke(applyMods("\u001B[D", ctrl, alt)); return true }
            android.view.KeyEvent.KEYCODE_TAB -> { onEscapeSeq?.invoke(applyMods("\t", ctrl, alt)); return true }
            android.view.KeyEvent.KEYCODE_PAGE_UP -> { onEscapeSeq?.invoke("\u001B[5~"); return true }
            android.view.KeyEvent.KEYCODE_PAGE_DOWN -> { onEscapeSeq?.invoke("\u001B[6~"); return true }
            android.view.KeyEvent.KEYCODE_MOVE_HOME -> { onEscapeSeq?.invoke("\u001B[H"); return true }
            android.view.KeyEvent.KEYCODE_MOVE_END -> { onEscapeSeq?.invoke("\u001B[F"); return true }
            android.view.KeyEvent.KEYCODE_ESCAPE -> { onEscapeSeq?.invoke("\u001B"); return true }
        }
        val ch = e.unicodeChar
        if (ch > 0) {
            var c = ch.toChar()
            if (ctrl && c.code in 0x40..0x7F) c = (c.code and 0x1F).toChar()
            onTextInput?.invoke(if (alt) "\u001B$c" else c.toString())
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun applyMods(seq: String, ctrl: Boolean, alt: Boolean): String {
        var out = seq
        if (ctrl && out.startsWith("\u001B[") && out.length >= 2) {
            val last = out.last()
            out = when (last) {
                '~' -> out.dropLast(1) + ";5~"
                else -> out.dropLast(1) + ";5" + last
            }
        }
        if (alt) out = "\u001B" + out
        return out
    }

    /** Terminal font size in sp (Settings → term_font_size). */
    var fontSizeSp: Float = 12f
        set(value) {
            field = value
            textPaint.textSize = value * resources.displayMetrics.scaledDensity
            relayoutCells()
            invalidate()
        }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        relayoutCells()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post(blinkRunnable)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(blinkRunnable)
        super.onDetachedFromWindow()
    }

    private fun relayoutCells() {
        val charWidths = FloatArray(96)
        var sum = 0f
        var count = 0
        for (code in 33..95) { // printable ascii sample
            val ch = (code + 31).toChar()
            val w = textPaint.measureText(ch.toString())
            sum += w
            count++
        }
        cellW = max(1f, sum / count.coerceAtLeast(1))
        val fm = textPaint.fontMetrics
        cellH = max(1f, fm.bottom - fm.top)
        val newCols = (width / cellW).toInt().coerceIn(20, 300)
        val newRows = (height / cellH).toInt().coerceIn(5, 120)
        if (newCols != emulator.getCols() || newRows != emulator.getRows()) {
            emulator.resize(newCols, newRows)
            onGridResized?.invoke(newCols, newRows)
        }
        visibleRows = newRows
    }

    override fun onDraw(canvas: Canvas) {
        val defaultBg = TerminalEmulator.DEFAULT_BG
        canvas.drawColor(defaultBg)
        val fm = textPaint.fontMetrics
        val baseline = -fm.top

        fun drawRow(rowCells: List<TerminalEmulator.Cell>, rowIndex: Int, onScreen: Boolean) {
            val y = rowIndex * cellH
            if (y > height || y + cellH < 0) return
            var col = 0
            while (col < rowCells.size) {
                val cell = rowCells[col]
                // Run-merge consecutive cells with identical style.
                var end = col
                while (
                    end < rowCells.size &&
                    rowCells[end].fg == cell.fg && rowCells[end].bg == cell.bg &&
                    rowCells[end].bold == cell.bold && rowCells[end].underline == cell.underline &&
                    rowCells[end].reverse == cell.reverse
                ) end++
                val x0 = col * cellW
                val x1 = end * cellW
                val bg = cell.effectiveBg
                if (bg != defaultBg) {
                    bgPaint.color = bg
                    canvas.drawRect(x0, y, x1, y + cellH, bgPaint)
                }
                val text = buildString {
                    for (i in col until end) append(rowCells[i].char)
                }.trimEnd()
                if (text.isNotEmpty()) {
                    textPaint.color = cell.effectiveFg
                    textPaint.isFakeBoldText = cell.bold
                    textPaint.isUnderlineText = cell.underline
                    canvas.drawText(text, x0, y + baseline, textPaint)
                    textPaint.isFakeBoldText = false
                    textPaint.isUnderlineText = false
                }
                col = end
            }
        }

        val back = emulator.getScrollBackSize()
        if (scrollOffset > 0) {
            // Scrolled into history: show scrollback rows from the offset.
            val top = back - scrollOffset - visibleRows + 1
            for (r in 0 until visibleRows) {
                val idx = top + r
                if (idx < 0 || idx >= back) continue
                drawRow(emulator.getScrollBackLine(idx), r, onScreen = false)
            }
        } else {
            for (r in 0 until visibleRows.coerceAtMost(emulator.getRows())) {
                drawRow(emulator.getLine(r), r, onScreen = true)
            }
            // Blinking block cursor on the live screen only.
            if (cursorVisible) {
                val cr = emulator.getCursorRow()
                val cc = emulator.getCursorCol()
                val cx = cc * cellW
                val cy = cr * cellH
                if (cy >= 0 && cy <= height) canvas.drawRect(cx, cy, cx + cellW, cy + cellH, cursorPaint)
            }
        }
    }

    /** Whole visible transcript as plain text (scrollback + screen) — for Copy. */
    fun textSnapshot(): String {
        val out = StringBuilder()
        for (r in 0 until emulator.getScrollBackSize()) {
            out.append(rowText(emulator.getScrollBackLine(r))).append('\n')
        }
        for (r in 0 until emulator.getRows()) {
            out.append(rowText(emulator.getLine(r))).append('\n')
        }
        return out.toString().trimEnd()
    }

    private fun rowText(row: List<TerminalEmulator.Cell>): String {
        val sb = StringBuilder(row.size)
        for (c in row) sb.append(c.char)
        return sb.toString().trimEnd()
    }

    fun jumpToBottom() {
        scrollOffset = 0
        invalidate()
    }

    /** Scrolls the scrollback by [lines] rows (negative = up/history). */
    fun scrollLines(lines: Int) {
        val back = emulator.getScrollBackSize()
        if (back == 0) return
        scrollOffset = (scrollOffset - lines).coerceIn(0, back)
        invalidate()
    }
}
