package com.aide.mobilestudio.ai.opencode.tool

import com.aide.mobilestudio.BuildToolchain
import com.aide.mobilestudio.BuildToolsConfig
import com.aide.mobilestudio.ShellRunner
import com.aide.mobilestudio.python.PyBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * Project bootstrap tools — the agent asked for these explicitly: without
 * them a fresh directory has no `gradlew`, so [GradleBuildTool] can only
 * fail with "wrapper not found".
 *
 *  - [InitAndroidProjectTool] scaffolds a minimal, buildable Android app
 *    (settings/build gradle scripts, manifest, MainActivity, resources)
 *    using the template defaults from Build Tools settings.
 *  - [GradleWrapperTool] generates the wrapper (gradlew, gradlew.bat,
 *    gradle-wrapper.properties, gradle-wrapper.jar) by running the installed
 *    Gradle distribution's `wrapper` task — the canonical, version-exact way.
 */
class InitAndroidProjectTool : OcTool {
    override val name = "project_init_android"

    override fun description(ctx: ToolContext): String =
        "Scaffolds a minimal buildable Android app project in the current directory: " +
            "settings.gradle(.kts), root/app build files, AndroidManifest, MainActivity " +
            "(Kotlin, single Activity + TextView), res/values, gradle.properties. " +
            "Uses the installed SDK/template defaults (minSdk/targetSdk/compileSdk). " +
            "Run this in an EMPTY directory before gradle_wrapper."

    override fun parameters(): JSONObject = JSONObject().apply {
        put("type", "object")
        put("properties", JSONObject().apply {
            put("appName", JSONObject().put("type", "string").put(
                "description", "Human app name. Defaults to 'My Application'.",
            ))
            put("packageName", JSONObject().put("type", "string").put(
                "description",
                "Application ID / namespace. Defaults to 'com.example.<derived from appName>'.",
            ))
            put("kts", JSONObject().put("type", "boolean").put(
                "description", "Use Kotlin DSL (.kts) scripts. Defaults to true.",
            ))
        })
    }

