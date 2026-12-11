package com.aide.mobilestudio

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat

class BuildToolsSettingsActivity : AppCompatActivity() {

    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, BuildToolsSettingsActivity::class.java))
        }
    }

    private lateinit var container: LinearLayout
    private val pendingRunnables = mutableListOf<() -> Unit>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildLayout())
        render()
    }

    override fun onPause() {
        super.onPause()
        pendingRunnables.forEach { it() }
        pendingRunnables.clear()
    }

    private fun buildLayout(): View {
        return ScrollView(this).apply {
            setBackgroundColor(StudioUi.color(StudioUi.InputBg))
            container = LinearLayout(this@BuildToolsSettingsActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(20), dp(20), dp(20))
            }
            addView(container)
        }
    }

    private fun render() {
        container.removeAllViews()

        header(getStringIfKorean("빌드 옵션", "Build Options"))
        subtitle(getStringIfKorean("빌드, 컴파일러, 서명, 분석 설정을 모두 사용자 지정합니다.", "Customize all build, compiler, signing, and analysis settings."))

        // ── Gradle ─────────────────────────────────────────────────────
        section("GRADLE")
        numberRow(getStringIfKorean("Gradle 힙 (MB)", "Gradle Heap (MB)"), BuildToolsConfig.gradleHeapMb(this), 512..4096) {
            BuildToolsConfig.setGradleHeapMb(this, it)
        }
        numberRow(getStringIfKorean("메타스페이스 크기 (MB)", "Metaspace Size (MB)"), BuildToolsConfig.gradleMetaspaceMb(this), 128..1024) {
            BuildToolsConfig.setGradleMetaspaceMb(this, it)
        }
        numberRow(getStringIfKorean("최대 워커 수", "Max Workers"), BuildToolsConfig.maxWorkers(this), 1..8) {
            BuildToolsConfig.setMaxWorkers(this, it)
        }
        toggleRow(getStringIfKorean("병렬 빌드", "Parallel builds"), BuildToolsConfig.parallel(this)) {
            BuildToolsConfig.setParallel(this, it)
        }
        toggleRow(getStringIfKorean("빌드 캐시", "Build cache"), BuildToolsConfig.buildCache(this)) {
            BuildToolsConfig.setBuildCache(this, it)
        }
        toggleRow(getStringIfKorean("Gradle 데몬", "Gradle daemon"), BuildToolsConfig.daemon(this)) {
            BuildToolsConfig.setDaemon(this, it)
        }
        clickableInfoRow(getStringIfKorean("Gradle 데몬 상태", "Gradle daemon status"), gradleDaemonStatusLine()) {
            AlertDialog.Builder(this)
                .setTitle(getStringIfKorean("Gradle 데몬", "Gradle daemon"))
                .setMessage(getStringIfKorean(
                    "데몬: ${BuildToolsConfig.daemon(this)}\n실행 중인 프로세스 PID: $gradleDaemonPidCache",
                    "Daemon: ${BuildToolsConfig.daemon(this)}\nRunning process PID: $gradleDaemonPidCache",
                ))
                .setPositiveButton(getStringIfKorean("확인", "OK"), null)
                .show()
        }
        button(getStringIfKorean("Gradle 데몬 중지", "Stop Gradle Daemon")) {
            stopGradleDaemonProcesses()
            Toast.makeText(this, getStringIfKorean("Gradle 데몬 중지를 요청했습니다", "Gradle daemon stop requested"), Toast.LENGTH_SHORT).show()
        }
        toggleRow(getStringIfKorean("VFS 감시", "VFS watch"), BuildToolsConfig.vfsWatch(this)) {
            BuildToolsConfig.setVfsWatch(this, it)
        }
        dropdownRow(getStringIfKorean("콘솔 모드", "Console mode"), listOf("plain", "auto", "rich"), BuildToolsConfig.console(this)) {
            BuildToolsConfig.setConsole(this, it)
        }
        dropdownRow(getStringIfKorean("가비지 컬렉터", "Garbage Collector"), listOf("UseSerialGC", "UseG1GC", "UseZGC", "UseShenandoahGC"), BuildToolsConfig.gc(this)) {
            BuildToolsConfig.setGc(this, it)
        }
        toggleRow(getStringIfKorean("OOM 시 힙 덤프", "Heap dump on OOM"), BuildToolsConfig.heapDump(this)) {
            BuildToolsConfig.setHeapDump(this, it)
        }
        textRow(getStringIfKorean("사용자 지정 Gradle JVM args", "Custom Gradle JVM args"), BuildToolsConfig.customGradleJvmArgs(this),
            getStringIfKorean("예: -Xss512k -XX:ReservedCodeCacheSize=256m", "e.g. -Xss512k -XX:ReservedCodeCacheSize=256m")) {
            BuildToolsConfig.setCustomGradleJvmArgs(this, it)
        }
        button(getStringIfKorean("Gradle을 기본값으로 초기화", "Reset Gradle to Defaults")) { BuildToolsConfig.resetGradleDefaults(this); render() }

        gap()

        // ── Kotlin Daemon ──────────────────────────────────────────────
        section(getStringIfKorean("KOTLIN 데몬", "KOTLIN DAEMON"))
        numberRow(getStringIfKorean("Kotlin 데몬 힙 (MB)", "Kotlin Daemon Heap (MB)"), BuildToolsConfig.kotlinHeapMb(this), 256..4096) {
            BuildToolsConfig.setKotlinHeapMb(this, it)
        }
        numberRow(getStringIfKorean("Kotlin 메타스페이스 (MB)", "Kotlin Metaspace (MB)"), BuildToolsConfig.kotlinMetaspaceMb(this), 64..1024) {
            BuildToolsConfig.setKotlinMetaspaceMb(this, it)
        }
        toggleRow(getStringIfKorean("Kotlin 데몬", "Kotlin daemon"), BuildToolsConfig.kotlinDaemonEnabled(this)) {
            BuildToolsConfig.setKotlinDaemonEnabled(this, it)
        }
        textRow(getStringIfKorean("사용자 지정 Kotlin 데몬 jvmargs", "Custom Kotlin daemon jvmargs"), BuildToolsConfig.kotlinDaemonJvmArgs(this),
            getStringIfKorean("예: -Xmx1024m (빈 값 = 메모리 정책 기본값)", "e.g. -Xmx1024m (blank = memory policy defaults)")) {
            BuildToolsConfig.setKotlinDaemonJvmArgs(this, it)
        }
        toggleRow(getStringIfKorean("Kotlin 증분 컴파일", "Kotlin incremental"), BuildToolsConfig.kotlinIncremental(this)) {
            BuildToolsConfig.setKotlinIncremental(this, it)
        }

        gap()

        // ── Java/Kotlin Compiler ───────────────────────────────────────
        section(getStringIfKorean("JAVA / KOTLIN 컴파일러", "JAVA / KOTLIN COMPILER"))
        dropdownRow("Java sourceCompatibility", listOf("8", "9", "10", "11", "12", "13", "14", "15", "16", "17"), BuildToolsConfig.javaSourceCompat(this)) {
            BuildToolsConfig.setJavaSourceCompat(this, it)
        }
        dropdownRow("Java targetCompatibility", listOf("8", "9", "10", "11", "12", "13", "14", "15", "16", "17"), BuildToolsConfig.javaTargetCompat(this)) {
            BuildToolsConfig.setJavaTargetCompat(this, it)
        }
        dropdownRow("Kotlin jvmTarget", listOf("1.8", "9", "10", "11", "12", "13", "14", "15", "16", "17"), BuildToolsConfig.kotlinJvmTarget(this)) {
            BuildToolsConfig.setKotlinJvmTarget(this, it)
        }
        dropdownRow("Kotlin apiVersion", listOf("1.3", "1.4", "1.5", "1.6", "1.7", "1.8", "1.9", "2.0"), BuildToolsConfig.kotlinApiVersion(this)) {
            BuildToolsConfig.setKotlinApiVersion(this, it)
        }
        dropdownRow("Kotlin languageVersion", listOf("1.3", "1.4", "1.5", "1.6", "1.7", "1.8", "1.9", "2.0"), BuildToolsConfig.kotlinLanguageVersion(this)) {
            BuildToolsConfig.setKotlinLanguageVersion(this, it)
        }
        numberRow(getStringIfKorean("Kotlin 컴파일러 힙 (MB)", "Kotlin compiler heap (MB)"), BuildToolsConfig.kotlinCompilerHeapMb(this), 128..2048) {
            BuildToolsConfig.setKotlinCompilerHeapMb(this, it)
        }
        button(getStringIfKorean("컴파일러를 기본값으로 초기화", "Reset Compiler to Defaults")) { BuildToolsConfig.resetCompilerDefaults(this); render() }

        gap()

        // ── Clang / NDK ───────────────────────────────────────────────
        section("CLANG / NDK")
        dropdownRow(getStringIfKorean("최적화 수준", "Optimization level"), listOf("-O0", "-O1", "-O2", "-O3", "-Os", "-Oz"), BuildToolsConfig.optimization(this)) {
            BuildToolsConfig.setOptimization(this, it)
        }
        numberRow(getStringIfKorean("대상 API 레벨", "Target API level"), BuildToolsConfig.targetApi(this), 21..35) {
            BuildToolsConfig.setTargetApi(this, it)
        }
        toggleRow(getStringIfKorean("디버그 심볼 (-g)", "Debug symbols (-g)"), BuildToolsConfig.debugSymbols(this)) {
            BuildToolsConfig.setDebugSymbols(this, it)
        }
        toggleRow("-fPIC", BuildToolsConfig.fpic(this)) {
            BuildToolsConfig.setFpic(this, it)
        }
        toggleRow("-fPIE", BuildToolsConfig.fpie(this)) {
            BuildToolsConfig.setFpie(this, it)
        }
        toggleRow("-Wall", BuildToolsConfig.wall(this)) {
            BuildToolsConfig.setWall(this, it)
        }
        toggleRow("-Werror", BuildToolsConfig.werror(this)) {
            BuildToolsConfig.setWerror(this, it)
        }
        toggleRow(getStringIfKorean("심볼 스트립", "Strip symbols"), BuildToolsConfig.strip(this)) {
            BuildToolsConfig.setStrip(this, it)
        }
        dropdownRow(getStringIfKorean("C++ 표준", "C++ standard"), listOf("", "c++14", "c++17", "c++20", "c++23"), BuildToolsConfig.cppStandard(this)) {
            BuildToolsConfig.setCppStandard(this, it)
        }
        dropdownRow(getStringIfKorean("CMake 빌드 타입", "CMake build type"), listOf("Debug", "Release", "RelWithDebInfo", "MinSizeRel"), BuildToolsConfig.cmakeBuildType(this)) {
            BuildToolsConfig.setCmakeBuildType(this, it)
        }
        textRow(getStringIfKorean("CMake 제너레이터", "CMake generator"), BuildToolsConfig.cmakeGenerator(this),
            getStringIfKorean("예: Ninja, Unix Makefiles (빈 값 = 기본값)", "e.g. Ninja, Unix Makefiles (blank = default)")) {
            BuildToolsConfig.setCmakeGenerator(this, it)
        }
        dropdownRow("NDK STL", listOf("c++_shared", "c++_static", "none"), BuildToolsConfig.ndkStl(this)) {
            BuildToolsConfig.setNdkStl(this, it)
        }
        textRow(getStringIfKorean("ABI 필터", "ABI filters"), BuildToolsConfig.ndkAbiFilters(this),
            getStringIfKorean("예: arm64-v8a, armeabi-v7a, x86_64", "e.g. arm64-v8a, armeabi-v7a, x86_64")) {
            BuildToolsConfig.setNdkAbiFilters(this, it)
        }
        textRow(getStringIfKorean("사용자 지정 CFLAGS", "Custom CFLAGS"), BuildToolsConfig.customCflags(this),
            getStringIfKorean("예: -DANDROID -D__ANDROID_API__=29", "e.g. -DANDROID -D__ANDROID_API__=29")) {
            BuildToolsConfig.setCustomCflags(this, it)
        }
        textRow(getStringIfKorean("사용자 지정 LDFLAGS", "Custom LDFLAGS"), BuildToolsConfig.customLdflags(this),
            getStringIfKorean("예: -lm -lz", "e.g. -lm -lz")) {
            BuildToolsConfig.setCustomLdflags(this, it)
        }
        textRow(getStringIfKorean("링커", "Linker"), BuildToolsConfig.linker(this),
            getStringIfKorean("예: lld, ld.lld (빈 값 = 기본값)", "e.g. lld, ld.lld (blank = default)")) {
            BuildToolsConfig.setLinker(this, it)
        }
        button(getStringIfKorean("Clang을 기본값으로 초기화", "Reset Clang to Defaults")) { BuildToolsConfig.resetClangDefaults(this); render() }

        gap()

        // ── APK Signing ───────────────────────────────────────────────
        section(getStringIfKorean("APK 서명", "APK SIGNING"))
        textRow(getStringIfKorean("키 별칭", "Key alias"), BuildToolsConfig.signingKeyAlias(this), "androiddebugkey") {
            BuildToolsConfig.setSigningKeyAlias(this, it)
        }
        textRow(getStringIfKorean("스토어 비밀번호", "Store password"), BuildToolsConfig.signingStorePassword(this), "android") {
            BuildToolsConfig.setSigningStorePassword(this, it)
        }
        textRow(getStringIfKorean("키 비밀번호", "Key password"), BuildToolsConfig.signingKeyPassword(this), "android") {
            BuildToolsConfig.setSigningKeyPassword(this, it)
        }
        dropdownRow(getStringIfKorean("키 알고리즘", "Key algorithm"), listOf("RSA", "DSA", "EC"), BuildToolsConfig.signingAlgorithm(this)) {
            BuildToolsConfig.setSigningAlgorithm(this, it)
        }
        dropdownRow(getStringIfKorean("키 크기", "Key size"), listOf("1024", "2048", "3072", "4096"), BuildToolsConfig.signingKeySize(this).toString()) {
            BuildToolsConfig.setSigningKeySize(this, it.toIntOrNull() ?: 2048)
        }
        numberRow(getStringIfKorean("유효 기간 (일)", "Validity (days)"), BuildToolsConfig.signingValidityDays(this), 365..36500) {
            BuildToolsConfig.setSigningValidityDays(this, it)
        }
        textRow(getStringIfKorean("고유 이름 (DN)", "Distinguished Name"), BuildToolsConfig.signingDn(this),
            "CN=..., O=..., C=...") {
            BuildToolsConfig.setSigningDn(this, it)
        }
        button(getStringIfKorean("서명을 기본값으로 초기화", "Reset Signing to Defaults")) { BuildToolsConfig.resetSigningDefaults(this); render() }

        gap()

        // ── Template Defaults ──────────────────────────────────────────
        section(getStringIfKorean("템플릿 기본값", "TEMPLATE DEFAULTS"))
        numberRow(getStringIfKorean("기본 minSdk", "Default minSdk"), BuildToolsConfig.templateMinSdk(this), 21..35) {
            BuildToolsConfig.setTemplateMinSdk(this, it)
        }
        numberRow(getStringIfKorean("기본 targetSdk", "Default targetSdk"), BuildToolsConfig.templateTargetSdk(this), 28..35) {
            BuildToolsConfig.setTemplateTargetSdk(this, it)
        }
        numberRow(getStringIfKorean("기본 compileSdk", "Default compileSdk"), BuildToolsConfig.templateCompileSdk(this), 28..35) {
            BuildToolsConfig.setTemplateCompileSdk(this, it)
        }
        textRow(getStringIfKorean("Kotlin 버전", "Kotlin version"), BuildToolsConfig.templateKotlinVersion(this), "2.0.0") {
            BuildToolsConfig.setTemplateKotlinVersion(this, it)
        }
        textRow(getStringIfKorean("AGP 버전", "AGP version"), BuildToolsConfig.templateAgpVersion(this), "9.3.0") {
            BuildToolsConfig.setTemplateAgpVersion(this, it)
        }
        toggleRow("Release minifyEnabled", BuildToolsConfig.templateReleaseMinify(this)) {
            BuildToolsConfig.setTemplateReleaseMinify(this, it)
        }
        toggleRow("Release shrinkResources", BuildToolsConfig.templateReleaseShrink(this)) {
            BuildToolsConfig.setTemplateReleaseShrink(this, it)
        }
        button(getStringIfKorean("템플릿을 기본값으로 초기화", "Reset Template to Defaults")) { BuildToolsConfig.resetTemplateDefaults(this); render() }

        gap()

        // ── JDK / JVM ─────────────────────────────────────────────────
        section("JDK / JVM")
        toggleRow(getStringIfKorean("--add-opens 플래그 추가", "Add --add-opens flags"), BuildToolsConfig.addOpens(this)) {
            BuildToolsConfig.setAddOpens(this, it)
        }
        textRow(getStringIfKorean("사용자 지정 JVM args", "Custom JVM args"), BuildToolsConfig.customJvmArgs(this),
            getStringIfKorean("Android JDK: -XX:-UseCompressedOops -Xint (MTE 안전)", "Android JDK: -XX:-UseCompressedOops -Xint (MTE safe)")) {
            BuildToolsConfig.setCustomJvmArgs(this, it)
        }
        textRow(getStringIfKorean("파일 인코딩", "File encoding"), BuildToolsConfig.fileEncoding(this), "UTF-8") {
            BuildToolsConfig.setFileEncoding(this, it)
        }
        textRow("user.country", BuildToolsConfig.userCountry(this), "US") {
            BuildToolsConfig.setUserCountry(this, it)
        }
        textRow("user.language", BuildToolsConfig.userLanguage(this), "en") {
            BuildToolsConfig.setUserLanguage(this, it)
        }
        textRow(getStringIfKorean("추가 LD_LIBRARY_PATH", "Extra LD_LIBRARY_PATH"), BuildToolsConfig.ldLibraryPathExtra(this),
            getStringIfKorean("추가할 경로 (콜론으로 구분)", "Colon-separated paths to append")) {
            BuildToolsConfig.setLdLibraryPathExtra(this, it)
        }
        button(getStringIfKorean("JDK를 기본값으로 초기화", "Reset JDK to Defaults")) { BuildToolsConfig.resetJdkDefaults(this); render() }

        gap()

        // ── Analysis Engine ────────────────────────────────────────────
        section(getStringIfKorean("분석 엔진", "ANALYSIS ENGINE"))
        numberRow(getStringIfKorean("데몬 힙 (MB)", "Daemon heap (MB)"), BuildToolsConfig.analysisDaemonHeapMb(this), 16..512) {
            BuildToolsConfig.setAnalysisDaemonHeapMb(this, it)
        }
        numberRowRow(getStringIfKorean("컴파일러 타임아웃 (ms)", "Compiler timeout (ms)"), BuildToolsConfig.analysisCompilerTimeoutMs(this).toInt(), 1000..120000) {
            BuildToolsConfig.setAnalysisCompilerTimeoutMs(this, it.toLong())
        }
        numberRowRow(getStringIfKorean("디바운스 (ms)", "Debounce (ms)"), BuildToolsConfig.analysisDebounceMs(this).toInt(), 100..5000) {
            BuildToolsConfig.setAnalysisDebounceMs(this, it.toLong())
        }
        numberRowRow(getStringIfKorean("캐시 TTL (ms)", "Cache TTL (ms)"), BuildToolsConfig.analysisCacheTtlMs(this).toInt(), 5000..300000) {
            BuildToolsConfig.setAnalysisCacheTtlMs(this, it.toLong())
        }
        numberRow(getStringIfKorean("캐시 최대 항목 수", "Cache max entries"), BuildToolsConfig.analysisCacheMaxEntries(this), 10..2000) {
            BuildToolsConfig.setAnalysisCacheMaxEntries(this, it)
        }
        numberRowRow(getStringIfKorean("Clang 타임아웃 (ms)", "Clang timeout (ms)"), BuildToolsConfig.clangTimeoutMs(this).toInt(), 1000..60000) {
            BuildToolsConfig.setClangTimeoutMs(this, it.toLong())
        }
        numberRowRow(getStringIfKorean("Clangd 타임아웃 (ms)", "Clangd timeout (ms)"), BuildToolsConfig.clangdTimeoutMs(this).toInt(), 1000..30000) {
            BuildToolsConfig.setClangdTimeoutMs(this, it.toLong())
        }
        button(getStringIfKorean("분석 설정을 기본값으로 초기화", "Reset Analysis to Defaults")) { BuildToolsConfig.resetAnalysisDefaults(this); render() }

        gap()

        // ── Shell / Build Limits ───────────────────────────────────────
        section(getStringIfKorean("셸 / 빌드 제한", "SHELL / BUILD LIMITS"))
        numberRowRow(getStringIfKorean("셸 타임아웃 (ms)", "Shell timeout (ms)"), BuildToolsConfig.shellDefaultTimeoutMs(this).toInt(), 60000..7200000) {
            BuildToolsConfig.setShellDefaultTimeoutMs(this, it.toLong())
        }
        numberRow(getStringIfKorean("최대 출력 줄 수", "Max output lines"), BuildToolsConfig.shellMaxOutputLines(this), 500..50000) {
            BuildToolsConfig.setShellMaxOutputLines(this, it)
        }
        numberRow(getStringIfKorean("최대 캡처 문자 수", "Max captured chars"), BuildToolsConfig.buildMaxCapturedChars(this), 100000..10000000) {
            BuildToolsConfig.setBuildMaxCapturedChars(this, it)
        }
        numberRowRow(getStringIfKorean("실패 쿨다운 (ms)", "Failure cooldown (ms)"), BuildToolsConfig.buildFailureCooldownMs(this).toInt(), 5000..300000) {
            BuildToolsConfig.setBuildFailureCooldownMs(this, it.toLong())
        }
        button(getStringIfKorean("셸을 기본값으로 초기화", "Reset Shell to Defaults")) { BuildToolsConfig.resetShellDefaults(this); render() }

        gap()

        // ── Memory / Layout Preview ────────────────────────────────────
        section(getStringIfKorean("메모리 / 레이아웃 미리보기", "MEMORY / LAYOUT PREVIEW"))
        numberRowRow(getStringIfKorean("모니터링 간격 (ms)", "Monitor interval (ms)"), BuildToolsConfig.memoryMonitorIntervalMs(this).toInt(), 5000..120000) {
            BuildToolsConfig.setMemoryMonitorIntervalMs(this, it.toLong())
        }
        numberRowRow(getStringIfKorean("힙 압박 임계값", "Heap pressure threshold"), (BuildToolsConfig.memoryHeapPressureThreshold(this) * 100).toInt(), 50..98) {
            BuildToolsConfig.setMemoryHeapPressureThreshold(this, it / 100f)
        }
        numberRow(getStringIfKorean("레이아웃 미리보기 힙 (MB)", "Layout preview heap (MB)"), BuildToolsConfig.layoutPreviewHeapMb(this), 128..2048) {
            BuildToolsConfig.setLayoutPreviewHeapMb(this, it)
        }
        numberRowRow(getStringIfKorean("레이아웃 미리보기 타임아웃 (ms)", "Layout preview timeout (ms)"), BuildToolsConfig.layoutPreviewTimeoutMs(this).toInt(), 3000..60000) {
            BuildToolsConfig.setLayoutPreviewTimeoutMs(this, it.toLong())
        }
        button(getStringIfKorean("메모리를 기본값으로 초기화", "Reset Memory to Defaults")) { BuildToolsConfig.resetMemoryDefaults(this); render() }

        gap(24)
        buttonDanger(getStringIfKorean("모두 기본값으로 초기화", "Reset ALL to Defaults")) {
            AlertDialog.Builder(this)
                .setTitle(getStringIfKorean("모든 빌드 옵션을 초기화할까요?", "Reset all build options?"))
                .setMessage(getStringIfKorean("모든 옵션이 기본값으로 복원됩니다.", "This will restore every option to its default value."))
                .setPositiveButton(getStringIfKorean("초기화", "Reset")) { _, _ -> BuildToolsConfig.resetAll(this); render() }
                .setNegativeButton(getStringIfKorean("취소", "Cancel"), null)
                .show()
        }

        gap(40)
    }

    // ── UI Helpers ─────────────────────────────────────────────────────

    private fun header(txt: String) {
        container.addView(TextView(this).apply {
            text = txt
            setTextColor(StudioUi.color(StudioUi.Text))
            textSize = 22f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(4))
        })
    }

    private fun subtitle(txt: String) {
        container.addView(TextView(this).apply {
            text = txt
            setTextColor(StudioUi.color(StudioUi.TextSoft))
            textSize = 13f
            setPadding(0, 0, 0, dp(16))
        })
    }

    private fun section(txt: String) {
        container.addView(TextView(this).apply {
            text = txt
            setTextColor(StudioUi.color(StudioUi.ActiveBlue))
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(20), 0, dp(8))
            letterSpacing = 0.08f
        })
    }

    private fun gap(h: Int = 12) {
        container.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(1, dp(h)) })
    }

    private fun toggleRow(label: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        row.addView(TextView(this).apply {
            text = label
            setTextColor(StudioUi.color(StudioUi.Text))
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(SwitchCompat(this).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
        })
        container.addView(row)
    }

    private fun numberRow(label: String, value: Int, range: IntRange, onSet: (Int) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        row.addView(TextView(this).apply {
            text = label
            setTextColor(StudioUi.color(StudioUi.Text))
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val editText = EditText(this).apply {
            setText(value.toString())
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setTextColor(StudioUi.color(StudioUi.Text))
            setBackgroundColor(StudioUi.color(StudioUi.ButtonNormal))
            setPadding(dp(12), dp(8), dp(12), dp(8))
            textSize = 14f
            typeface = Typeface.MONOSPACE
            layoutParams = LinearLayout.LayoutParams(dp(100), ViewGroup.LayoutParams.WRAP_CONTENT)
            setOnFocusChangeListener { _, hasFocus ->
                if (!hasFocus) {
                    val v = text.toString().toIntOrNull() ?: value
                    onSet(v.coerceIn(range.first, range.last))
                }
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                    val v = text.toString().toIntOrNull() ?: value
                    onSet(v.coerceIn(range.first, range.last))
                    clearFocus()
                }
                false
            }
        }
        pendingRunnables.add {
            val v = editText.text.toString().toIntOrNull() ?: value
            onSet(v.coerceIn(range.first, range.last))
        }
        row.addView(editText)
        container.addView(row)
    }

    private fun numberRowRow(label: String, value: Int, range: IntRange, onSet: (Int) -> Unit) {
        numberRow(label, value, range, onSet)
    }

    private fun dropdownRow(label: String, options: List<String>, current: String, onSelect: (String) -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        row.addView(TextView(this).apply {
            text = label
            setTextColor(StudioUi.color(StudioUi.Text))
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val displayText = TextView(this).apply {
            text = current.ifBlank { getStringIfKorean("(기본값)", "(default)") }
            setTextColor(StudioUi.color(StudioUi.Text))
            textSize = 14f
            typeface = Typeface.MONOSPACE
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(StudioUi.color(StudioUi.ButtonNormal))
                cornerRadius = dp(6).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        displayText.setOnClickListener {
            val displayLabels = options.map { if (it.isBlank()) getStringIfKorean("(기본값)", "(default)") else it }
            AlertDialog.Builder(this)
                .setTitle(label)
                .setItems(displayLabels.toTypedArray()) { _, which ->
                    val selected = options[which]
                    onSelect(selected)
                    displayText.text = selected.ifBlank { getStringIfKorean("(기본값)", "(default)") }
                }
                .setNegativeButton(getStringIfKorean("취소", "Cancel"), null)
                .show()
        }
        row.addView(displayText)
        container.addView(row)
    }

    private fun textRow(label: String, value: String, hint: String, onSet: (String) -> Unit) {
        val vertical = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        vertical.addView(TextView(this).apply {
            text = label
            setTextColor(StudioUi.color(StudioUi.Text))
            textSize = 14f
        })
        if (hint.isNotBlank()) {
            vertical.addView(TextView(this).apply {
                text = hint
                setTextColor(StudioUi.color(StudioUi.Muted))
                textSize = 11f
                setPadding(0, dp(2), 0, dp(4))
            })
        }
        val editText = EditText(this).apply {
            setText(value)
            setTextColor(StudioUi.color(StudioUi.Text))
            setBackgroundColor(StudioUi.color(StudioUi.ButtonNormal))
            setPadding(dp(12), dp(8), dp(12), dp(8))
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setHint(hint)
            setHintTextColor(StudioUi.color(StudioUi.Muted))
            setOnFocusChangeListener { _, hasFocus ->
                if (!hasFocus) onSet(text.toString())
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                    onSet(text.toString())
                    clearFocus()
                }
                false
            }
        }
        pendingRunnables.add { onSet(editText.text.toString()) }
        vertical.addView(editText)
        container.addView(vertical)
    }

    private fun clickableInfoRow(label: String, value: String, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        row.addView(TextView(this).apply {
            text = label
            setTextColor(StudioUi.color(StudioUi.Text))
            textSize = 14f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        row.addView(TextView(this).apply {
            text = value
            setTextColor(StudioUi.color(StudioUi.Text))
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(StudioUi.color(StudioUi.ButtonNormal))
                cornerRadius = dp(6).toFloat()
            }
            setOnClickListener { onClick() }
        })
        container.addView(row)
    }

    private var gradleDaemonPidCache: String = "unknown"

    /** Daemon enabled/disabled + running PID ("unknown" when undetectable). */
    private fun gradleDaemonStatusLine(): String {
        val enabled = BuildToolsConfig.daemon(this) ||
            getSharedPreferences("ide", Context.MODE_PRIVATE).getBoolean("gradle_daemon", false)
        gradleDaemonPidCache = try {
            val pb = ProcessBuilder("/system/bin/sh", "-c", "ps -A -o PID,ARGS 2>/dev/null || ps -A 2>/dev/null")
            pb.redirectErrorStream(true)
            val p = pb.start()
            val out = p.inputStream.bufferedReader().readText()
            p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)
            out.lineSequence()
                .filter { it.contains("GradleDaemon") }
                .map { it.trim().split(Regex("\\s+")).firstOrNull() ?: "unknown" }
                .firstOrNull() ?: "unknown"
        } catch (_: Exception) {
            "unknown"
        }
        return getStringIfKorean(
            "데몬: ${if (enabled) "사용" else "사용 안 함"} | PID: $gradleDaemonPidCache",
            "Daemon: ${if (enabled) "ENABLED" else "DISABLED"} | PID: $gradleDaemonPidCache",
        )
    }

    /** Explicit Gradle Daemon stop (equivalent of `gradlew --stop`). */
    private fun stopGradleDaemonProcesses() {
        try {
            val pb = ProcessBuilder("pkill", "-f", "GradleDaemon")
            pb.redirectErrorStream(true)
            val p = pb.start()
            p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)
        } catch (_: Exception) {}
    }

    private fun button(label: String, onClick: () -> Unit) {
        container.addView(Button(this).apply {
            text = label
            setTextColor(StudioUi.color(StudioUi.Text))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(StudioUi.color(StudioUi.ButtonNormal))
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), StudioUi.color(StudioUi.DividerLight))
            }
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setOnClickListener { onClick() }
        })
    }

    private fun buttonDanger(label: String, onClick: () -> Unit) {
        container.addView(Button(this).apply {
            text = label
            setTextColor(StudioUi.color(StudioUi.ButtonDangerBorder))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(StudioUi.color(StudioUi.ButtonNormal))
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), StudioUi.color(StudioUi.Red))
            }
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setOnClickListener { onClick() }
        })
    }

    private fun Int.dp(): Int = (this * resources.displayMetrics.density).toInt()
}
