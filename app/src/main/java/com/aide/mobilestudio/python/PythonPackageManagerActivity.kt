package com.aide.mobilestudio.python

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import com.aide.mobilestudio.R
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class PythonPackageManagerActivity : AppCompatActivity() {

    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, PythonPackageManagerActivity::class.java))
        }
    }

    private lateinit var searchField: EditText
    private lateinit var resultsContainer: LinearLayout
    private lateinit var progressBar: ProgressBar
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val packages = mutableListOf<PythonPackage>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val rootView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 16)
            setBackgroundColor(0xFF101114.toInt())
        }

        // Title
        val title = TextView(this).apply {
            text = "Python Packages"
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
        }

        // Search field
        searchField = EditText(this).apply {
            hint = "Search packages..."
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF9B9DA3.toInt())
            setBackgroundResource(R.drawable.bg_input_dark)
            setPadding(16, 12, 16, 12)
            textSize = 14f
        }

        val searchButton = Button(this).apply {
            text = "Search"
            setBackgroundColor(0xFF3574F0.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            setOnClickListener { searchPackages(searchField.text.toString()) }
        }

        progressBar = ProgressBar(this).apply {
            visibility = View.GONE
        }

        resultsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }

        rootView.addView(title)
        rootView.addView(searchField)
        rootView.addView(searchButton)
        rootView.addView(progressBar)
        rootView.addView(resultsContainer)

        setContentView(rootView)

        // Initial load
        searchPackages("")
    }

    private fun searchPackages(query: String) {
        resultsContainer.removeAllViews()
        progressBar.visibility = View.VISIBLE

        executor.execute {
            try {
                val results = fetchPackages(query).toMutableList()
                runOnUiThread {
                    progressBar.visibility = View.GONE
                    results.forEach { pkg ->
                        addPackageItem(pkg)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    progressBar.visibility = View.GONE
                    Toast.makeText(this, "Search failed: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun fetchPackages(query: String): MutableList<PythonPackage> {
        val packages = mutableListOf<PythonPackage>()

        // Search MobileStudio-AndroidPython index first
        val indexUrl = "https://mobilestudio-androidide.github.io/MobileStudio-AndroidPython/simple/"
        try {
            val conn = URL(indexUrl).openConnection() as HttpURLConnection
            conn.connectTimeout = 10000
            conn.readTimeout = 30000

            if (conn.responseCode == 200) {
                val reader = conn.inputStream.bufferedReader()
                val content = reader.readText()

                // Parse package links from simple index
                val pkgPattern = """href="([^"]+)"[^>]*>([^<]+)""".toRegex()
                pkgPattern.findAll(content).forEach { match ->
                    val url = match.groupValues[1]
                    val name = match.groupValues[2]
                    if (url.endsWith("/")) {
                        packages.add(PythonPackage(
                            name = name,
                            version = "latest",
                            url = url,
                            androidCompatible = url.contains("android_28_arm64_v8a") || url.contains("none")
                        ))
                    }
                }
            }
        } catch (e: Exception) {
            // Continue to PyPI fallback
        }

        // PyPI fallback for pure Python packages
        if (query.isNotBlank() && packages.isEmpty()) {
            val pypiUrl = "https://pypi.org/pypi/${query.trim()}/json"
            try {
                val conn = URL(pypiUrl).openConnection() as HttpURLConnection
                conn.connectTimeout = 10000
                if (conn.responseCode == 200) {
                    val reader = conn.inputStream.bufferedReader()
                    val data = JSONObject(reader.readText())
                    val info = data.getJSONObject("info")
                    packages.add(PythonPackage(
                        name = info.optString("name", query),
                        version = info.optString("version", "latest"),
                        url = "https://pypi.org/pypi/${query}/json",
                        androidCompatible = false // Unknown, user must choose
                    ))
                }
            } catch (e: Exception) {
                // Ignore
            }
        }

        return packages.subList(0, minOf(100, packages.size)) // Limit results
    }

    private fun addPackageItem(pkg: PythonPackage) {
        val item = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 8, 0, 8)
            setBackgroundColor(0xFF181A1F.toInt())
        }

        val name = TextView(this).apply {
            text = pkg.name
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 14f
            typeface = Typeface.DEFAULT
            setPadding(0, 0, 16, 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val version = TextView(this).apply {
            text = pkg.version
            setTextColor(0xFF9B9DA3.toInt())
            textSize = 12f
            typeface = Typeface.DEFAULT
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        val installBtn = Button(this).apply {
            text = if (pkg.androidCompatible) "Install" else "Install (may fail)"
            setBackgroundColor(if (pkg.androidCompatible) 0xFF57965C.toInt() else 0xFFD8A762.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            setOnClickListener { installPackage(pkg) }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }

        val compatLabel = TextView(this).apply {
            text = if (pkg.androidCompatible) "[Android OK]" else "[Check wheel]"
            setTextColor(if (pkg.androidCompatible) 0xFF57965C.toInt() else 0xFFFFA500.toInt())
            textSize = 11f
        }

        item.addView(name)
        item.addView(version)
        item.addView(compatLabel)
        item.addView(installBtn)

        resultsContainer.addView(item)
    }

    private fun installPackage(pkg: PythonPackage) {
        val toast = Toast.makeText(this, "Installing ${pkg.name}...", Toast.LENGTH_LONG)
        toast.show()

        try {
            val result = PyBridge.pip(this, "install", pkg.name)
            if (result.ok()) {
                toast.setText("Installed ${pkg.name}")
            } else {
                toast.setText("Failed: ${result.stderr.take(100)}")
            }
        } catch (e: Exception) {
            toast.setText("Error: ${e.message}")
        }
    }
}

data class PythonPackage(
    val name: String,
    val version: String,
    val url: String,
    val androidCompatible: Boolean
)