    override fun riskHint(args: JSONObject, ctx: ToolContext): RiskHint = RiskHint.MODIFY

    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolResult {
        val root = ctx.worktree
        if (!root.isDirectory) {
            return ToolResult("Error: workspace directory does not exist: ${root.absolutePath}", isError = true)
        }
        // Guard against stomping an existing project.
        val existing = listOf("build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts")
            .firstOrNull { File(root, it).isFile }
        if (existing != null) {
            return ToolResult(
                "Error: this directory already looks like a Gradle project ($existing). " +
                    "Refusing to overwrite — write files individually instead.",
                isError = true,
            )
        }

        val appName = args.optString("appName", "My Application").trim().ifEmpty { "My Application" }
        val pkg = args.optString("packageName", "").trim().ifEmpty {
            "com.example." + appName.lowercase()
                .replace(Regex("[^a-z0-9]+"), "")
                .take(24)
                .ifEmpty { "myapp" }
        }
        val useKts = if (args.has("kts")) args.optBoolean("kts") else true
        val ext = if (useKts) "gradle.kts" else "gradle"
        val minSdk = BuildToolsConfig.templateMinSdk(ctx.androidContext)
        val targetSdk = BuildToolsConfig.templateTargetSdk(ctx.androidContext)
        val compileSdk = BuildToolsConfig.templateCompileSdk(ctx.androidContext)
        val safePkg = pkg.filter { it.isLetterOrDigit() || it == '.' }
        if (safePkg.isBlank() || safePkg.startsWith(".") || safePkg.endsWith(".")) {
            return ToolResult("Error: invalid packageName '$pkg'", isError = true)
        }
        val activityPackageDir = File(root, "app/src/main/java/${safePkg.replace('.', '/')}")
        activityPackageDir.mkdirs()
        val resValues = File(root, "app/src/main/res/values").apply { mkdirs() }

        val wrote = mutableListOf<String>()
        fun write(rel: String, content: String) {
            val f = File(root, rel)
            f.parentFile?.mkdirs()
            f.writeText(content.trimIndent() + "\n")
            wrote.add(rel)
        }

        if (useKts) {
            write("settings.$ext", """
                pluginManagement {
                    repositories {
                        google()
                        mavenCentral()
                        gradlePluginPortal()
                    }
                }
                dependencyResolutionManagement {
                    repositories {
                        google()
                        mavenCentral()
                    }
                }
                rootProject.name = "${appName.replace("\"", "\\\"")}"
                include(":app")
            """)
            write("build.$ext", """
                plugins {
                    id("com.android.application") version "8.5.2" apply false
                    id("org.jetbrains.kotlin.android") version "1.9.24" apply false
                }
            """)
            write("app/build.$ext", """
                plugins {
                    id("com.android.application")
                    id("org.jetbrains.kotlin.android")
                }

                android {
                    namespace = "$safePkg"
                    compileSdk = $compileSdk

                    defaultConfig {
                        applicationId = "$safePkg"
                        minSdk = $minSdk
                        targetSdk = $targetSdk
                        versionCode = 1
                        versionName = "1.0"
                    }

                    buildTypes {
                        release {
                            isMinifyEnabled = false
                        }
                    }

                    compileOptions {
                        sourceCompatibility = JavaVersion.VERSION_17
                        targetCompatibility = JavaVersion.VERSION_17
                    }
                    kotlinOptions {
                        jvmTarget = "17"
                    }
                }

                dependencies {
                    implementation("androidx.core:core-ktx:1.13.1")
                    implementation("androidx.appcompat:appcompat:1.7.0")
                }
            """)
        } else {
            write("settings.$ext", """
                pluginManagement {
                    repositories {
                        google()
                        mavenCentral()
                        gradlePluginPortal()
                    }
                }
                dependencyResolutionManagement {
                    repositories {
                        google()
                        mavenCentral()
                    }
                }
                rootProject.name = "${appName.replace("\"", "\\\"")}"
                include ':app'
            """)
            write("build.$ext", """
                plugins {
                    id 'com.android.application' version '8.5.2' apply false
                    id 'org.jetbrains.kotlin.android' version '1.9.24' apply false
                }
            """)
            write("app/build.$ext", """
                plugins {
                    id 'com.android.application'
                    id 'org.jetbrains.kotlin.android'
                }

                android {
                    namespace '$safePkg'
                    compileSdk $compileSdk

                    defaultConfig {
                        applicationId "$safePkg"
                        minSdk $minSdk
                        targetSdk $targetSdk
                        versionCode 1
                        versionName "1.0"
                    }

                    buildTypes {
                        release {
                            minifyEnabled false
                        }
                    }

                    compileOptions {
                        sourceCompatibility JavaVersion.VERSION_17
                        targetCompatibility JavaVersion.VERSION_17
                    }
                    kotlinOptions {
                        jvmTarget = '17'
                    }
                }

                dependencies {
                    implementation 'androidx.core:core-ktx:1.13.1'
                    implementation 'androidx.appcompat:appcompat:1.7.0'
                }
            """)
        }

        write(
            "app/src/main/AndroidManifest.xml",
            """
                <?xml version="1.0" encoding="utf-8"?>
                <manifest xmlns:android="http://schemas.android.com/apk/res/android">

                    <application
                        android:allowBackup="true"
                        android:label="@string/app_name"
                        android:theme="@style/Theme.App">
                        <activity
                            android:name=".MainActivity"
                            android:exported="true">
                            <intent-filter>
                                <action android:name="android.intent.action.MAIN" />
                                <category android:name="android.intent.category.LAUNCHER" />
                            </intent-filter>
                        </activity>
                    </application>

                </manifest>
            """,
        )
        write(
            "app/src/main/java/${safePkg.replace('.', '/')}/MainActivity.kt",
            """
                package $safePkg

                import android.os.Bundle
                import android.widget.TextView
                import androidx.appcompat.app.AppCompatActivity

                class MainActivity : AppCompatActivity() {
                    override fun onCreate(savedInstanceState: Bundle?) {
                        super.onCreate(savedInstanceState)
                        val text = TextView(this)
                        text.text = getString(R.string.hello)
                        text.textSize = 20f
                        setContentView(text)
                    }
                }
            """,
        )
        write(
            "app/src/main/res/values/strings.xml",
            """
                <resources>
                    <string name="app_name">${appName.replace("&", "&amp;").replace("<", "&lt;")}</string>
                    <string name="hello">Hello, ${appName.replace("&", "&amp;").replace("<", "&lt;")}!</string>
                </resources>
            """,
        )
        write(
            "app/src/main/res/values/themes.xml",
            """
                <resources>
                    <style name="Theme.App" parent="Theme.AppCompat.Light.DarkActionBar" />
                </resources>
            """,
        )
        write(
            "gradle.properties",
            """
                org.gradle.jvmargs=-Xmx1024m
                android.useAndroidX=true
                android.nonTransitiveRClass=true
            """,
        )
        // Theme parent needs AppCompat for Theme.AppCompat.Light.DarkActionBar.
        if (true) {
            // (dependency already added above)
        }

        return ToolResult(
            "Android project scaffolded:\n" + wrote.joinToString("\n") { "  + $it" } +
                "\n\nminSdk=$minSdk targetSdk=$targetSdk compileSdk=$compileSdk package=$safePkg" +
                "\nNext: run gradle_wrapper to generate gradlew, then gradle_build assembleDebug.",
        )
    }
}

class PythonRunTool : OcTool {
    override val name = "python_run"

