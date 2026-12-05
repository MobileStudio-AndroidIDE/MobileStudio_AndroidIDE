package com.aide.mobilestudio

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File

/**
 * CSV viewer — a real consumer of the Data settings:
 *  - csv_separator / csv_quote (Settings → Data): parsing rules
 *  - csv_first_row_header (Settings → Data): header row styling
 *  - de_page_size (Settings → Data): rows rendered per page (paged at the
 *    bottom; the viewer loads more on demand instead of blowing up memory).
 *  - de_show_null (Settings → Data): empty cells render as `NULL` or blank.
 */
class CsvViewerActivity : Activity() {

    private var page = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra("path") ?: run { finish(); return }
        val file = File(path)
        if (!file.isFile) { finish(); return }

        val separator = EditorSettings.csvSeparator(this).ifEmpty { "," }.first()
        val quote = EditorSettings.csvQuote(this).ifEmpty { "\"" }.first()
        val header = EditorSettings.csvFirstRowHeader(this)
        val pageSize = EditorSettings.pageSize(this).coerceAtLeast(10)
        val showNull = EditorSettings.showNullValues(this)

        val rows = runCatching { parseCsv(file, separator, quote) }.getOrDefault(emptyList())
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#101114"))
        }
        root.addView(TextView(this).apply {
            text = "${file.name} — ${rows.size} rows"
            setTextColor(Color.WHITE)
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(12), dp(10), dp(12), dp(6))
        })

        if (rows.isEmpty()) {
            root.addView(TextView(this).apply {
                text = "(empty or unparsable file)"
                setTextColor(Color.GRAY)
                setPadding(dp(12), dp(20), dp(12), dp(20))
            })
            setContentView(root)
            return
        }

        val tableHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun renderPage() {
            tableHost.removeAllViews()
            val start = if (header) page * pageSize + 1 else page * pageSize
            val end = (start + pageSize).coerceAtMost(rows.size)
            for ((rowIdx, row) in ((start until end).map { rows[it] }).withIndex()) {
                val displayIdx = start + rowIdx
                val isHeaderRow = header && page == 0 && displayIdx == 0
                val rowView = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setBackgroundColor(if (isHeaderRow) Color.parseColor("#1E2430") else Color.parseColor("#14171D"))
                }
                rowView.addView(TextView(this).apply {
                    text = displayIdx.toString()
                    setTextColor(Color.GRAY)
                    textSize = 11f
                    typeface = Typeface.MONOSPACE
                    gravity = Gravity.CENTER
                    setPadding(dp(6), dp(6), dp(6), dp(6))
                })
                for (cell in row) {
                    rowView.addView(TextView(this).apply {
                        text = if (cell.isEmpty() && showNull) "NULL" else cell
                        setTextColor(if (cell.isEmpty() && showNull) Color.parseColor("#5A6270") else Color.WHITE)
                        textSize = 12f
                        typeface = if (isHeaderRow) Typeface.DEFAULT_BOLD else Typeface.MONOSPACE
                        setPadding(dp(8), dp(6), dp(8), dp(6))
                    })
                }
                tableHost.addView(
                    HorizontalScrollView(this).apply { addView(rowView) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                )
            }
        }
        renderPage()

        root.addView(
            ScrollView(this).apply {
                addView(tableHost)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            },
        )

        // Pager
        val pager = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(6), dp(8), dp(10))
        }
        fun pageButton(label: String, onClick: () -> Unit) {
            pager.addView(TextView(this).apply {
                text = label
                setTextColor(Color.WHITE)
                textSize = 13f
                setPadding(dp(16), dp(8), dp(16), dp(8))
                setBackgroundColor(Color.parseColor("#2A2F3A"))
                gravity = Gravity.CENTER
                setOnClickListener { onClick() }
            })
        }
        val pageLabel = TextView(this).apply {
            setTextColor(Color.LTGRAY)
            textSize = 12f
            setPadding(dp(12), 0, dp(12), 0)
        }
        fun updatePager() {
            val lastPage = ((rows.size - (if (header) 1 else 0)) / pageSize).coerceAtLeast(0)
            pageLabel.text = "page ${page + 1} / ${lastPage + 1}"
        }
        pageButton("◀") { if (page > 0) { page--; renderPage(); updatePager() } }
        pager.addView(pageLabel)
        pageButton("▶") {
            val lastPage = ((rows.size - (if (header) 1 else 0)) / pageSize).coerceAtLeast(0)
            if (page < lastPage) { page++; renderPage(); updatePager() }
        }
        updatePager()
        root.addView(pager)
        setContentView(root)
    }

    /** Minimal RFC-4180-ish parser honouring the configured separator/quote. */
    private fun parseCsv(file: File, sep: Char, quote: Char): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        file.useLines { lines ->
            var current = mutableListOf<String>()
            var cell = StringBuilder()
            var inQuotes = false
            for (rawLine in lines) {
                var line = rawLine
                if (inQuotes) {
                    cell.append('\n')
                } else if (cell.isNotEmpty() && current.isNotEmpty() && cell.isBlank()) {
                    cell.clear()
                }
                var i = 0
                while (i < line.length) {
                    val c = line[i]
                    when {
                        c == quote && inQuotes && i + 1 < line.length && line[i + 1] == quote -> {
                            cell.append(quote); i++
                        }
                        c == quote -> inQuotes = !inQuotes
                        c == sep && !inQuotes -> { current.add(cell.toString()); cell = StringBuilder() }
                        else -> cell.append(c)
                    }
                    i++
                }
                if (!inQuotes) {
                    current.add(cell.toString())
                    rows.add(current.toList())
                    current = mutableListOf()
                    cell = StringBuilder()
                }
            }
            if (cell.isNotEmpty() || current.isNotEmpty()) {
                current.add(cell.toString())
                rows.add(current.toList())
            }
        }
        return rows
    }
}
