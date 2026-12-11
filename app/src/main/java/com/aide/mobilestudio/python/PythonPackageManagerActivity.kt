package com.aide.mobilestudio.python

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.aide.mobilestudio.R
import com.aide.mobilestudio.getStringIfKorean
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class PythonPackageManagerActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "MS_PY"
        private const val SCIENCE_DOWNLOAD_URL =
            "https://github.com/MobileStudio-AndroidIDE/MobileStudio_AndroidIDE/releases"
        private const val INDEX_BASE =
            "https://mobilestudio-androidide.github.io/MobileStudio-AndroidPython/simple/"
        /** Android 전용 네이티브 wheel이 존재하는 대표 패키지 (빠른 선별용 폴백) */
        private val KNOWN_NATIVE = setOf(
            "numpy", "scipy", "pandas", "matplotlib", "pillow", "opencv-python-headless",
            "scikit-learn", "scikit-image", "onnxruntime", "tflite-runtime", "numba",
            "llvmlite", "h5py", "cryptography", "cffi", "orjson", "msgpack", "lxml",
            "psutil", "pydantic-core", "ml-dtypes", "kiwisolver", "contourpy",
            "sentencepiece", "pycocotools", "safetensors", "tokenizers", "uvloop",
            "zstandard", "pyyaml", "regex", "aiohttp", "markupsafe", "rpds-py",
            "propcache", "multidict", "frozenlist", "yarl"
        )

        fun start(context: Context) {
            context.startActivity(Intent(context, PythonPackageManagerActivity::class.java))
        }
    }

    private lateinit var searchField: EditText
    private lateinit var resultsContainer: LinearLayout
    private lateinit var progressBar: ProgressBar
    private lateinit var statusLabel: TextView
    private val executor: ExecutorService = Executors.newSingleThreadExecutor()
    private val nativeCache = mutableMapOf<String, Boolean>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(16, 16, 16, 16)
            setBackgroundColor(0xFF101114.toInt())
        }

        val title = TextView(this).apply {
            text = getStringIfKorean("Python 패키지", "Python Packages")
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
        }

        searchField = EditText(this).apply {
            hint = getStringIfKorean("패키지 검색...", "Search packages...")
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF9B9DA3.toInt())
            setBackgroundResource(R.drawable.bg_input_dark)
            setPadding(16, 12, 16, 12)
            textSize = 14f
        }

        val searchButton = Button(this).apply {
            text = getStringIfKorean("검색", "Search")
            setBackgroundColor(0xFF3574F0.toInt())
            setTextColor(0xFFFFFFFF.toInt())
            setOnClickListener { searchPackages(searchField.text.toString()) }
        }

        progressBar = ProgressBar(this).apply { visibility = View.GONE }
        statusLabel = TextView(this).apply {
            setTextColor(0xFF9B9DA3.toInt()); textSize = 12f
        }
        resultsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val scienceReady = PyBridge.scienceRuntimeAvailable(this)
        val optionalPackRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(0, 10, 0, 10)
        }
        optionalPackRow.addView(TextView(this).apply {
            text = getStringIfKorean(
                if (scienceReady) "선택 과학 패키지: 설치됨" else "선택 과학 패키지: 없음",
                if (scienceReady) "Optional science pack: installed" else "Optional science pack: missing",
            )
            setTextColor(if (scienceReady) 0xFF57965C.toInt() else 0xFF9B9DA3.toInt())
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        if (!scienceReady) {
            optionalPackRow.addView(Button(this).apply {
                text = getStringIfKorean("설치 안내", "Get pack")
                setBackgroundColor(0xFF21262D.toInt())
                setTextColor(0xFF58A6FF.toInt())
                setOnClickListener {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SCIENCE_DOWNLOAD_URL)))
                    } catch (_: Exception) {
                        Toast.makeText(
                            this@PythonPackageManagerActivity,
                            getStringIfKorean("브라우저가 없습니다: $SCIENCE_DOWNLOAD_URL", "No browser: $SCIENCE_DOWNLOAD_URL"),
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            })
        }

        root.addView(title)
        root.addView(optionalPackRow)
        root.addView(searchField)
        root.addView(searchButton)
        root.addView(progressBar)
        root.addView(statusLabel)
        root.addView(resultsContainer)
        setContentView(root)

        smokeTest()
        searchPackages("")
    }

    /** adb 검증용: PyBridge → libpyexec → stdlib/ssl/sqlite 임포트 전구간 점검 */
    private fun smokeTest() {
        executor.execute {
            try {
                val r = PyBridge.run(
                    this,
                    "import sys, json, zlib, ssl, sqlite3; " +
                        "print('MS_SMOKE', sys.version.split()[0], ssl.OPENSSL_VERSION, sqlite3.sqlite_version)"
                )
                Log.i(TAG, "smoke ok=${r.ok()} out=${r.stdout.trim()} err=${r.stderr.take(400)}")
            } catch (e: Exception) {
                Log.e(TAG, "smoke failed", e)
            }
        }
    }

    private fun searchPackages(query: String) {
        resultsContainer.removeAllViews()
        progressBar.visibility = View.VISIBLE
        statusLabel.text = ""

        executor.execute {
            try {
                val results = fetchPackages(query)
                runOnUiThread {
                    progressBar.visibility = View.GONE
                    statusLabel.text = if (results.isEmpty()) getStringIfKorean("결과 없음", "No results") else ""
                    results.forEach { addPackageItem(it) }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    progressBar.visibility = View.GONE
                    Toast.makeText(this, getStringIfKorean("검색 실패: ${e.message}", "Search failed: ${e.message}"), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun fetchPackages(query: String): MutableList<PythonPackage> {
        val packages = mutableListOf<PythonPackage>()
        try {
            val conn = URL(INDEX_BASE).openConnection() as HttpURLConnection
            conn.connectTimeout = 10000
            conn.readTimeout = 30000
            if (conn.responseCode == 200) {
                val content = conn.inputStream.bufferedReader().readText()
                val pkgPattern = """href="([^"]+)"[^>]*>([^<]+)""".toRegex()
                pkgPattern.findAll(content).forEach { match ->
                    val url = match.groupValues[1]
                    val name = match.groupValues[2]
                    if (url.endsWith("/")) {
                        packages.add(PythonPackage(
                            name = name, version = "latest", url = url,
                            androidCompatible = isNativeWheel(name)
                        ))
                    }
                }
            }
        } catch (_: Exception) { /* PyPI 폴백으로 진행 */ }

        if (query.isNotBlank() && packages.none {
                it.name.equals(query.trim(), ignoreCase = true)
            }) {
            try {
                val conn = URL("https://pypi.org/pypi/${query.trim()}/json").openConnection()
                    as HttpURLConnection
                conn.connectTimeout = 10000
                if (conn.responseCode == 200) {
                    val info = JSONObject(conn.inputStream.bufferedReader().readText())
                        .getJSONObject("info")
                    packages.add(0, PythonPackage(
                        name = info.optString("name", query),
                        version = info.optString("version", "latest"),
                        url = "https://pypi.org/pypi/${query}/json",
                        androidCompatible = isNativeWheel(query.trim())
                    ))
                }
            } catch (_: Exception) { /* 무시 */ }
        }
        return packages.subList(0, minOf(100, packages.size))
    }

    /** simple index에서 Android 전용 wheel(platform tag) 존재 여부 → 네이티브 판별 */
    private fun isNativeWheel(pkg: String): Boolean {
        val key = pkg.lowercase()
        nativeCache[key]?.let { return it }
        var result = key in KNOWN_NATIVE
        try {
            val conn = URL(INDEX_BASE + key + "/").openConnection() as HttpURLConnection
            conn.connectTimeout = 8000
            conn.readTimeout = 15000
            if (conn.responseCode == 200) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                result = body.contains("android_28_arm64_v8a") || body.contains("abi3-android")
            }
        } catch (_: Exception) { /* 폴백 목록 유지 */ }
        nativeCache[key] = result
        return result
    }

    private fun addPackageItem(pkg: PythonPackage) {
        val item = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 8, 0, 8)
            setBackgroundColor(0xFF181A1F.toInt())
        }
        val name = TextView(this).apply {
            text = pkg.name; setTextColor(0xFFFFFFFF.toInt()); textSize = 14f
            setPadding(0, 0, 16, 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val compat = TextView(this).apply {
            text = if (pkg.androidCompatible) getStringIfKorean("[네이티브]", "[native]") else getStringIfKorean("[순수 파이썬]", "[pure]")
            setTextColor(if (pkg.androidCompatible) 0xFFFFA500.toInt() else 0xFF57965C.toInt())
            textSize = 11f
        }
        val installBtn = Button(this).apply {
            text = getStringIfKorean("설치", "Install")
            setBackgroundColor(0xFF3574F0.toInt()); setTextColor(0xFFFFFFFF.toInt())
            setOnClickListener { installPackage(pkg) }
        }
        item.addView(name); item.addView(compat); item.addView(installBtn)
        resultsContainer.addView(item)
    }

    private fun installPackage(pkg: PythonPackage) {
        statusLabel.text = getStringIfKorean("${pkg.name} 설치 중...", "Installing ${pkg.name}...")
        executor.execute {
            val native = isNativeWheel(pkg.name)
            if (native && !PyBridge.scienceRuntimeAvailable(this)) {
                runOnUiThread { showScienceGuide(pkg) }
                return@execute
            }
            try {
                val r = PyBridge.pip(this, "install", pkg.name)
                runOnUiThread {
                    if (r.ok()) {
                        statusLabel.text = getStringIfKorean("${pkg.name} 설치 완료", "Installed ${pkg.name}")
                        Toast.makeText(this, getStringIfKorean("${pkg.name} 설치 완료", "Installed ${pkg.name}"), Toast.LENGTH_SHORT).show()
                    } else {
                        showInstallFailed(pkg, r.stderr.ifBlank { r.stdout })
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { showInstallFailed(pkg, e.message ?: getStringIfKorean("알 수 없는 오류", "unknown error")) }
            }
        }
    }

    private fun showScienceGuide(pkg: PythonPackage) {
        statusLabel.text = ""
        AlertDialog.Builder(this)
            .setTitle(getStringIfKorean("${pkg.name}에 네이티브 라이브러리가 필요합니다", "${pkg.name} needs native libraries"))
            .setMessage(
                getStringIfKorean(
                    "이 패키지는 Android 네이티브 코드를 포함하고 있어 APK 자체에서 로드해야 합니다 (Android W^X 정책).\n\n" +
                        "선택 사항인 \"MobileStudio:Python\" APK를 설치하면 " +
                        "${pkg.name} 및 기타 과학 패키지(numpy, scipy, pandas, matplotlib, " +
                        "opencv, scikit-learn 등)를 즉시 사용할 수 있습니다. 순수 Python 패키지는 " +
                        "이 앱에서 pip로 계속 동작합니다.",
                    "This package ships Android native code, which must be loaded from the " +
                        "APK itself (Android W^X policy).\n\n" +
                        "Install the optional \"MobileStudio:Python\" APK to use " +
                        "${pkg.name} and other science packages (numpy, scipy, pandas, matplotlib, " +
                        "opencv, scikit-learn, ...) instantly. Pure-Python packages keep working " +
                        "via pip in this app."
                )
            )
            .setPositiveButton(getStringIfKorean("다운로드", "Download")) { _, _ ->
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SCIENCE_DOWNLOAD_URL)))
                } catch (e: Exception) {
                    Toast.makeText(this, getStringIfKorean("브라우저가 없습니다: $SCIENCE_DOWNLOAD_URL", "No browser: $SCIENCE_DOWNLOAD_URL"), Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton(getStringIfKorean("취소", "Cancel"), null)
            .show()
    }

    private fun showInstallFailed(pkg: PythonPackage, stderr: String) {
        statusLabel.text = ""
        val detail = stderr.take(600).ifBlank { getStringIfKorean("출력 없음", "no output") }
        AlertDialog.Builder(this)
            .setTitle(getStringIfKorean("설치 실패: ${pkg.name}", "Install failed: ${pkg.name}"))
            .setMessage(
                "$detail\n\n" +
                    if (isNativeWheel(pkg.name) && !PyBridge.scienceRuntimeAvailable(this))
                        getStringIfKorean(
                            "참고: 네이티브 패키지로 보입니다 — \"MobileStudio:Python\" " +
                                "APK에 사전 빌드된 Android wheel이 포함되어 있습니다.",
                            "Tip: this looks like a native package — the \"MobileStudio:Python\" " +
                                "APK bundles prebuilt Android wheels."
                        )
                    else ""
            )
            .setPositiveButton(getStringIfKorean("OK", "OK"), null)
            .setNeutralButton(getStringIfKorean("Python APK 받기", "Get Python APK")) { _, _ ->
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SCIENCE_DOWNLOAD_URL)))
                } catch (_: Exception) { }
            }
            .show()
    }
}

data class PythonPackage(
    val name: String,
    val version: String,
    val url: String,
    val androidCompatible: Boolean
)