    override fun description(ctx: ToolContext): String =
        "Runs a Python script (or inline code) with the bundled CPython 3.13 and streams the output. " +
            "Pure-Python packages installed via pip_install are importable. Prefer a script file for " +
            "multi-line programs; use code for quick checks like `print(1+1)`."

    override fun parameters(): JSONObject = JSONObject().apply {
        put("type", "object")
        put("properties", JSONObject().apply {
            put("script", JSONObject().put("type", "string").put(
                "description", "Path to a .py file (absolute or relative to the project).",
            ))
            put("code", JSONObject().put("type", "string").put(
                "description", "Inline Python code — used when `script` is not given.",
            ))
            put("args", JSONObject().put("type", "string").put(
                "description", "Space-separated argv passed to the script.",
            ))
        })
    }

    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolResult {
        // PyBridge statics are called directly below
        val script = args.optString("script", "").trim()
        val code = args.optString("code", "").trim()
        val extraArgs = args.optString("args", "").split(" ").filter { it.isNotBlank() }

        val argv: List<String> = when {
            script.isNotEmpty() -> {
                val f = File(script).let { candidate ->
                    if (candidate.isAbsolute) candidate else File(ctx.worktree, candidate.path)
                }
                if (!f.isFile) return ToolResult("Error: script not found: ${f.absolutePath}", isError = true)
                listOf(f.absolutePath) + extraArgs
            }
            code.isNotEmpty() -> listOf("-c", code) + extraArgs
            else -> return ToolResult("Error: provide `script` or `code`", isError = true)
        }

        // PyBridge runs a real interpreter; it must not hold the UI thread.
        val result = withContext(Dispatchers.IO) {
            runCatching { PyBridge.exec(ctx.androidContext, *argv.toTypedArray()) }
        }.getOrElse { return ToolResult("python failed: ${it.message}", isError = true) }

        val out = buildString {
            if (result.stdout.isNotBlank()) append(result.stdout)
            if (result.stderr.isNotBlank()) {
                if (isNotEmpty()) append("\n")
                append("[stderr]\n").append(result.stderr)
            }
        }.ifBlank { "(no output)" }
        return ToolResult(
            "$out\n[exit ${result.exitCode}]",
            isError = result.exitCode != 0,
        )
    }
}

class PipInstallTool : OcTool {
    override val name = "pip_install"

    override fun description(ctx: ToolContext): String =
        "Installs Python packages with the bundled pip (wheel installs into the app's site-packages). " +
            "Pure-Python wheels install directly; a package needing native binaries that this build does " +
            "not bundle reports the MobileStudio:Python APK instead of failing cryptically. " +
            "Pass package names (requests rich) or a local wheel path ending in .whl."

    override fun parameters(): JSONObject = JSONObject().apply {
        put("type", "object")
        put("properties", JSONObject().apply {
            put("packages", JSONObject().put("type", "string").put(
                "description", "Space-separated package names, name==version specifiers, or .whl paths.",
            ))
            put("uninstall", JSONObject().put("type", "boolean").put(
                "description", "true → uninstall the given packages instead.",
            ))
        })
    }

    override fun riskHint(args: JSONObject, ctx: ToolContext): RiskHint = RiskHint.MODIFY

    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolResult {
        // PyBridge statics are called directly below
        val packages = args.optString("packages", "").trim()
        if (packages.isEmpty()) return ToolResult("Error: packages is empty", isError = true)
        val uninstall = args.optBoolean("uninstall", false)

        // Local wheel paths must be absolute for pip.
        val argv = mutableListOf<String>()
        argv.addAll(if (uninstall) listOf("uninstall", "-y") else listOf("install"))
        for (p in packages.split(" ").filter { it.isNotBlank() }) {
            if (p.endsWith(".whl")) {
                val f = File(p).let { candidate ->
                    if (candidate.isAbsolute) candidate else File(ctx.worktree, candidate.path)
                }
                if (!f.isFile) return ToolResult("Error: wheel not found: ${f.absolutePath}", isError = true)
                argv.add(f.absolutePath)
            } else {
                argv.add(p)
            }
        }

        val result = runCatching { PyBridge.pip(ctx.androidContext, *argv.toTypedArray()) }
            .getOrElse { return ToolResult("pip failed: ${it.message}", isError = true) }

        val out = buildString {
            if (result.stdout.isNotBlank()) append(result.stdout)
            if (result.stderr.isNotBlank()) {
                if (isNotEmpty()) append("\n")
                append(result.stderr)
            }
        }.ifBlank { "(no output)" }

        // Native-heavy packages install into filesDir site-packages where
        // their .so files cannot dlopen (W^X) — verify the import and steer
        // the user to the MobileStudio:Python APK when it fails.
        var guidance = ""
        val nativeTried = packages.split(" ").firstOrNull {
            NATIVE_PY_PACKAGES.any { n -> it.lowercase().contains(n) }
        }
        if (!uninstall && nativeTried != null) {
            val probe = withContext(Dispatchers.IO) {
                runCatching {
                    PyBridge.exec(ctx.androidContext, "-c", "import ${nativeTried.substringBefore("==").substringBefore(">=")}")
                }.getOrNull()
            }
            if (probe == null || !probe.ok()) {
                guidance = "\n\n⚠ '$nativeTried' needs native binaries that the editor APK cannot load from app storage.\n" +
                    "Install the MobileStudio:Python APK (full native runtime) — pip packages that are " +
                    "pure Python work without it."
            }
        }

        return ToolResult(
            "$out$guidance\n[exit ${result.exitCode}]",
            isError = result.exitCode != 0,
        )
    }

