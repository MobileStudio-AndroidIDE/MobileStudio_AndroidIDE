package com.aide.mobilestudio

import android.app.Activity
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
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
 * SQLite database viewer — a real consumer of the Data settings:
 *  - db_auto_connect (Settings → Data): opens the first table automatically
 *    vs. waits for a table tap.
 *  - db_limit (Settings → Data): SELECT row cap per table view.
 *  - db_show_system (Settings → Data): includes sqlite_master/system tables.
 *  - de_page_size / de_show_null (Settings → Data): paging + NULL rendering.
 *
 * Uses the framework SQLiteDatabase (no external tool needed).
 */
class DbViewerActivity : Activity() {

    private var db: SQLiteDatabase? = null
    private var currentTable: String? = null
    private var page = 0
    private lateinit var tableHost: LinearLayout
    private lateinit var pageLabel: TextView
    private lateinit var title: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val path = intent.getStringExtra("path") ?: run { finish(); return }
        val file = File(path)
        if (!file.isFile) { finish(); return }

        db = runCatching { SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READONLY) }.getOrNull()
        if (db == null) {
            setContentView(errorView("Cannot open database: $path"))
            return
        }

        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#101114"))
        }
        title = TextView(this).apply {
            text = file.name
            setTextColor(Color.WHITE)
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(12), dp(10), dp(12), dp(6))
        }
        root.addView(title)
        tableHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(
            ScrollView(this).apply {
                addView(tableHost)
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            },
        )
        pageLabel = TextView(this).apply {
            setTextColor(Color.LTGRAY)
            textSize = 11f
            setPadding(dp(12), dp(4), dp(12), dp(8))
        }
        root.addView(pageLabel)
        setContentView(root)

        val autoConnect = EditorSettings.dbAutoConnect(this)
        val tables = listTables()
        if (tables.isEmpty()) {
            tableHost.addView(TextView(this).apply {
                text = "(no tables)"
                setTextColor(Color.GRAY)
                setPadding(dp(12), dp(16), dp(12), dp(16))
            })
            return
        }
        // Table chooser row
        val chooser = HorizontalScrollView(this)
        val chooserRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (t in tables) {
            chooserRow.addView(TextView(this).apply {
                text = t
                setTextColor(Color.parseColor("#7FB4FF"))
                textSize = 12f
                typeface = Typeface.MONOSPACE
                setPadding(dp(10), dp(8), dp(10), dp(8))
                setOnClickListener { currentTable = t; page = 0; renderTable() }
            })
        }
        chooser.addView(chooserRow)
        tableHost.addView(chooser)

        if (autoConnect) {
            currentTable = tables.first()
        }
        currentTable?.let { renderTable() }
    }

    private fun errorView(message: String): android.view.View {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(dp(16), dp(16), dp(16), dp(16))
            addView(TextView(this@DbViewerActivity).apply {
                text = message
                setTextColor(Color.parseColor("#E06C75"))
                textSize = 13f
            })
        }
    }

    private fun listTables(): List<String> {
        val showSystem = EditorSettings.dbShowSystem(this)
        val out = mutableListOf<String>()
        db?.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='table' ORDER BY name",
            null,
        )?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0)
                if (!showSystem && (name.startsWith("sqlite_") || name.startsWith("android_"))) continue
                out.add(name)
            }
        }
        return out
    }

    private fun renderTable() {
        val table = currentTable ?: return
        tableHost.removeAllViews()
        val limit = EditorSettings.dbLimit(this).coerceAtLeast(10)
        val pageSize = EditorSettings.pageSize(this).coerceAtLeast(10)
        val showNull = EditorSettings.showNullValues(this)
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val offset = page * pageSize
        val cappedLimit = pageSize.coerceAtMost(limit)

        title.text = "${currentTable} — page ${page + 1} (limit $limit)"
        val cursor: Cursor = try {
            db!!.rawQuery(
                "SELECT * FROM \"${table.replace("\"", "\"\"")}\" LIMIT ? OFFSET ?",
                arrayOf(cappedLimit.toString(), offset.toString()),
            )
        } catch (e: Exception) {
            tableHost.addView(TextView(this).apply {
                text = "Query failed: ${e.message}"
                setTextColor(Color.parseColor("#E06C75"))
                setPadding(dp(12), dp(8), dp(12), dp(8))
            })
            return
        }

        cursor.use { c ->
            // Header
            val headerRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setBackgroundColor(Color.parseColor("#1E2430"))
            }
            for (i in 0 until c.columnCount) {
                headerRow.addView(TextView(this).apply {
                    text = c.getColumnName(i)
                    setTextColor(Color.WHITE)
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    typeface = Typeface.MONOSPACE
                    setPadding(dp(8), dp(6), dp(8), dp(6))
                })
            }
            tableHost.addView(
                HorizontalScrollView(this).apply { addView(headerRow) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
            )
            while (c.moveToNext()) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setBackgroundColor(Color.parseColor("#14171D"))
                }
                for (i in 0 until c.columnCount) {
                    val value = if (c.isNull(i)) null else c.getString(i)
                    row.addView(TextView(this).apply {
                        text = if (value == null) {
                            if (showNull) "NULL" else ""
                        } else value
                        setTextColor(if (value == null) Color.parseColor("#5A6270") else Color.WHITE)
                        textSize = 11f
                        typeface = Typeface.MONOSPACE
                        setPadding(dp(8), dp(5), dp(8), dp(5))
                    })
                }
                tableHost.addView(
                    HorizontalScrollView(this).apply { addView(row) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT),
                )
            }
        }
        pageLabel.text = "rows ${offset + 1}–${offset + cappedLimit}  ·  db_limit=$limit"
    }

    override fun onDestroy() {
        runCatching { db?.close() }
        super.onDestroy()
    }
}
