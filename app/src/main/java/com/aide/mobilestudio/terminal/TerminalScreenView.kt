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
    private var visibleRows = 24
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
        isFocusableInTouchMode = false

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
}