    private companion object {
        /** Packages whose wheels embed native .so files (W^X-blocked in filesDir). */
        val NATIVE_PY_PACKAGES = setOf(
            "numpy", "scipy", "pandas", "matplotlib", "opencv", "scikit",
            "torch", "tensorflow", "pillow", "lxml", "pycrypto", "cryptography",
            "regex", "pydantic-core", "greenlet", "psycopg", "mysqlclient",
        )
    }
}

class GradleWrapperTool : OcTool {
    override val name = "gradle_wrapper"

    override fun description(ctx: ToolContext): String =
        "Generates the Gradle wrapper for the project in the current directory by running the installed " +
            "distribution's `gradle wrapper` task: creates gradlew, gradlew.bat, gradle/wrapper/gradle-wrapper.jar " +
            "and gradle-wrapper.properties pinned to the installed Gradle version. After this, gradle_build " +
            "uses ./gradlew exactly like a CI machine."

    override fun parameters(): JSONObject = JSONObject().apply {
        put("type", "object")
        put("properties", JSONObject().apply {
            put("timeout", JSONObject().put("type", "integer").put(
                "description", "Timeout in milliseconds. Defaults to ${DEFAULT_WRAPPER_TIMEOUT_MS}.",
            ))
        })
    }

    override fun riskHint(args: JSONObject, ctx: ToolContext): RiskHint = RiskHint.BUILD

    override suspend fun execute(args: JSONObject, ctx: ToolContext): ToolResult {
        val cwd = ctx.worktree
        if (!cwd.isDirectory) {
            return ToolResult("Error: workspace directory does not exist: ${cwd.absolutePath}", isError = true)
        }
        if (File(cwd, "gradlew").isFile) {
            return ToolResult("gradlew already exists — wrapper generation skipped.")
        }
        val gradleHome = BuildToolchain.gradleHome(ctx.androidContext)
        val gradleBin = File(gradleHome, "bin/gradle")
        if (!gradleBin.isFile) {
            return ToolResult(
                "Error: no Gradle distribution installed. Install it via Build Tools → Gradle first.",
                isError = true,
            )
        }
        val version = gradleHome.name.removePrefix("gradle-")
        val timeout = args.optLong("timeout", DEFAULT_WRAPPER_TIMEOUT_MS).coerceIn(10_000L, 600_000L)
        val lines = mutableListOf<String>()
        // Wrapper generation shells out to Gradle; keep the UI thread free.
        val result = withContext(Dispatchers.IO) {
            ShellRunner.runSh(
                ctx.androidContext,
                "'${gradleBin.absolutePath}' wrapper --gradle-version $version",
                cwd,
                shellEnv(ctx, cwd),
                timeout,
            ) { line ->
                lines.add(line)
                ctx.onOutputLine?.invoke(line)
            }
        }
        val exit = result?.exitCode ?: -1

        if (exit != 0) {
            return ToolResult(
                "wrapper failed (exit $exit)\n" + lines.takeLast(20).joinToString("\n"),
                isError = true,
            )
        }
        // Verify the expected artifacts really landed.
        val artifacts = listOf(
            "gradlew", "gradlew.bat",
            "gradle/wrapper/gradle-wrapper.jar",
            "gradle/wrapper/gradle-wrapper.properties",
        )
        val missing = artifacts.filter { !File(cwd, it).isFile }
        if (missing.isNotEmpty()) {
            return ToolResult(
                "wrapper task succeeded but artifacts missing: ${missing.joinToString(", ")}\n" +
                    lines.takeLast(10).joinToString("\n"),
                isError = true,
            )
        }
        // Make gradlew executable — some filesystems drop the bit on copy.
        File(cwd, "gradlew").setExecutable(true, false)
        return ToolResult(
            "Gradle wrapper generated (Gradle $version):\n" +
                artifacts.joinToString("\n") { "  + $it" } +
                "\nNext: gradle_build assembleDebug",
        )
    }

    private companion object {
        const val DEFAULT_WRAPPER_TIMEOUT_MS = 120_000L
    }
}
