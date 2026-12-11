package com.aide.mobilestudio

import android.accounts.AccountManager
import android.app.AlertDialog
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.aide.mobilestudio.AppLanguage
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.aide.mobilestudio.ai.ui.AiWorkspaceActivity
import com.aide.mobilestudio.analytics.AnalyticsCategory
import com.aide.mobilestudio.analytics.AnalyticsConsent
import com.aide.mobilestudio.analytics.AnalyticsManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.lifecycle.lifecycleScope
import java.io.File

const val PREFS_NAME = "mobilestudio_settings"

/**
 * Android Studio style Settings dialog.
 *
 * Layout mirrors the reference screenshots: a light window title bar, a left
 * tree with a search box and a help button, a right pane with a breadcrumb
 * header (back / forward / pin), and an OK / Cancel / Apply footer.
 *
 * All data shown on the toolchain pages (JDK, Gradle, SDK, NDK, CMake,
 * devices, Git, logs, models) is read live from the device - nothing is
 * hardcoded. Edits are staged in [draft] and only written to
 * SharedPreferences when Apply or OK is pressed, so Cancel really discards
 * changes.
 */
/**
 * Thin activity wrapper kept for existing callers. The IDE opens this same UI
 * as an in-window overlay through [SettingsController]; the activity remains
 * for launcher/deep-link compatibility only.
 */
class SettingsActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: Context) {
        val langCode = AppLanguage.current(newBase).code
        val locale = Locale(langCode)
        val res = newBase.resources
        val config = Configuration(res.configuration)
        config.setLocale(locale)
        val newContext = newBase.createConfigurationContext(config)
        super.attachBaseContext(newContext)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val controller = SettingsController(this, onClose = { finish() })
        setContent {
            MobileStudioTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = Palette.bg) {
                    controller.SettingsScreen()
                }
            }
        }
    }
}

internal class SettingsController(
    private val host: ComponentActivity,
    private val onClose: () -> Unit,
    private val initialPageId: String? = null,
) : ContextWrapper(host) {

    private val prefs: SharedPreferences by lazy {
        host.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    /** Pending (not yet applied) edits. Observable so Compose recomposes. */
    private val draft = mutableStateMapOf<String, Any?>()

    private fun toast(msg: String) {
        Toast.makeText(host, msg, Toast.LENGTH_SHORT).show()
    }

    /**
     * Localizes a settings literal with English source, inline Korean and the
     * offline AppLanguage pack lookup for the other shipped languages.
     */
    private fun loc(en: String, ko: String): String =
        if (AppLanguage.isKorean(host)) ko else AppLanguage.literalOffline(host, en)

    /**
     * Display-time localization for data-defined labels (keymap menu/action
     * names, plugin descriptions) that are constructed without a Context.
     * The underlying English data stays untouched (search still matches it).
     */
    private fun keyLoc(en: String): String = loc(
        en,
        when (en) {
            "Files" -> "파일"
            "Edit" -> "편집"
            "View" -> "보기"
            "Move" -> "이동"
            "Code" -> "코드"
            "Run" -> "실행"
            "Tools" -> "도구"
            "IDE" -> "IDE"
            "New Project..." -> "새 프로젝트..."
            "New File..." -> "새 파일..."
            "New Folder..." -> "새 폴더..."
            "Open Project..." -> "프로젝트 열기..."
            "Save" -> "저장"
            "Save All" -> "모두 저장"
            "Close Tab" -> "탭 닫기"
            "Exit" -> "종료"
            "Undo" -> "실행 취소"
            "Redo" -> "다시 실행"
            "Cut" -> "잘라내기"
            "Copy" -> "복사"
            "Paste" -> "붙여넣기"
            "Select All" -> "모두 선택"
            "Find..." -> "찾기..."
            "Find/Replace..." -> "찾기/바꾸기..."
            "Find in Files..." -> "파일에서 찾기..."
            "Close All Tabs" -> "모든 탭 닫기"
            "Editor" -> "에디터"
            "Build Log" -> "빌드 로그"
            "Terminal" -> "터미널"
            "Project Files Drawer" -> "프로젝트 파일 서랍"
            "Next Tab" -> "다음 탭"
            "Previous Tab" -> "이전 탭"
            "Go to Line..." -> "줄로 이동..."
            "Comment / Uncomment" -> "주석 / 주석 해제"
            "Reformat Code" -> "코드 서식 정리"
            "Optimize Imports" -> "Import 최적화"
            "Run 'app'" -> "'app' 실행"
            "AI Assistant" -> "AI 어시스턴트"
            "Device Manager" -> "기기 관리자"
            "SDK Manager" -> "SDK 관리자"
            "Resource Manager" -> "리소스 관리자"
            "AGP Upgrade Assistant..." -> "AGP 업그레이드 어시스턴트..."
            "Android SDK Upgrade Assistant" -> "Android SDK 업그레이드 어시스턴트"
            "Troubleshoot Device Connections" -> "기기 연결 문제 해결"
            "App Links Assistant" -> "앱 링크 어시스턴트"
            "Firebase" -> "Firebase"
            "Layout Inspector" -> "레이아웃 인스펙터"
            "Generate Javadoc..." -> "Javadoc 생성..."
            "Create Command Line Launcher..." -> "명령줄 실행기 만들기..."
            "Services" -> "서비스"
            "Markdown" -> "Markdown"
            "XML Actions" -> "XML 작업"
            "Cling" -> "Cling"
            "Groovy Console" -> "Groovy 콘솔"
            "Kotlin" -> "Kotlin"
            "Git" -> "Git"
            "File Manager" -> "파일 관리자"
            "Download Manager" -> "다운로드 관리자"
            "Settings..." -> "설정..."
            "Recent Projects" -> "최근 프로젝트"
            "Recent Files" -> "최근 파일"
            "About MobileStudio" -> "MobileStudio 정보"
            "Language support and compiler integration" -> "언어 지원 및 컴파일러 통합"
            "Markdown editing and preview" -> "Markdown 편집 및 미리보기"
            "Mermaid diagram rendering" -> "Mermaid 다이어그램 렌더링"
            "Version control integration" -> "버전 관리 통합"
            "Embedded shell" -> "내장 셸"
            "Device log viewer" -> "기기 로그 뷰어"
            "View hierarchy inspection" -> "뷰 계층 검사"
            "Compose @Preview rendering" -> "Compose @Preview 렌더링"
            "Side-by-side file comparison" -> "나란히 비교하는 파일 비교"
            "Re-sign, split, merge, and inspect APKs" -> "APK 재서명, 분할, 병합 및 검사"
            "Browse .zip and .tar.gz archives" -> ".zip 및 .tar.gz 아카이브 탐색"
            "Gradle build integration" -> "Gradle 빌드 통합"
            "SDK, NDK, and CMake management" -> "SDK, NDK 및 CMake 관리"
            "Local AI assistant (llama.cpp engine)" -> "로컬 AI 어시스턴트 (llama.cpp 엔진)"
            "bundled" -> "번들됨"
            "Auto" -> "자동"
            "Default" -> "기본값"
            "Inline" -> "인라인"
            "1 second" -> "1초"
            "3 seconds" -> "3초"
            "5 seconds" -> "5초"
            "10 seconds" -> "10초"
            "Verbose" -> "자세히"
            "Debug" -> "디버그"
            "Info" -> "정보"
            "Warn" -> "경고"
            "Error" -> "오류"
            "Dark" -> "다크"
            "Light" -> "라이트"
            "Disabled" -> "사용 안 함"
            "Enabled" -> "사용"
            else -> en
        },
    )

    private fun analyticsCategoryLabel(category: AnalyticsCategory): String = loc(
        category.label,
        when (category) {
            AnalyticsCategory.BASIC -> "기본 분석"
            AnalyticsCategory.USAGE -> "사용 분석"
            AnalyticsCategory.FEATURE -> "기능 분석"
            AnalyticsCategory.BUILD -> "빌드 분석"
        },
    )

    private fun analyticsCategoryDescription(category: AnalyticsCategory): String = loc(
        category.description,
        when (category) {
            AnalyticsCategory.BASIC ->
                "일간·주간·월간 활성 사용자 수, 신규 사용자와 재방문 사용자 비율 같은 익명 앱 사용 통계입니다."
            AnalyticsCategory.USAGE ->
                "앱 사용 시간과 실행 빈도입니다. 일일 사용 시간, 평균 세션 길이, 실행 횟수를 수집합니다."
            AnalyticsCategory.FEATURE ->
                "사용하는 기능입니다. 프로젝트 생성과 XML / Kotlin / Java / C++ 에디터 사용 여부를 수집합니다."
            AnalyticsCategory.BUILD ->
                "빌드 활동입니다. 빌드 횟수, 평균 빌드 시간, 빌드 성공·실패율을 수집합니다."
        },
    )

    // ------------------------------------------------------------
    // Staged setting accessors (draft first, then committed prefs)
    // ------------------------------------------------------------
    private fun get(key: String, default: String): String = when (val v = draft[key]) {
        null -> prefs.getString(key, default) ?: default
        else -> v.toString()
    }

    private fun put(key: String, value: String) { draft[key] = value }

    private fun getBool(key: String, default: Boolean): Boolean =
        draft[key] as? Boolean ?: prefs.getBoolean(key, default)

    private fun putBool(key: String, value: Boolean) { draft[key] = value }

    private fun getInt(key: String, default: Int): Int =
        draft[key] as? Int ?: prefs.getInt(key, default)

    private fun putInt(key: String, value: Int) { draft[key] = value }

    /** Committed value only (ignores draft) - used for "modified" detection. */
    private fun prefRaw(key: String): Any? = prefs.all[key]

    private fun isModified(key: String, def: Any): Boolean {
        if (draft.containsKey(key)) return true
        val raw = prefRaw(key) ?: return false
        return raw.toString() != def.toString()
    }

    // ------------------------------------------------------------
    // BuildToolsConfig-backed settings (own prefs file, staged here)
    // ------------------------------------------------------------
    private fun btcBool(key: String, read: () -> Boolean): Boolean =
        draft[BTC_PREFIX + key] as? Boolean ?: read()

    private fun btcInt(key: String, read: () -> Int): Int =
        draft[BTC_PREFIX + key] as? Int ?: read()

    private fun btcStr(key: String, read: () -> String): String =
        draft[BTC_PREFIX + key] as? String ?: read()

    private fun putBtc(key: String, value: Any) { draft[BTC_PREFIX + key] = value }

    private fun commitBtc(key: String, v: Any) {
        when (key) {
            "gradle_heap" -> BuildToolsConfig.setGradleHeapMb(this, v as Int)
            "gradle_metaspace" -> BuildToolsConfig.setGradleMetaspaceMb(this, v as Int)
            "kotlin_heap" -> BuildToolsConfig.setKotlinHeapMb(this, v as Int)
            "kotlin_metaspace" -> BuildToolsConfig.setKotlinMetaspaceMb(this, v as Int)
            "max_workers" -> BuildToolsConfig.setMaxWorkers(this, v as Int)
            "parallel" -> BuildToolsConfig.setParallel(this, v as Boolean)
            "build_cache" -> BuildToolsConfig.setBuildCache(this, v as Boolean)
            "daemon" -> BuildToolsConfig.setDaemon(this, v as Boolean)
            "vfs_watch" -> BuildToolsConfig.setVfsWatch(this, v as Boolean)
            "console" -> BuildToolsConfig.setConsole(this, v.toString())
            "verbose" -> BuildToolsConfig.setGradleVerbose(this, v as Boolean)
            "custom_args" -> BuildToolsConfig.setCustomGradleJvmArgs(this, v.toString())
        }
    }

    private fun commitDraft() {
        if (draft.isEmpty()) return
        // 1. Write to main prefs file (mobilestudio_settings)
        val editor = prefs.edit()
        for ((k, v) in draft) {
            when {
                k.startsWith(BTC_PREFIX) -> {
                    if (v != null) commitBtc(k.substring(BTC_PREFIX.length), v)
                }
                v is Boolean -> editor.putBoolean(k, v)
                v is Int -> editor.putInt(k, v)
                else -> editor.putString(k, v.toString())
            }
        }
        editor.apply()

        // 2. Sync to ide_options (editor behavior & appearance)
        val ideOpts = host.getSharedPreferences("ide_options", Context.MODE_PRIVATE).edit()
        for ((k, v) in draft) {
            when (k) {
                "auto_pair", "bracket_match" -> {
                    if (v is Boolean) ideOpts.putBoolean(k, v)
                }
                "font_size" -> {
                    if (v is String) {
                        ideOpts.putFloat(k, v.removeSuffix("sp").toFloatOrNull() ?: 14f)
                    }
                }
                "ed_show_line_numbers", "ed_highlight_current", "ed_soft_wrap",
                "uit_minimap", "uit_breadcrumbs" -> {
                    if (v is Boolean) ideOpts.putBoolean(k, v)
                }
                "font_family" -> {
                    if (v is String) ideOpts.putString(k, v)
                }
                "theme", "color_scheme" -> {
                    if (v is String) ideOpts.putString(k, v)
                }
            }
        }
        ideOpts.apply()

        // 3. Sync to ide (build-related settings)
        val idePrefs = host.getSharedPreferences("ide", Context.MODE_PRIVATE).edit()
        for ((k, v) in draft) {
            when (k) {
                "verbose_build_logs" -> {
                    if (v is Boolean) idePrefs.putBoolean(k, v)
                }
                "build_theme" -> {
                    if (v is String) idePrefs.putString(k, v)
                }
                "build_verbosity" -> {
                    if (v is String) idePrefs.putString(k, v)
                }
            }
        }
        idePrefs.apply()

        // 4. Sync to terminal_options (terminal font size)
        val termOpts = host.getSharedPreferences("terminal_options", Context.MODE_PRIVATE).edit()
        for ((k, v) in draft) {
            if ((k == "font_size" || k == "term_font_size") && v is String) {
                termOpts.putFloat(k, v.removeSuffix("sp").toFloatOrNull() ?: 14f)
            }
        }
        termOpts.apply()

        // ThemeManager owns the actual runtime palette. Keep its preference and
        // observers in sync instead of merely writing a display-only setting.
        (draft["theme"] as? String)?.let { label ->
            ThemeManager.setTheme(host, ThemeManager.themeFromLabel(label))
        }

        // Let Compose panes (terminal font/colours, etc.) re-read live prefs
        // without waiting for an activity restart.
        EditorPaneState.settingsRevision.value++

        draft.clear()

        // 5. Apply settings to the running app immediately
        applySettings()
    }

    /**
     * Applies committed settings to the running app immediately.
     * Broadcasts a settings-changed intent so Compose UI and other components
     * can recompose and pick up the new values from SharedPreferences.
     */
    private fun applySettings() {
        val theme = prefs.getString("theme", "Dark") ?: "Dark"
        val fontSize = prefs.getString("font_size", "14sp") ?: "14sp"
        val fontFamily = prefs.getString("font_family", "Monospace") ?: "Monospace"
        val colorScheme = prefs.getString("color_scheme", "Default") ?: "Default"

        // Broadcast settings change to all app components
        host.sendBroadcast(
            Intent("com.aide.mobilestudio.SETTINGS_CHANGED")
                .putExtra("theme", theme)
                .putExtra("font_size", fontSize)
                .putExtra("font_family", fontFamily)
                .putExtra("color_scheme", colorScheme)
                .putExtra("timestamp", System.currentTimeMillis())
        )

        // Build settings (daemon / parallel / cache / heap / workers) land in
        // gradle.properties the moment the user applies them, so terminal
        // gradle runs and IDE builds agree without a restart.
        runCatching { BuildToolchain.syncGradleProperties(this) }

        Log.d("SettingsActivity", "Settings applied: theme=$theme fontSize=$fontSize fontFamily=$fontFamily colorScheme=$colorScheme")
    }

    // ------------------------------------------------------------
    // Tree model
    // ------------------------------------------------------------
    private data class SPage(
        val id: String,
        val label: String,
        val children: List<SPage> = emptyList(),
        val desc: String = "",
        val flask: Boolean = false,
    )

    private val pages: List<SPage> = listOf(
        SPage("appearance_behavior", getStringIfKorean("모양 및 동작", "Appearance & Behavior"),
            desc = getStringIfKorean(
                "IDE의 룩앤필, 알림, 시스템 동작을 설정합니다",
                "Configure the look and feel of the IDE, notifications, and system behavior",
            ),
            children = listOf(
                SPage("appearance", getStringIfKorean("모양", "Appearance")),
                SPage("menus_toolbars", getStringIfKorean("메뉴 및 도구 모음", "Menus and Toolbars")),
                SPage("system_settings", getStringIfKorean("시스템 설정", "System Settings")),
                SPage("file_colors", getStringIfKorean("파일 색상", "File Colors")),
                SPage("scopes", getStringIfKorean("범위", "Scopes")),
                SPage("notifications", getStringIfKorean("알림", "Notifications")),
                SPage("data_editor", getStringIfKorean("데이터 편집기 및 뷰어", "Data Editor and Viewer")),
                SPage("quick_lists", getStringIfKorean("빠른 목록", "Quick Lists")),
                SPage("required_plugins", getStringIfKorean("필수 플러그인", "Required Plugins")),
                SPage("trusted_locations", getStringIfKorean("신뢰할 수 있는 위치", "Trusted Locations")),
                SPage("path_variables", getStringIfKorean("경로 변수", "Path Variables")),
                SPage("presentation_assistant", getStringIfKorean("발표 도우미", "Presentation Assistant")),
            )),
        SPage("keymap", getStringIfKorean("키맵", "Keymap")),
        SPage("editor", getStringIfKorean("편집기", "Editor"),
            desc = getStringIfKorean(
                "편집기 동작, 코드 스타일, 모양을 사용자 지정합니다",
                "Customize the editor behavior, code style, and appearance",
            ),
            children = listOf(
                SPage("ed_general", getStringIfKorean("일반", "General")),
                SPage("ed_code_editing", getStringIfKorean("코드 편집", "Code Editing")),
                SPage("ed_font", getStringIfKorean("글꼴", "Font")),
                SPage("ed_color_scheme", getStringIfKorean("색 구성표", "Color Scheme")),
                SPage("ed_code_style", getStringIfKorean("코드 스타일", "Code Style")),
                SPage("ed_inspections", getStringIfKorean("검사", "Inspections")),
                SPage("ed_file_templates", getStringIfKorean("파일 및 코드 템플릿", "File and Code Templates")),
                SPage("ed_encodings", getStringIfKorean("파일 인코딩", "File Encodings")),
                SPage("ed_live_templates", getStringIfKorean("라이브 템플릿", "Live Templates")),
                SPage("ed_file_types", getStringIfKorean("파일 형식", "File Types")),
                SPage("ed_ui_tools", getStringIfKorean("UI 도구", "UI Tools")),
                SPage("ed_copyright", getStringIfKorean("저작권", "Copyright")),
                SPage("ed_inlay_hints", getStringIfKorean("인레이 힌트", "Inlay Hints")),
                SPage("ed_emmet", "Emmet"),
                SPage("ed_intentions", getStringIfKorean("인텐션", "Intentions")),
                SPage("ed_language_injections", getStringIfKorean("언어 삽입", "Language Injections")),
                SPage("ed_live_edit", getStringIfKorean("라이브 편집", "Live Edit")),
                SPage("ed_natural_languages", getStringIfKorean("자연 언어", "Natural Languages")),
            )),
        SPage("plugins", getStringIfKorean("플러그인", "Plugins")),
        SPage("version_control", getStringIfKorean("버전 관리", "Version Control"),
            desc = getStringIfKorean(
                "프로젝트에서 사용하는 버전 관리 관련 설정을 구성합니다",
                "Configure the settings related to version control used in your project",
            ),
            children = listOf(
                SPage("vc_changelists", getStringIfKorean("변경 목록", "Changelists")),
                SPage("vc_commit", getStringIfKorean("커밋", "Commit")),
                SPage("vc_confirmation", getStringIfKorean("확인", "Confirmation")),
                SPage("vc_directory_mappings", getStringIfKorean("디렉터리 매핑", "Directory Mappings")),
                SPage("vc_file_status_colors", getStringIfKorean("파일 상태 색상", "File Status Colors")),
                SPage("vc_issue_navigation", getStringIfKorean("이슈 탐색", "Issue Navigation")),
                SPage("vc_shelf", "Shelf"),
                SPage("vc_git", "Git"),
                SPage("vc_github", "GitHub"),
                SPage("vc_gitlab", "GitLab"),
                SPage("vc_mercurial", "Mercurial"),
                SPage("vc_perforce", "Perforce"),
                SPage("vc_subversion", "Subversion"),
            )),
        SPage("build_deploy", getStringIfKorean("빌드, 실행, 배포", "Build, Execution, Deployment"),
            desc = getStringIfKorean(
                "프로젝트 실행 설정, 배포 옵션, 디버거 동작을 구성합니다",
                "Configure project execution settings, deployment options, and the debugger behavior",
            ),
            children = listOf(
                SPage("b_tools", getStringIfKorean("빌드 도구", "Build Tools")),
                SPage("b_coverage", getStringIfKorean("커버리지", "Coverage")),
                SPage("b_debugger", getStringIfKorean("디버거", "Debugger")),
                SPage("b_deployment", getStringIfKorean("배포", "Deployment")),
                SPage("b_gradle_android_compiler", getStringIfKorean("Gradle-Android 컴파일러", "Gradle-Android Compiler")),
                SPage("b_remote_repos", getStringIfKorean("원격 Jar 저장소", "Remote Jar Repositories")),
            )),
        SPage("languages_frameworks", getStringIfKorean("언어 및 프레임워크", "Languages & Frameworks"),
            desc = getStringIfKorean(
                "언어별 설정, 코드 인사이트, 포매팅을 구성합니다",
                "Configure language-specific settings, code insight, and formatting",
            ),
            children = listOf(
                SPage("l_cpp", "C/C++",
                    desc = getStringIfKorean(
                        "C/C++ 코드 인사이트, 포매팅, 언어 지원 관련 설정을 구성합니다",
                        "Configure the settings related to C/C++ code insight, formatting, and language support",
                    ),
                    children = listOf(
                        SPage("clang_tidy", "Clang-Tidy"),
                        SPage("clangd", "Clangd"),
                        SPage("cling", "Cling"),
                    )),
                SPage("l_android_sdk", "Android SDK"),
                SPage("l_jvm_logging", getStringIfKorean("JVM 로깅", "JVM Logging")),
                SPage("l_kotlin", "Kotlin",
                    children = listOf(
                        SPage("kotlin_scripting", "Kotlin Scripting"),
                    )),
                SPage("l_markdown", "Markdown"),
                SPage("l_mermaid", "Mermaid"),
                SPage("l_schemas", getStringIfKorean("스키마 및 DTD", "Schemas and DTDs"),
                    desc = getStringIfKorean(
                        "XML 유효성 검사에 사용되는 외부 스키마와 DTD를 관리합니다",
                        "Manage external schemas and DTDs used for XML validation",
                    ),
                    children = listOf(
                        SPage("schemas_external", getStringIfKorean("외부 스키마 및 DTD", "External Schemas and DTDs")),
                        SPage("schemas_ignored", getStringIfKorean("무시된 스키마", "Ignored Schemas")),
                    )),
                SPage("l_template_data", getStringIfKorean("템플릿 데이터 언어", "Template Data Languages")),
            )),
        SPage("tools", getStringIfKorean("도구", "Tools"),
            desc = getStringIfKorean("IDE에 통합된 도구를 구성합니다", "Configure tools integrated with the IDE"),
            children = listOf(
                SPage("actions_on_save", getStringIfKorean("저장 시 작업", "Actions on Save")),
                SPage("ai", "AI"),
                SPage("app_links", getStringIfKorean("앱 링크 어시스턴트", "App Links Assistant")),
                SPage("csv_formats", getStringIfKorean("CSV 형식", "CSV Formats")),
                SPage("database_inspector", getStringIfKorean("데이터베이스 검사기", "Database Inspector")),
                SPage("device_explorer", getStringIfKorean("기기 탐색기", "Device Explorer")),
                SPage("device_mirroring", getStringIfKorean("기기 미러링", "Device Mirroring")),
                SPage("diff_merge", getStringIfKorean("Diff 및 병합", "Diff & Merge")),
                SPage("emulator", getStringIfKorean("에뮬레이터", "Emulator")),
                SPage("external_tools", getStringIfKorean("외부 도구", "External Tools")),
                SPage("google_accounts", getStringIfKorean("Google 계정", "Google Accounts")),
                SPage("gradle_decl_focus", getStringIfKorean("Gradle 선언적 포커스", "Gradle Declarative Focus")),
                SPage("layout_inspector", getStringIfKorean("레이아웃 검사기", "Layout Inspector")),
                SPage("logcat", "Logcat"),
                SPage("screenshots_recordings", getStringIfKorean("스크린샷 및 화면 녹화", "Screenshots & Screen Recordings")),
                SPage("startup_tasks", getStringIfKorean("시작 작업", "Startup Tasks")),
                SPage("terminal", getStringIfKorean("터미널", "Terminal")),
            )),
        SPage("backup_sync", getStringIfKorean("백업 및 동기화", "Backup and Sync")),
        SPage("privacy", getStringIfKorean("개인정보 보호", "Privacy"),
            desc = getStringIfKorean(
                "데이터 수집 환경설정 및 개인정보 보호 관련 설정을 관리합니다",
                "Manage data collection preferences and privacy related settings",
            )),
        SPage("advanced", getStringIfKorean("고급 설정", "Advanced Settings")),
        SPage("other_settings", getStringIfKorean("기타 설정", "Other Settings"),
            desc = getStringIfKorean(
                "다른 카테고리에 속하지 않는 추가 설정입니다",
                "Additional settings that do not fit into other categories",
            ),
            children = listOf(
                SPage("experimental", getStringIfKorean("실험적", "Experimental")),
                SPage("studio_labs", "Studio Labs", flask = true),
            )),
    )

    private fun findIn(list: List<SPage>, id: String): SPage? {
        for (p in list) {
            if (p.id == id) return p
            findIn(p.children, id)?.let { return it }
        }
        return null
    }

    private fun findPage(id: String): SPage? = findIn(pages, id)

    private fun findPathIn(list: List<SPage>, id: String, prefix: List<String>): List<String>? {
        for (p in list) {
            val cur = prefix + p.id
            if (p.id == id) return cur
            findPathIn(p.children, id, cur)?.let { return it }
        }
        return null
    }

    private fun findPath(id: String): List<String>? = findPathIn(pages, id, emptyList())

    private fun findFirstPinned(list: List<SPage>): String? {
        for (p in list) {
            if (getBool("pinned_${p.id}", false)) return p.id
            findFirstPinned(p.children)?.let { return it }
        }
        return null
    }

    private fun initialPath(): List<String> {
        findFirstPinned(pages)?.let { findPath(it)?.let { p -> return p } }
        prefs.getString(KEY_LAST_PAGE, null)?.let { findPath(it)?.let { p -> return p } }
        return listOf("appearance_behavior", "appearance")
    }

    private data class FlatRow(
        val page: SPage,
        val depth: Int,
        val selected: Boolean,
        val hasKids: Boolean,
        val isOpen: Boolean,
        val pinned: Boolean,
    )

    private fun buildFlat(query: String, path: List<String>, expanded: Set<String>): List<FlatRow> {
        val q = query.trim().lowercase()
        val out = mutableListOf<FlatRow>()
        fun matches(p: SPage): Boolean =
            q.isEmpty() || p.label.lowercase().contains(q) || p.children.any { matches(it) }
        fun walk(p: SPage, depth: Int) {
            if (!matches(p)) return
            val isOpen = q.isNotEmpty() || p.id in expanded || path.dropLast(1).contains(p.id)
            out += FlatRow(
                page = p,
                depth = depth,
                selected = p.id == path.lastOrNull(),
                hasKids = p.children.isNotEmpty(),
                isOpen = isOpen,
                pinned = getBool("pinned_${p.id}", false),
            )
            if (isOpen) p.children.forEach { walk(it, depth + 1) }
        }
        pages.forEach { walk(it, 0) }
        return out
    }

    // ------------------------------------------------------------
    // Real data: menu actions and shortcuts (mirrors the menu bar)
    // ------------------------------------------------------------
    private data class KeyGroup(val menu: String, val actions: List<Pair<String, String>>)

    private val keymapGroups: List<KeyGroup> = listOf(
        KeyGroup("Files", listOf(
            "New Project..." to "",
            "New File..." to "",
            "New Folder..." to "",
            "Open Project..." to "",
            "Save" to "Ctrl+S",
            "Save All" to "",
            "Close Tab" to "Ctrl+W",
            "Exit" to "",
        )),
        KeyGroup("Edit", listOf(
            "Undo" to "Ctrl+Z",
            "Redo" to "Ctrl+Shift+Z",
            "Cut" to "Ctrl+X",
            "Copy" to "Ctrl+C",
            "Paste" to "Ctrl+V",
            "Select All" to "Ctrl+A",
            "Find..." to "Ctrl+F",
            "Find/Replace..." to "",
            "Find in Files..." to "",
            "Close All Tabs" to "",
        )),
        KeyGroup("View", listOf(
            "Editor" to "",
            "Build Log" to "",
            "Terminal" to "",
            "Project Files Drawer" to "",
        )),
        KeyGroup("Move", listOf(
            "Next Tab" to "Ctrl+Tab",
            "Previous Tab" to "Ctrl+Shift+Tab",
            "Go to Line..." to "Ctrl+G",
        )),
        KeyGroup("Code", listOf(
            "Comment / Uncomment" to "Ctrl+/",
            "Reformat Code" to "Ctrl+Alt+L",
            "Optimize Imports" to "Ctrl+Alt+O",
        )),
        KeyGroup("Run", listOf(
            "Run 'app'" to "Shift+F10",
        )),
        KeyGroup("Tools", listOf(
            "Terminal" to "Alt+F12",
            "AI Assistant" to "",
            "Device Manager" to "",
            "SDK Manager" to "",
            "Resource Manager" to "",
            "AGP Upgrade Assistant..." to "",
            "Android SDK Upgrade Assistant" to "",
            "Troubleshoot Device Connections" to "",
            "App Links Assistant" to "",
            "Firebase" to "",
            "Layout Inspector" to "",
            "Generate Javadoc..." to "",
            "Create Command Line Launcher..." to "",
            "Services" to "",
            "Markdown" to "",
            "XML Actions" to "",
            "Cling" to "",
            "Groovy Console" to "",
            "Kotlin" to "",
            "Git" to "",
            "File Manager" to "",
            "Download Manager" to "",
        )),
        KeyGroup("IDE", listOf(
            "Settings..." to "",
            "Recent Projects" to "",
            "Recent Files" to "",
            "About MobileStudio" to "",
        )),
    )

    // ------------------------------------------------------------
    // Screen shell
    // ------------------------------------------------------------
    @Composable
    internal fun SettingsScreen() {
        val startPath = remember { initialPageId?.let { findPath(it) ?: initialPath() } ?: initialPath() }
        var path by remember { mutableStateOf(startPath) }
        var expanded by remember {
            mutableStateOf(setOf("appearance_behavior", "languages_frameworks") + startPath.dropLast(1))
        }
        var query by remember { mutableStateOf("") }
        var backStack by remember {
            mutableStateOf<List<List<String>>>(listOf(startPath))
        }
        var idx by remember { mutableStateOf(0) }
        var pinTick by remember { mutableStateOf(0) }
        val compact = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp < 600
        var showTree by androidx.compose.runtime.saveable.rememberSaveable(compact) {
            mutableStateOf(compact)
        }

        fun navTo(target: List<String>) {
            if (target.isEmpty() || target == path) return
            path = target
            expanded = expanded + target.dropLast(1)
            val stack: List<List<String>> = backStack.take(idx + 1) + listOf(target)
            backStack = stack
            idx = stack.lastIndex
            if (compact) showTree = false
        }

        fun goBack() {
            if (idx > 0) {
                idx--
                path = backStack[idx]
                expanded = expanded + path.dropLast(1)
            }
        }

        fun goForward() {
            if (idx < backStack.lastIndex) {
                idx++
                path = backStack[idx]
                expanded = expanded + path.dropLast(1)
            }
        }

        val treeRows = remember(query, path, expanded, pinTick) { buildFlat(query, path, expanded) }
        val dirty = draft.isNotEmpty()
        val currentId = path.lastOrNull() ?: ""
        val current = findPage(currentId)

        Column(Modifier.fillMaxSize().background(Palette.bg)) {
            TitleBar(onClose = onClose)
            Row(Modifier.weight(1f).fillMaxWidth()) {

                // ---------------- left: search + tree + help ----------------
                if (!compact || showTree) Column(Modifier.weight(1f).fillMaxHeight().background(Palette.panel)) {
                    SearchBox(query, placeholder = getStringIfKorean("설정 검색", "Search settings")) { query = it }
                    HLine()
                    Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 4.dp)
                    ) {
                        treeRows.forEach { r ->
                            TreeRow(
                                row = r,
                                onSelect = { findPath(r.page.id)?.let { navTo(it) } },
                                onChevron = {
                                    expanded = if (r.page.id in expanded) expanded - r.page.id
                                    else expanded + r.page.id
                                },
                            )
                        }
                        if (treeRows.isEmpty()) {
                            Text(
                                "No matching settings",
                                color = Palette.dimText,
                                fontSize = 13.sp,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                    HLine()
                    HelpRow { showHelpDialog(current) }
                }

                if (!compact) Box(Modifier.fillMaxHeight().width(1.dp).background(Palette.divider))

                // ---------------- right: header + content + footer ----------------
                if (!compact || !showTree) Column(Modifier.weight(1.35f).fillMaxHeight().background(Palette.bg)) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (compact) NavGlyph("☰", enabled = true, onClick = { showTree = true })
                        Box(Modifier.weight(1f)) { Breadcrumb(path) }
                        NavGlyph("←", enabled = idx > 0, onClick = { goBack() })
                        NavGlyph("→", enabled = idx < backStack.lastIndex, onClick = { goForward() })
                        if (currentId.isNotEmpty()) {
                            val pinKey = "pinned_$currentId"
                            val pinned = getBool(pinKey, false)
                            Box(
                                Modifier
                                    .size(48.dp)
                                    .then(
                                        if (pinned) Modifier.background(
                                            Palette.fieldBg,
                                            RoundedCornerShape(4.dp),
                                        ) else Modifier
                                    )
                                    .clickable {
                                        putBool(pinKey, !pinned)
                                        pinTick++
                                    },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "📌",
                                    fontSize = 15.sp,
                                    color = if (pinned) Palette.link else Palette.dimText,
                                )
                            }
                        }
                    }
                    HLine()
                    Column(
                        Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp)
                    ) {
                        PageBody(path) { navTo(it) }
                    }
                    HLine()
                    Footer(
                        dirty = dirty,
                        onOk = {
                            put(KEY_LAST_PAGE, currentId)
                            commitDraft()
                            onClose()
                        },
                        onCancel = {
                            draft.clear()
                            onClose()
                        },
                        onApply = {
                            put(KEY_LAST_PAGE, currentId)
                            commitDraft()
                            toast(getStringIfKorean("설정이 적용되었습니다", "Settings applied"))
                        },
                    )
                }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))
    }

    // ------------------------------------------------------------
    // Chrome components
    // ------------------------------------------------------------
    @Composable
    private fun TitleBar(onClose: () -> Unit) {
        Box(Modifier.fillMaxWidth().height(48.dp).background(Palette.titleBar)) {
            Text(
                getStringIfKorean("설정 – MobileStudio", "Settings – MobileStudio"),
                color = Palette.titleText,
                fontSize = 14.sp,
                modifier = Modifier.align(Alignment.Center),
            )
            Row(
                Modifier.align(Alignment.CenterEnd).padding(end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                WindowGlyph("✕", onClick = onClose)
            }
        }
    }

    @Composable
    private fun WindowGlyph(glyph: String, onClick: () -> Unit) {
        Box(
            Modifier.width(48.dp).fillMaxHeight().clickable { onClick() }.semantics { contentDescription = "Close settings" },
            contentAlignment = Alignment.Center,
        ) {
            Text(glyph, color = Palette.titleText, fontSize = 15.sp)
        }
    }

    @Composable
    private fun SearchBox(
        query: String,
        placeholder: String = "",
        onChange: (String) -> Unit,
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp)
                .background(Palette.fieldBg)
                .border(1.dp, Palette.border, RoundedCornerShape(4.dp))
                .padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("🔍", fontSize = 12.sp)
            Spacer(Modifier.width(6.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty() && placeholder.isNotEmpty()) {
                    Text(
                        placeholder,
                        color = Palette.dimText,
                        fontSize = 14.sp,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onChange,
                    singleLine = true,
                    textStyle = TextStyle(color = Palette.text, fontSize = 14.sp),
                    cursorBrush = SolidColor(Palette.link),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    @Composable
    private fun TreeRow(row: FlatRow, onSelect: () -> Unit, onChevron: () -> Unit) {
        val selected = row.selected
        Row(
            Modifier
                .fillMaxWidth()
                .background(if (selected) Palette.selection else Color.Transparent)
                .clickable { onSelect() }
                .padding(start = (6 + 16 * row.depth).dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (row.hasKids) {
                Box(
                    Modifier.width(18.dp).clickable { onChevron() },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (row.isOpen) "▾" else "▸",
                        color = Palette.text,
                        fontSize = 11.sp,
                    )
                }
            } else {
                Spacer(Modifier.width(18.dp))
            }
            Text(
                row.page.label,
                color = Palette.text,
                fontSize = 13.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (row.pinned) Text("📌", fontSize = 10.sp, modifier = Modifier.padding(end = 4.dp))
            if (row.depth > 0) {
                Text("▭", color = Palette.dimText, fontSize = 11.sp, modifier = Modifier.padding(end = 4.dp))
            }
            if (row.page.flask) Text("🧪", fontSize = 11.sp)
        }
    }

    @Composable
    private fun HelpRow(onClick: () -> Unit) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp)) {
            Box(
                Modifier
                    .size(48.dp)
                    .border(1.dp, Palette.border, RoundedCornerShape(13.dp))
                    .clickable { onClick() }
                    .semantics { contentDescription = "Help" },
                contentAlignment = Alignment.Center,
            ) {
                Text("?", color = Palette.text, fontSize = 13.sp)
            }
        }
    }

    @Composable
    private fun NavGlyph(glyph: String, enabled: Boolean, onClick: () -> Unit) {
        Box(
            Modifier
                .size(48.dp)
                .clickable(enabled = enabled) { onClick() }
                .semantics { contentDescription = if (glyph == "←") "Back" else "Forward" },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                glyph,
                fontSize = 16.sp,
                color = if (enabled) Palette.text else Palette.disabledText,
            )
        }
    }

    @Composable
    private fun Breadcrumb(path: List<String>) {
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            path.forEachIndexed { i, id ->
                if (i > 0) {
                    Text(
                        "  ›  ",
                        color = Palette.dimText,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    findPage(id)?.label ?: id,
                    color = Palette.text,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                )
            }
        }
    }

    @Composable
    private fun Footer(dirty: Boolean, onOk: () -> Unit, onCancel: () -> Unit, onApply: () -> Unit) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Button(
                onClick = onOk,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Palette.okBlue,
                    contentColor = Palette.onAccent,
                ),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                shape = RoundedCornerShape(4.dp),
            ) {
                Text(loc("OK", "확인"), fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            }
            OutlinedButton(
                onClick = onCancel,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.text),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                shape = RoundedCornerShape(4.dp),
            ) {
                Text(loc("Cancel", "취소"), fontSize = 13.sp, maxLines = 1, softWrap = false)
            }
            Button(
                onClick = onApply,
                enabled = dirty,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Palette.okBlue,
                    contentColor = Palette.onAccent,
                    disabledContainerColor = Palette.fieldBg,
                    disabledContentColor = Palette.disabledText,
                ),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                shape = RoundedCornerShape(4.dp),
            ) {
                Text(loc("Apply", "적용"), fontSize = 13.sp, maxLines = 1, softWrap = false)
            }
        }
    }

    // ------------------------------------------------------------
    // Page body dispatch
    // ------------------------------------------------------------
    @Composable
    private fun PageBody(path: List<String>, navTo: (List<String>) -> Unit) {
        val id = path.lastOrNull() ?: return
        val page = findPage(id) ?: run {
            Text(loc("Page not found.", "페이지를 찾을 수 없습니다."), color = Palette.dimText, fontSize = 14.sp)
            return
        }
        val go: (String) -> Unit = { target -> findPath(target)?.let { navTo(it) } }
        when (id) {
            "appearance" -> AppearancePage(go)
            "system_settings" -> SystemInfoPage()
            "ed_font" -> FontPage()
            "ed_color_scheme" -> ColorSchemePage()
            "keymap" -> KeymapPage()
            "plugins" -> PluginsPage()
            "vc_git" -> GitPage()
            "b_tools" -> BuildToolsPage()
            "clang_tidy" -> NativeToolPage("Clang-Tidy", "clang-tidy")
            "clangd" -> NativeToolPage("Clangd", "clangd")
            "cling" -> NativeToolPage("Cling", "cling")
            "l_android_sdk" -> AndroidSdkPage()
            "l_jvm_logging" -> JvmLoggingPage()
            "kotlin_scripting" -> KotlinScriptingPage()
            "l_markdown" -> MarkdownPage()
            "ai" -> AiPage()
            "device_explorer" -> DevicesPage()
            "device_mirroring" -> DevicesPage()
            "advanced" -> AdvancedPage()
            "backup_sync" -> BackupSyncPage()
            "privacy" -> AnalyticsPrivacyPage(go)
            "l_schemas" -> SchemasPage()
            "schemas_external" -> ListEditorPage(
                "schemas_external",
                "External schemas and DTDs:",
                "No external resources",
                "Schema location or URL",
            )
            "schemas_ignored" -> ListEditorPage(
                "schemas_ignored",
                "Ignored schemas and DTDs:",
                "Schemas listed here are not used for XML validation.",
                "Schema location or URL",
            )
            "l_template_data" -> ListEditorPage(
                "template_data_mappings",
                "Path mappings:",
                "Template data languages are the underlying languages in template files like those of " +
                    "FreeMarker/Velocity frameworks. To change template data language settings for a " +
                    "file, a directory, or the entire project, add its path if necessary and then " +
                    "select a language from the drop-down list.",
                "Path — language",
            )
            "external_tools" -> ListEditorPage(
                "external_tools",
                "External tools:",
                "Registered external tools appear in the Tools menu.",
                "Tool name — command",
            )
            "startup_tasks" -> ListEditorPage(
                "startup_tasks",
                "Startup tasks:",
                "Tasks that run when MobileStudio starts.",
                "Task name",
            )
            else -> if (page.children.isNotEmpty()) LinksBody(page, go)
            else FormBody(rowsFor(id), go)
        }
    }

    @Composable
    private fun LinksBody(page: SPage, go: (String) -> Unit) {
        Column(Modifier.fillMaxWidth()) {
            if (page.desc.isNotBlank()) {
                Text(
                    page.desc,
                    color = Palette.desc,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    modifier = Modifier.padding(bottom = 14.dp),
                )
            }
            page.children.forEach { child ->
                Text(
                    child.label,
                    color = Palette.link,
                    fontSize = 15.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { go(child.id) }
                        .padding(vertical = 5.dp),
                )
            }
        }
    }

    // ------------------------------------------------------------
    // Generic form rows
    // ------------------------------------------------------------
    private sealed class RowItem {
        data class Sec(val label: String) : RowItem()
        data class Chk(
            val key: String,
            val label: String,
            val desc: String = "",
            val def: Boolean = false,
        ) : RowItem()
        data class Txt(
            val key: String,
            val label: String,
            val def: String = "",
            val numeric: Boolean = false,
            val desc: String = "",
        ) : RowItem()
        data class Cbo(
            val key: String,
            val label: String,
            val options: List<String>,
            val def: String,
            val desc: String = "",
        ) : RowItem()
        data class Lnk(val target: String, val label: String) : RowItem()
        data class Nte(val text: String) : RowItem()
        data class Act(val label: String, val action: () -> Unit) : RowItem()
    }

    // ------------------------------------------------------------
    // Analytics privacy page (Settings -> Privacy -> Analytics)
    // ------------------------------------------------------------
    @Composable
    private fun AnalyticsPrivacyPage(go: (String) -> Unit) {
        val consent = remember { AnalyticsConsent(host) }
        var enabled by remember { mutableStateOf<Map<AnalyticsCategory, Boolean>>(consent.snapshot()) }

        Column(
            Modifier
                .fillMaxWidth()
                // No inner verticalScroll here: the page already renders inside
                // the detail pane's scrollable Column. A second scrollable with
                // unbounded height crashed with "Vertically scrollable component
                // was measured with an infinity maximum height constraints".
                .padding(bottom = 12.dp),
        ) {
            Text(
                loc("MobileStudio Analytics", "MobileStudio 분석"),
                color = Palette.text,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 8.dp, bottom = 6.dp),
            )
            Text(
                if (AppLanguage.isKorean(host)) {
                    "MobileStudio는 익명 사용 통계를 분석 백엔드(PostHog)로 보낼 수 있습니다. " +
                        "각 항목을 개별적으로 허용하거나 거부할 수 있습니다. 모든 항목은 기본적으로 꺼져 있으며, " +
                        "분석을 거부해도 앱 기능이 제한되지 않습니다."
                } else {
                    AppLanguage.literalOffline(
                        host,
                        "MobileStudio can send anonymous usage statistics to our analytics backend (PostHog). " +
                            "You can allow or decline each category individually. All categories are OFF by default, " +
                            "and declining analytics never disables any app feature.",
                    )
                },
                color = Palette.dimText,
                fontSize = 13.sp,
                lineHeight = 18.sp,
                modifier = Modifier.padding(bottom = 10.dp),
            )

            AnalyticsCategory.values().forEach { category ->
                val checked = enabled[category] ?: false
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { value ->
                            enabled = enabled + (category to value)
                            consent.setEnabled(category, value)
                        },
                        colors = CheckboxDefaults.colors(
                            checkedColor = Palette.link,
                            uncheckedColor = Palette.border,
                            checkmarkColor = Palette.onAccent,
                        ),
                        modifier = Modifier.padding(top = 2.dp),
                    )
                    Column(Modifier.padding(start = 8.dp)) {
                        Text(
                            analyticsCategoryLabel(category),
                            color = Palette.text,
                            fontSize = 14.sp,
                            lineHeight = 18.sp,
                        )
                        Text(
                            analyticsCategoryDescription(category),
                            color = Palette.dimText,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        )
                    }
                }
            }

            Spacer(Modifier.height(14.dp))

            Button(
                onClick = {
                    AnalyticsCategory.values().forEach { category ->
                        consent.setEnabled(category, enabled[category] ?: false)
                    }
                    consent.markAccepted()
                    toast(loc("Analytics preferences saved", "분석 설정을 저장했습니다"))
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(loc("Save Preferences & Continue", "환경설정 저장 후 계속"))
            }

            Spacer(Modifier.height(8.dp))

            Button(
                onClick = {
                    AnalyticsCategory.values().forEach { category ->
                        consent.setEnabled(category, false)
                    }
                    consent.markAccepted()
                    toast(loc("Analytics preferences declined", "분석 설정을 거부했습니다"))
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(loc("Decline All", "모두 거부"))
            }

            Spacer(Modifier.height(8.dp))

            // Delete Analytics Data with progress state
            var deleting by remember { mutableStateOf(false) }
            var deleteResult by remember { mutableStateOf<String?>(null) }

            Button(
                onClick = {
                    deleteResult = null
                    AnalyticsManager.deleteAnalyticsData { ok, err ->
                        deleting = false
                        deleteResult = if (ok) "deleted_success" else "delete_failed:${err ?: "unknown"}"
                    }
                    deleting = true
                },
                enabled = !deleting && deleteResult == null,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (deleting) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Text(loc("Delete Analytics Data", "분석 데이터 삭제"))
                }
            }

            val dr = deleteResult ?: ""
            if (dr == "deleted_success") {
                Text(
                    loc(
                        "Analytics data deletion requested on the server.",
                        "서버에 분석 데이터 삭제를 요청했습니다.",
                    ),
                    color = Palette.success,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 8.dp),
                )
            } else if (dr.isNotEmpty()) {
                val msg = dr.removePrefix("delete_failed:")
                Text(
                    loc("Delete failed: $msg", "삭제 실패: $msg"),
                    color = Palette.error,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
        }
    }

    @Composable
    private fun FormBody(rows: List<RowItem>, go: (String) -> Unit) {
        Column(Modifier.fillMaxWidth()) {
            rows.forEach { r ->
                when (r) {
                    is RowItem.Sec -> SectionRow(r.label)
                    is RowItem.Chk -> CheckRow(
                        checked = getBool(r.key, r.def),
                        label = r.label,
                        desc = r.desc,
                    ) { putBool(r.key, it) }
                    is RowItem.Txt -> FieldRow(
                        label = r.label,
                        value = get(r.key, r.def),
                        numeric = r.numeric,
                        desc = r.desc,
                    ) { put(r.key, it) }
                    is RowItem.Cbo -> ComboRow(
                        label = r.label,
                        options = r.options,
                        value = get(r.key, r.def),
                        desc = r.desc,
                    ) { put(r.key, it) }
                    is RowItem.Lnk -> LinkRow(r.label) { go(r.target) }
                    is RowItem.Nte -> NoteRow(r.text)
                    is RowItem.Act -> ActionRow(r.label) { r.action() }
                }
            }
        }
    }

    @Composable
    private fun SectionRow(label: String) {
        Row(
            Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f).height(1.dp).background(Palette.divider))
        }
    }

    @Composable
    private fun CheckRow(
        checked: Boolean,
        label: String,
        desc: String,
        onChange: (Boolean) -> Unit,
    ) {
        Row(
            Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Checkbox(
                checked = checked,
                onCheckedChange = onChange,
                colors = CheckboxDefaults.colors(
                    checkedColor = Palette.link,
                    uncheckedColor = Palette.border,
                    checkmarkColor = Palette.onAccent,
                ),
                modifier = Modifier.padding(top = 1.dp),
            )
            Column(Modifier.padding(start = 6.dp)) {
                Text(label, color = Palette.text, fontSize = 14.sp, lineHeight = 18.sp)
                if (desc.isNotBlank()) {
                    Text(
                        desc,
                        color = Palette.dimText,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun FieldRow(
        label: String,
        value: String,
        numeric: Boolean,
        desc: String,
        onChange: (String) -> Unit,
    ) {
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    label,
                    color = Palette.text,
                    fontSize = 14.sp,
                    maxLines = 3,
                )
                Box(
                    Modifier
                        .width(150.dp)
                        .background(Palette.fieldBg)
                        .border(1.dp, Palette.border, RoundedCornerShape(4.dp)),
                ) {
                    BasicTextField(
                        value = value,
                        onValueChange = onChange,
                        singleLine = true,
                        keyboardOptions = if (numeric) {
                            KeyboardOptions(keyboardType = KeyboardType.Number)
                        } else KeyboardOptions.Default,
                        textStyle = TextStyle(
                            color = Palette.text,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                        ),
                        cursorBrush = SolidColor(Palette.link),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 7.dp),
                    )
                }
            }
            if (desc.isNotBlank()) {
                Text(
                    desc,
                    color = Palette.dimText,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun NumberRow(label: String, value: Int, suffix: String = "", onChange: (Int) -> Unit) {
        var raw by remember(value) { mutableStateOf(value.toString()) }
        FlowRow(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                label,
                color = Palette.text,
                fontSize = 14.sp,
                maxLines = 4,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .width(86.dp)
                        .background(Palette.fieldBg)
                        .border(1.dp, Palette.border, RoundedCornerShape(4.dp)),
                ) {
                    BasicTextField(
                        value = raw,
                        onValueChange = { s ->
                            raw = s
                            s.filter { it.isDigit() }.toIntOrNull()?.let(onChange)
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        textStyle = TextStyle(
                            color = Palette.text,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                        ),
                        cursorBrush = SolidColor(Palette.link),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 7.dp),
                    )
                }
                if (suffix.isNotBlank()) {
                    Spacer(Modifier.width(6.dp))
                    Text(suffix, color = Palette.dimText, fontSize = 12.sp)
                }
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    @Composable
    private fun ComboRow(
        label: String,
        options: List<String>,
        value: String,
        desc: String,
        onChange: (String) -> Unit,
    ) {
        var open by remember { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Text(
                    label,
                    color = Palette.text,
                    fontSize = 14.sp,
                    maxLines = 3,
                )
                Box {
                    Row(
                        Modifier
                            .background(Palette.fieldBg)
                            .border(1.dp, Palette.border, RoundedCornerShape(4.dp))
                            .clickable { open = true }
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            keyLoc(value),
                            color = Palette.text,
                            fontSize = 13.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 200.dp),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("▾", color = Palette.dimText, fontSize = 10.sp)
                    }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        options.forEach { opt ->
                            DropdownMenuItem(
                                text = { Text(keyLoc(opt), fontSize = 13.sp) },
                                onClick = {
                                    onChange(opt)
                                    open = false
                                },
                            )
                        }
                    }
                }
            }
            if (desc.isNotBlank()) {
                Text(
                    desc,
                    color = Palette.dimText,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }

    @Composable
    private fun NoteRow(text: String, color: Color = Palette.dimText) {
        Text(
            text,
            color = color,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp),
        )
    }

    @Composable
    private fun LinkRow(label: String, onClick: () -> Unit) {
        Text(
            label,
            color = Palette.link,
            fontSize = 15.sp,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onClick() }
                .padding(vertical = 5.dp),
        )
    }

    @Composable
    private fun ActionRow(label: String, onClick: () -> Unit) {
        Text(
            label,
            color = Palette.link,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onClick() }
                .padding(vertical = 7.dp),
        )
    }

    @Composable
    private fun HLine() {
        Box(Modifier.fillMaxWidth().height(1.dp).background(Palette.divider))
    }

    @Composable
    private fun Collapsible(title: String, content: @Composable ColumnScope.() -> Unit) {
        var open by remember { mutableStateOf(false) }
        Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(top = 14.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(if (open) "▾" else "▸", color = Palette.dimText, fontSize = 11.sp)
            Spacer(Modifier.width(6.dp))
            Text(title, color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(10.dp))
            Box(Modifier.weight(1f).height(1.dp).background(Palette.divider))
        }
        if (open) {
            Column(Modifier.fillMaxWidth().padding(start = 16.dp), content = content)
        }
    }

    // ------------------------------------------------------------
    // Appearance & Behavior > Appearance
    // ------------------------------------------------------------
    @Composable
    private fun AppearancePage(go: (String) -> Unit) {
        Column(Modifier.fillMaxWidth()) {
            Text(
                loc("Configure the appearance of the IDE.", "IDE의 외형을 설정합니다."),
                color = Palette.desc,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(bottom = 6.dp),
            )
            SectionRow(loc("Theme", "테마"))
            ComboRow(
                label = loc("Theme:", "테마:"),
                options = listOf("Dark", "Light", "Dracula", "Monokai", "Nord", "One Dark Pro"),
                value = get("theme", "Dark"),
                desc = loc("Applied immediately to the IDE and editor.", "IDE와 편집기에 즉시 적용됩니다."),
            ) { put("theme", it) }
            ComboRow(
                label = loc("Color scheme:", "색 구성표:"),
                options = listOf("Darcula", "Dark", "Light"),
                value = get("color_scheme", "Darcula"),
                desc = "",
            ) { put("color_scheme", it) }
            SectionRow(loc("Editor", "편집기"))
            LinkRow(loc("Font", "글꼴")) { go("ed_font") }
            LinkRow(loc("Color Scheme", "색 구성표")) { go("ed_color_scheme") }
            SectionRow(loc("System", "시스템"))
            LinkRow(loc("System Settings", "시스템 설정")) { go("system_settings") }
            LinkRow(loc("Notifications", "알림")) { go("notifications") }
            SectionRow(loc("Language", "언어"))
            val languages = AppLanguage.supported
            val currentCode = AppLanguage.current(host).code
            ComboRow(
                label = loc("Language:", "언어:"),
                options = languages.map { it.nativeName },
                value = languages.firstOrNull { it.code == currentCode }?.nativeName
                    ?: languages.first().nativeName,
                desc = loc("Changes take effect immediately.", "변경 사항이 즉시 적용됩니다."),
            ) { selectedName ->
                val selected = languages.firstOrNull { it.nativeName == selectedName } ?: return@ComboRow
                if (selected.code != currentCode) {
                    AppLanguage.set(host, selected.code)
                    // Settings is hosted by both SettingsActivity and MainActivity's overlay.
                    host.recreate()
                }
            }
        }
    }

    // ------------------------------------------------------------
    // Appearance & Behavior > System Settings (real device data)
    // ------------------------------------------------------------
    @Composable
    private fun SystemInfoPage() {
        val version = remember {
            runCatching { packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown" }
                .getOrDefault("unknown")
        }
        val abi = remember { Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown" }
        val heapMb = remember { Runtime.getRuntime().maxMemory() / (1024 * 1024) }

        Column(Modifier.fillMaxWidth()) {
            Text(
                "Environment information reported by this device.",
                color = Palette.desc,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(bottom = 6.dp),
            )
            SectionRow(getStringIfKorean("애플리케이션", "Application"))
            InfoRow(getStringIfKorean("버전", "Version"), version)
            InfoRow(getStringIfKorean("패키지", "Package"), packageName)
            SectionRow(getStringIfKorean("기기", "Device"))
            InfoRow(getStringIfKorean("제조사", "Manufacturer"), Build.MANUFACTURER ?: getStringIfKorean("알 수 없음", "unknown"))
            InfoRow(getStringIfKorean("모델", "Model"), Build.MODEL ?: getStringIfKorean("알 수 없음", "unknown"))
            InfoRow(getStringIfKorean("Android", "Android"), "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            InfoRow(getStringIfKorean("기본 ABI", "Primary ABI"), abi)
            SectionRow(getStringIfKorean("런타임", "Runtime"))
            InfoRow(getStringIfKorean("최대 힙", "Max heap"), "$heapMb MB")
            InfoRow(getStringIfKorean("파일 디렉터리", "Files directory"), filesDir.absolutePath)
            InfoRow(getStringIfKorean("캐시 디렉터리", "Cache directory"), cacheDir.absolutePath)
            InfoRow(getStringIfKorean("툴체인", "Toolchain"), File(filesDir, "toolchain").absolutePath)
            InfoRow(getStringIfKorean("Gradle 사용자 홈", "Gradle user home"), File(filesDir, ".gradle").absolutePath)
            InfoRow(getStringIfKorean("AI 모델", "AI models"), File(filesDir, "AI/models").absolutePath)
        }
    }

    @Composable
    private fun InfoRow(label: String, value: String) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 5.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                label,
                color = Palette.text,
                fontSize = 14.sp,
                modifier = Modifier.width(132.dp),
            )
            Text(
                value,
                color = Palette.dimText,
                fontSize = 13.sp,
                fontFamily = FontFamily.Monospace,
                lineHeight = 17.sp,
                modifier = Modifier.weight(1f),
            )
        }
    }

    // ------------------------------------------------------------
    // Editor > Font
    // ------------------------------------------------------------
    @Composable
    private fun FontPage() {
        val family = get("font_family", "Monospace")
        val sizeSp = get("font_size", "14sp").removeSuffix("sp").toIntOrNull() ?: 14
        Column(Modifier.fillMaxWidth()) {
            SectionRow(getStringIfKorean("에디터 글꼴", "Editor font"))
            ComboRow(
                label = getStringIfKorean("글꼴:", "Font family:"),
                options = listOf("Monospace", "Sans-serif", "Serif", "System Default"),
                value = family,
                desc = "",
            ) { put("font_family", it) }
            ComboRow(
                label = getStringIfKorean("글꼴 크기:", "Font size:"),
                options = listOf("10sp", "12sp", "14sp", "16sp", "18sp", "20sp", "24sp"),
                value = "${sizeSp}sp",
                desc = getStringIfKorean("코드 에디터에서 사용합니다.", "Used by the code editor."),
            ) { put("font_size", it) }
            SectionRow(getStringIfKorean("미리보기", "Preview"))
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(Palette.fieldBg)
                    .border(1.dp, Palette.border, RoundedCornerShape(4.dp))
                    .padding(12.dp),
            ) {
                Text(
                    "class SettingsActivity : ComponentActivity() {\n" +
                        "    private val prefs = \"mobilestudio_settings\"\n" +
                        "}",
                    color = Color(0xFFA9B7C6),
                    fontSize = sizeSp.sp,
                    fontFamily = when (family) {
                        "Sans-serif" -> FontFamily.SansSerif
                        "Serif" -> FontFamily.Serif
                        else -> FontFamily.Monospace
                    },
                    lineHeight = (sizeSp + 4).sp,
                )
            }
        }
    }

    // ------------------------------------------------------------
    // Editor > Color Scheme
    // ------------------------------------------------------------
    @Composable
    private fun ColorSchemePage() {
        val scheme = get("color_scheme", "Darcula")
        val light = scheme == "Light"
        val keyword = if (light) Color(0xFF0000CC) else Color(0xFFCC7832)
        val string = if (light) Color(0xFF008000) else Color(0xFF6A8759)
        val text = if (light) Color(0xFF000000) else Color(0xFFA9B7C6)
        val bg = if (light) Color(0xFFFFFFFF) else Color(0xFF2B2B2B)

        Column(Modifier.fillMaxWidth()) {
            SectionRow(getStringIfKorean("색 구성표", "Color scheme"))
            ComboRow(
                label = getStringIfKorean("구성표:", "Scheme:"),
                options = listOf("Darcula", "Dark", "Light"),
                value = scheme,
                desc = getStringIfKorean("에디터 강조 표시에 적용됩니다.", "Applied to the editor highlighting."),
            ) { put("color_scheme", it) }
            SectionRow(getStringIfKorean("미리보기", "Preview"))
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(bg)
                    .border(1.dp, Palette.border, RoundedCornerShape(4.dp))
                    .padding(12.dp),
            ) {
                Column {
                    Text("class Greeter {", color = keyword, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                    Text(
                        "    val name = \"MobileStudio\"",
                        color = string,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    Text("}", color = keyword, fontSize = 13.sp, fontFamily = FontFamily.Monospace)
                    Text(
                        "    // plain comment",
                        color = text,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                }
            }
        }
    }

    // ------------------------------------------------------------
    // Keymap (real menu actions and shortcuts)
    // ------------------------------------------------------------
    @Composable
    private fun KeymapPage() {
        var q by remember { mutableStateOf("") }
        val query = q.trim().lowercase()
        val groups = remember(query) {
            keymapGroups.map { g ->
                g to g.actions.filter {
                    query.isEmpty() ||
                        it.first.lowercase().contains(query) ||
                        keyLoc(it.first).lowercase().contains(query) ||
                        g.menu.lowercase().contains(query) ||
                        keyLoc(g.menu).lowercase().contains(query)
                }
            }.filter { it.second.isNotEmpty() }
        }

        Column(Modifier.fillMaxWidth()) {
            Text(
                getStringIfKorean("메뉴바의 작업과 키보드 단축키입니다.", "Actions from the menu bar and their keyboard shortcuts."),
                color = Palette.desc,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(bottom = 10.dp),
            )
            SearchBox(q, placeholder = getStringIfKorean("작업 검색", "Search actions")) { q = it }
            groups.forEach { (group, actions) ->
                SectionRow(keyLoc(group.menu))
                actions.forEach { (name, shortcut) ->
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            keyLoc(name),
                            color = Palette.text,
                            fontSize = 14.sp,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            shortcut.ifBlank { "—" },
                            color = Palette.dimText,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                        )
                    }
                }
            }
            if (groups.isEmpty()) {
                NoteRow(getStringIfKorean("일치하는 작업이 없습니다.", "No matching actions."))
            }
        }
    }

    // ------------------------------------------------------------
    // Plugins (real build info)
    // ------------------------------------------------------------
    @Composable
    private fun PluginsPage() {
        val version = remember {
            runCatching { packageManager.getPackageInfo(packageName, 0).versionName ?: "unknown" }
                .getOrDefault("unknown")
        }
        val components = remember {
            listOf(
                "Kotlin" to "Language support and compiler integration",
                "Markdown" to "Markdown editing and preview",
                "Mermaid" to "Mermaid diagram rendering",
                "Git" to "Version control integration",
                "Terminal" to "Embedded shell",
                "Logcat" to "Device log viewer",
                "Layout Inspector" to "View hierarchy inspection",
                "Compose Preview" to "Compose @Preview rendering",
                "Diff Viewer" to "Side-by-side file comparison",
                "APK Editor" to "Re-sign, split, merge, and inspect APKs",
                "Archive Viewer" to "Browse .zip and .tar.gz archives",
                "Gradle" to "Gradle build integration",
                "Android SDK tools" to "SDK, NDK, and CMake management",
                "llama.cpp AI" to "Local AI assistant (llama.cpp engine)",
            )
        }

        Column(Modifier.fillMaxWidth()) {
            Text(
                getStringIfKorean("이 MobileStudio 빌드에 번들된 구성 요소입니다.", "Components bundled with this build of MobileStudio."),
                color = Palette.desc,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(bottom = 6.dp),
            )
            SectionRow(getStringIfKorean("번들 구성 요소 (${components.size})", "Bundled components (${components.size})"))
            components.forEach { (name, desc) ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(name, color = Palette.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(keyLoc(desc), color = Palette.dimText, fontSize = 12.sp, lineHeight = 16.sp)
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        keyLoc("bundled"),
                        color = Palette.dimText,
                        fontSize = 11.sp,
                        modifier = Modifier
                            .background(Palette.fieldBg, RoundedCornerShape(4.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            SectionRow(getStringIfKorean("정보", "About"))
            InfoRow(getStringIfKorean("버전", "Version"), version)
            InfoRow(getStringIfKorean("패키지", "Package"), packageName)
        }
    }

    // ------------------------------------------------------------
    // Version Control > Git (real executable detection)
    // ------------------------------------------------------------
    @Composable
    private fun GitPage() {
        var tick by remember { mutableStateOf(0) }
        var foundPath by remember { mutableStateOf<String?>(null) }
        var version by remember { mutableStateOf("") }
        var checked by remember { mutableStateOf(false) }

        LaunchedEffect(tick) {
            checked = false
            withContext(Dispatchers.IO) {
                val candidates = listOf(
                    File(filesDir, "toolchain/git/bin/git"),
                    File(filesDir, "files/usr/bin/git"),
                    File("/system/bin/git"),
                    File("/system/xbin/git"),
                    File("/data/data/com.termux/files/usr/bin/git"),
                )
                var found: File? = candidates.firstOrNull { it.isFile && it.canExecute() }
                if (found == null) {
                    val pathDirs = (System.getenv("PATH") ?: "").split(":").filter { it.isNotBlank() }
                    found = pathDirs.firstNotNullOfOrNull { d ->
                        File(d, "git").takeIf { it.isFile && it.canExecute() }
                    }
                }
                if (found != null) {
                    foundPath = found.absolutePath
                    version = runCatching {
                        val p = ProcessBuilder(found.absolutePath, "--version")
                            .redirectErrorStream(true)
                            .start()
                        val out = p.inputStream.bufferedReader().readText()
                        p.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)
                        p.destroy()
                        out.trim().lineSequence().firstOrNull() ?: ""
                    }.getOrDefault("")
                } else {
                    foundPath = null
                    version = ""
                }
            }
            checked = true
        }

        Column(Modifier.fillMaxWidth()) {
            Text(
                "Git operations use the Git executable found on this device.",
                color = Palette.desc,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(bottom = 6.dp),
            )
            SectionRow(getStringIfKorean("Git 실행 파일", "Git executable"))
            when {
                !checked -> NoteRow(getStringIfKorean("Git 찾는 중…", "Searching for Git…"))
                foundPath == null -> NoteRow(
                    "No Git executable found on this device. Clone, commit, and push are unavailable " +
                        "until Git is installed.",
                )
                else -> {
                    InfoRow(getStringIfKorean("경로", "Path"), foundPath ?: "")
                    InfoRow(getStringIfKorean("버전", "Version"), version.ifBlank { getStringIfKorean("알 수 없음", "unknown") })
                }
            }
            ActionRow(getStringIfKorean("새로고침", "Refresh")) { tick++ }
            SectionRow(getStringIfKorean("사용자", "User"))
            InfoRow(getStringIfKorean("사용자 이름","User name"), get("git_user_name", "(not set)"))
            InfoRow(getStringIfKorean("사용자 이메일","User email"), get("git_user_email", "(not set)"))
            FieldRow(
                label = getStringIfKorean("이름:", "Name:"),
                value = get("git_user_name", ""),
                numeric = false,
                desc = "",
            ) { put("git_user_name", it) }
            FieldRow(
                label = getStringIfKorean("이메일:", "Email:"),
                value = get("git_user_email", ""),
                numeric = false,
                desc = "",
            ) { put("git_user_email", it) }
        }
    }

    // ------------------------------------------------------------
    // Build, Execution, Deployment > Build Tools (real toolchain data)
    // ------------------------------------------------------------
    private data class JdkEntry(val version: String, val path: String, val javaVersion: String)

    private fun jdkVersionOf(home: File): String {
        val rel = File(home, "release")
        if (rel.isFile) {
            val txt = runCatching { rel.readText() }.getOrDefault("")
            Regex("""JAVA_VERSION="?([^"\n]+)"?""").find(txt)?.let { return it.groupValues[1] }
        }
        return ""
    }

    @Composable
    private fun BuildToolsPage() {
        var tick by remember { mutableStateOf(0) }
        var loading by remember { mutableStateOf(true) }
        var jdkEntries by remember { mutableStateOf<List<JdkEntry>>(emptyList()) }
        var jdkActive by remember { mutableStateOf<String?>(null) }
        var jdkHome by remember { mutableStateOf("") }
        var gradleVersions by remember { mutableStateOf<List<String>>(emptyList()) }
        var gradleActive by remember { mutableStateOf<String?>(null) }
        var gradleHome by remember { mutableStateOf("") }
        val scope = rememberCoroutineScope()

        LaunchedEffect(tick) {
            loading = true
            withContext(Dispatchers.IO) {
                val tc = ToolchainManager(host)
                jdkEntries = tc.installedVersions(ToolchainManager.Kind.JDK).map { v ->
                    val dir = File(tc.kindDir(ToolchainManager.Kind.JDK), v)
                    val home = tc.resolveJdkHome(dir) ?: dir
                    JdkEntry(v, home.absolutePath, jdkVersionOf(home))
                }
                jdkActive = tc.activeVersion(ToolchainManager.Kind.JDK)
                jdkHome = tc.activeJdkHome()?.absolutePath ?: "Not found"
                gradleVersions = tc.installedVersions(ToolchainManager.Kind.GRADLE)
                gradleActive = tc.activeVersion(ToolchainManager.Kind.GRADLE)
                gradleHome = tc.activeDir(ToolchainManager.Kind.GRADLE)?.absolutePath ?: "Not found"
            }
            loading = false
        }

        Column(Modifier.fillMaxWidth()) {
            Text(
                "Gradle build settings and the toolchain used to run builds.",
                color = Palette.desc,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(bottom = 6.dp),
            )

            if (loading) {
                NoteRow(getStringIfKorean("툴체인 불러오는 중…", "Loading toolchain…"))
            }

            SectionRow(getStringIfKorean("Gradle", "Gradle"))
            InfoRow(getStringIfKorean("Gradle 홈","Gradle home"), gradleHome)
            InfoRow(getStringIfKorean("Gradle 사용자 홈", "Gradle user home"), File(filesDir, ".gradle").absolutePath)
            if (gradleVersions.isEmpty()) {
                NoteRow(getStringIfKorean("아직 설치된 Gradle 배포판이 없습니다.", "No Gradle distribution installed yet."))
            } else {
                gradleVersions.forEach { v ->
                    SelectRow(
                        label = v,
                        sub = "",
                        selected = v == gradleActive,
                    ) {
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                ToolchainManager(host)
                                    .setActiveVersion(ToolchainManager.Kind.GRADLE, v)
                            }
                            toast(
                                if (ok) getStringIfKorean("활성 Gradle: $v", "Active Gradle: $v")
                                else getStringIfKorean("$v 활성화 실패", "Could not activate $v")
                            )
                            tick++
                        }
                    }
                }
            }

            SectionRow(getStringIfKorean("Gradle JVM", "Gradle JVM"))
            InfoRow(getStringIfKorean("JAVA_HOME","JAVA_HOME"), jdkHome)
            if (jdkEntries.isEmpty()) {
                NoteRow(
                    "No JDK installed. Download one from Tools > Download Manager; installed JDKs " +
                        "appear here.",
                )
            } else {
                jdkEntries.forEach { jdk ->
                    val active = jdk.version == jdkActive
                    SelectRow(
                        label = if (active) "${jdk.version}  (default)" else jdk.version,
                        sub = buildString {
                            if (jdk.javaVersion.isNotBlank()) {
                                append("Java ${jdk.javaVersion}")
                                append("  ·  ")
                            }
                            append(jdk.path)
                        },
                        selected = active,
                    ) {
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) {
                                ToolchainManager(host)
                                    .setActiveVersion(ToolchainManager.Kind.JDK, jdk.version)
                            }
                            toast(
                                if (ok) getStringIfKorean("활성 JDK: ${jdk.version}", "Active JDK: ${jdk.version}")
                                else getStringIfKorean("${jdk.version} 활성화 실패", "Could not activate ${jdk.version}")
                            )
                            tick++
                        }
                    }
                }
            }

            SectionRow(getStringIfKorean("JDK 자동 설치 기본 설정", "JDK Auto-Install Preference"))
            val prefJdk = get("preferred_jdk_major", "0")
            ComboRow(
                label = getStringIfKorean("선호 JDK:", "Preferred JDK:"),
                options = listOf("Auto", "JDK 17 (LTS)", "JDK 21 (Latest)"),
                value = when (prefJdk) {
                    "17" -> "JDK 17 (LTS)"
                    "21" -> "JDK 21 (Latest)"
                    else -> "Auto"
                },
                desc = getStringIfKorean("17도 21도 설치되어 있지 않을 때 다운로드할 JDK입니다.", "Which JDK to download when neither 17 nor 21 is installed."),
            ) { selected ->
                val major = when (selected) {
                    "JDK 17 (LTS)" -> "17"
                    "JDK 21 (Latest)" -> "21"
                    else -> "0"
                }
                put("preferred_jdk_major", major)
            }

            SectionRow(getStringIfKorean("메모리", "Memory"))
            NumberRow(
                label = getStringIfKorean("Gradle 힙 (MB):", "Gradle heap (MB):"),
                value = btcInt("gradle_heap") { BuildToolsConfig.gradleHeapMb(host) },
            ) { putBtc("gradle_heap", it) }
            NumberRow(
                label = getStringIfKorean("Gradle 메타스페이스 (MB):", "Gradle metaspace (MB):"),
                value = btcInt("gradle_metaspace") { BuildToolsConfig.gradleMetaspaceMb(host) },
            ) { putBtc("gradle_metaspace", it) }
            NumberRow(
                label = getStringIfKorean("Kotlin 힙 (MB):", "Kotlin heap (MB):"),
                value = btcInt("kotlin_heap") { BuildToolsConfig.kotlinHeapMb(host) },
            ) { putBtc("kotlin_heap", it) }
            NumberRow(
                label = getStringIfKorean("최대 워커 스레드:", "Max worker threads:"),
                value = btcInt("max_workers") { BuildToolsConfig.maxWorkers(host) },
            ) { putBtc("max_workers", it) }

            SectionRow(getStringIfKorean("빌드", "Build"))
            CheckRow(
                checked = btcBool("parallel") { BuildToolsConfig.parallel(host) },
                label = getStringIfKorean("빌드를 병렬로 실행", "Run build in parallel"),
                desc = getStringIfKorean("독립적인 작업을 동시에 실행합니다.", "Executes independent tasks concurrently."),
            ) { putBtc("parallel", it) }
            CheckRow(
                checked = btcBool("build_cache") { BuildToolsConfig.buildCache(host) },
                label = getStringIfKorean("빌드 캐시 사용", "Enable build cache"),
                desc = getStringIfKorean("빌드 간 작업 출력을 재사용합니다.", "Reuses task outputs between builds."),
            ) { putBtc("build_cache", it) }
            CheckRow(
                checked = btcBool("daemon") { BuildToolsConfig.daemon(host) },
                label = getStringIfKorean("Gradle 데몬 사용", "Enable Gradle daemon"),
                desc = getStringIfKorean("더 빠른 빌드를 위해 Gradle 프로세스를 계속 유지합니다.", "Keeps a long-lived Gradle process for faster builds."),
            ) { putBtc("daemon", it) }
            ComboRow(
                label = getStringIfKorean("콘솔 출력:", "Console output:"),
                options = listOf("plain", "console", "rich"),
                value = btcStr("console") { BuildToolsConfig.console(host) },
                desc = "",
            ) { putBtc("console", it) }
            CheckRow(
                checked = btcBool("verbose") { BuildToolsConfig.gradleVerbose(host) },
                label = getStringIfKorean("자세한 Gradle 출력", "Verbose Gradle output"),
                desc = getStringIfKorean("전체 Gradle 진단을 빌드 로그에 출력합니다.", "Prints full Gradle diagnostics to the build log."),
            ) { putBtc("verbose", it) }

            SectionRow(getStringIfKorean("고급", "Advanced"))
            ActionRow(getStringIfKorean("고급 빌드 도구 설정 열기", "Open advanced Build Tools settings")) {
                BuildToolsSettingsActivity.start(host)
            }
        }
    }

    @Composable
    private fun SelectRow(label: String, sub: String, selected: Boolean, onClick: () -> Unit) {
        Row(
            Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 5.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Text(
                if (selected) "●" else "○",
                color = if (selected) Palette.link else Palette.dimText,
                fontSize = 14.sp,
                modifier = Modifier.width(22.dp),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    label,
                    color = Palette.text,
                    fontSize = 14.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                )
                if (sub.isNotBlank()) {
                    Text(
                        sub,
                        color = Palette.dimText,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        lineHeight = 16.sp,
                    )
                }
            }
        }
    }

    // ------------------------------------------------------------
    // Languages & Frameworks > C/C++ children (real tool detection)
    // ------------------------------------------------------------
    @Composable
    private fun NativeToolPage(title: String, binary: String) {
        // Map binary name to ClangToolsDownloader tool name
        val toolName = when (binary) {
            "clangd" -> "clangd"
            "clang-tidy" -> "clang-tidy"
            "cling" -> "cling"
            else -> null
        }
        var tick by remember { mutableStateOf(0) }
        var loading by remember { mutableStateOf(true) }
        var path by remember { mutableStateOf<String?>(null) }
        var ndkHint by remember { mutableStateOf<String?>(null) }
        var releases by remember { mutableStateOf<List<ClangToolsDownloader.ReleaseInfo>>(emptyList()) }
        var releasesLoading by remember { mutableStateOf(false) }
        var selectedRelease by remember { mutableStateOf<ClangToolsDownloader.ReleaseInfo?>(null) }
        var downloadActive by remember { mutableStateOf(false) }
        var downloadResult by remember { mutableStateOf<String?>(null) }

        LaunchedEffect(tick) {
            loading = true
            withContext(Dispatchers.IO) {
                // 1. Search in filesDir/toolchain (user-installed tools)
                val root = File(filesDir, "toolchain")
                var found: File? = null
                var hint: String? = null
                if (root.isDirectory) {
                    runCatching {
                        root.walkTopDown().maxDepth(6).forEach { f ->
                            if (found == null && f.isFile && f.name == binary && f.canExecute()) {
                                found = f
                                hint = getStringIfKorean("사용자 설치됨", "User-installed")
                            }
                        }
                    }
                }
                // 2. Also check clang-tools downloader dir
                if (found == null && toolName != null) {
                    val toolFile = ClangToolsDownloader.toolPath(host, toolName)
                    if (toolFile != null) {
                        found = toolFile
                        hint = getStringIfKorean("GitHub 다운로드", "GitHub download")
                    }
                }
                // 3. Search in NDK llvm/bin (clang, clang++, clangd, clang-tidy from NDK)
                if (found == null) {
                    val ndkDirs = NdkToolchain.discoverInstalled(host)
                    for (ndkDir in ndkDirs) {
                        val llvmBin = NdkToolchain.llvmBinDir(ndkDir)
                        val candidate = File(llvmBin, binary)
                        if (candidate.isFile && candidate.canExecute()) {
                            found = candidate
                            hint = getStringIfKorean("NDK: ${ndkDir.name}", "NDK: ${ndkDir.name}")
                            break
                        }
                        // Also try versioned clang binaries (clang-24, clang-18, etc.)
                        if (binary == "clang") {
                            for (v in listOf("clang-24", "clang-18", "clang-17", "clang-16")) {
                                val c = File(llvmBin, v)
                                if (c.isFile && c.canExecute()) {
                                    found = c
                                    hint = getStringIfKorean("NDK: ${ndkDir.name}", "NDK: ${ndkDir.name}")
                                    break
                                }
                            }
                            if (found != null) break
                        }
                    }
                }
                path = found?.absolutePath
                ndkHint = hint
            }
            loading = false
        }

        // Fetch releases from GitHub API when tool is not found
        if (toolName != null && path == null) {
            LaunchedEffect(toolName) {
                releasesLoading = true
                withContext(Dispatchers.IO) {
                    val token = host.getSharedPreferences("github_settings", Context.MODE_PRIVATE)
                        .getString("github_token", null)
                    releases = ClangToolsDownloader.fetchReleases(token)
                        .filter { r ->
                            r.assets.any { a ->
                                ClangToolsDownloader.TOOLS.any { t ->
                                    t.name == toolName && a.name == t.assetName
                                }
                            }
                        }
                }
                releasesLoading = false
            }
        }

        Column(Modifier.fillMaxWidth()) {
            Text(
                "$title settings. The executable is located inside the installed toolchain.",
                color = Palette.desc,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(bottom = 6.dp),
            )
            SectionRow(getStringIfKorean("실행 파일", "Executable"))
            when {
                loading -> NoteRow(getStringIfKorean("툴체인 및 NDK 찾는 중…", "Searching toolchain and NDK…"))
                path == null && toolName == null -> NoteRow(
                    "$title was not found. Install the LLVM or NDK toolchain to use it.",
                )
                path == null && toolName != null -> Column {
                    if (releasesLoading) {
                        NoteRow(getStringIfKorean("GitHub에서 버전 가져오는 중…", "Fetching versions from GitHub…"))
                    } else if (releases.isEmpty()) {
                        NoteRow(
                            "$title was not found. No GitHub releases available for $toolName. " +
                            "Add your GitHub token in Settings > Advanced to access private releases.",
                        )
                        ActionRow(getStringIfKorean("GitHub 토큰 입력", "Enter GitHub Token")) {
                            val input = android.widget.EditText(host)
                            input.setHint("ghp_...")
                            android.app.AlertDialog.Builder(host)
                                .setTitle(getStringIfKorean("GitHub 개인 액세스 토큰", "GitHub Personal Access Token"))
                                .setView(input)
                                .setPositiveButton(getStringIfKorean("저장", "Save")) { _, _ ->
                                    host.getSharedPreferences("github_settings", Context.MODE_PRIVATE)
                                        .edit().putString("github_token", input.text.toString().trim()).apply()
                                    toast(getStringIfKorean("토큰이 저장되었습니다. 새로고침하면 버전이 표시됩니다.", "Token saved. Refresh to see versions."))
                                    tick++
                                }
                                .setNegativeButton(getStringIfKorean("취소", "Cancel"), null)
                                .show()
                        }
                    } else {
                        Text(
                            "Available versions for $toolName:",
                            color = Palette.desc,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
                        )
                        releases.forEach { rel ->
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    selectedRelease = rel
                                }.padding(vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    rel.tagName,
                                    color = if (selectedRelease == rel) Palette.link else Palette.text,
                                    fontSize = 13.sp,
                                    fontWeight = if (selectedRelease == rel) FontWeight.Bold else FontWeight.Normal,
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "${rel.assets.size} assets",
                                    color = Palette.dimText,
                                    fontSize = 11.sp,
                                )
                            }
                        }
                        if (selectedRelease != null) {
                            val url = ClangToolsDownloader.findToolUrl(selectedRelease!!, toolName)
                            if (url != null) {
                                ActionRow(getStringIfKorean("$toolName ${selectedRelease!!.tagName} 다운로드", "Download $toolName ${selectedRelease!!.tagName}")) {
                                    downloadActive = true
                                    downloadResult = null
                                    host.lifecycleScope.launch {
                                        val result = withContext(Dispatchers.IO) {
                                            ClangToolsDownloader.downloadTool(
                                                url, toolName, host,
                                                onLog = { msg -> Log.d("ClangDownload", msg) }
                                            )
                                        }
                                        downloadResult = if (result != null) "success" else "failed"
                                        downloadActive = false
                                        tick++ // refresh path detection
                                    }
                                }
                                if (downloadActive) {
                                    NoteRow(getStringIfKorean("$toolName 다운로드 중…", "Downloading $toolName…"))
                                } else if (downloadResult == "success") {
                                    NoteRow("$toolName downloaded successfully!", color = Palette.success)
                                } else if (downloadResult == "failed") {
                                    NoteRow("$toolName download failed.", color = Palette.error)
                                }
                            }
                        }
                    }
                }
                else -> {
                    val p = path ?: ""
                    InfoRow(getStringIfKorean("경로", "Path"), p)
                    val h = ndkHint
                    if (h != null) InfoRow(getStringIfKorean("출처", "Source"), h)
                }
            }
            if (toolName != null && path == null) {
                ActionRow(getStringIfKorean("버전 새로고침", "Refresh versions")) { tick++ }
            }
            ActionRow(getStringIfKorean("새로고침", "Refresh")) { tick++ }
        }
    }

    // ------------------------------------------------------------
    // Languages & Frameworks > Android SDK (real SDK contents)
    // ------------------------------------------------------------
    @Composable
    private fun AndroidSdkPage() {
        var tick by remember { mutableStateOf(0) }
        var loading by remember { mutableStateOf(true) }
        var sdkFile by remember { mutableStateOf<File?>(null) }
        var topPackages by remember { mutableStateOf<List<String>>(emptyList()) }
        var platforms by remember { mutableStateOf<List<String>>(emptyList()) }
        var buildToolsList by remember { mutableStateOf<List<String>>(emptyList()) }
        var ndkList by remember { mutableStateOf<List<Pair<String, Boolean>>>(emptyList()) }
        var cmakeList by remember { mutableStateOf<List<Pair<String, Boolean>>>(emptyList()) }
        var adbPath by remember { mutableStateOf<String?>(null) }
        val scope = rememberCoroutineScope()

        LaunchedEffect(tick) {
            loading = true
            withContext(Dispatchers.IO) {
                val tc = ToolchainManager(host)
                val sdk = BuildToolchain.sdkDir(host)
                sdkFile = sdk
                topPackages = sdk?.listFiles()?.map { it.name }?.sorted() ?: emptyList()
                platforms = File(sdk, "platforms").listFiles()?.map { it.name }?.sorted() ?: emptyList()
                buildToolsList = File(sdk, "build-tools").listFiles()?.map { it.name }?.sorted()
                    ?: emptyList()
                val activeNdk = tc.activeVersion(ToolchainManager.Kind.NDK)
                ndkList = tc.installedVersions(ToolchainManager.Kind.NDK).map { it to (it == activeNdk) }
                val activeCmake = tc.activeVersion(ToolchainManager.Kind.CMAKE)
                cmakeList = tc.installedVersions(ToolchainManager.Kind.CMAKE).map {
                    it to (it == activeCmake)
                }
                val adb = File(sdk, "platform-tools/adb")
                adbPath = if (adb.isFile) adb.absolutePath else null
            }
            loading = false
        }

        Column(Modifier.fillMaxWidth()) {
            Text(
                "Android SDK location and installed components.",
                color = Palette.desc,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(bottom = 6.dp),
            )

            if (loading) {
                NoteRow(getStringIfKorean("SDK 불러오는 중…", "Loading SDK…"))
            }

            SectionRow(getStringIfKorean("SDK 위치", "SDK location"))
            val sdk = sdkFile
            if (sdk == null) {
                NoteRow(
                    "Android SDK not found. Install it from Tools > Download Manager or SDK Manager.",
                )
            } else {
                InfoRow(getStringIfKorean("경로", "Path"), sdk.absolutePath)
                ActionRow(getStringIfKorean("SDK 폴더 열기", "Open SDK folder")) {
                    ToolchainFileExplorerActivity.startAt(
                        host,
                        "Android SDK",
                        sdk,
                    )
                }
            }

            SectionRow(getStringIfKorean("플랫폼 (${platforms.size})", "Platforms (${platforms.size})"))
            if (platforms.isEmpty()) NoteRow(getStringIfKorean("설치된 플랫폼이 없습니다.", "No platforms installed."))
            platforms.forEach { InfoRow(it, "platform") }

            SectionRow(getStringIfKorean("빌드 도구 (${buildToolsList.size})", "Build tools (${buildToolsList.size})"))
            if (buildToolsList.isEmpty()) NoteRow(getStringIfKorean("설치된 빌드 도구가 없습니다.", "No build tools installed."))
            buildToolsList.forEach { InfoRow(it, "build-tools") }

            SectionRow(getStringIfKorean("설치된 패키지 (${topPackages.size})", "Installed packages (${topPackages.size})"))
            if (topPackages.isEmpty()) NoteRow(getStringIfKorean("설치된 패키지가 없습니다.", "No packages installed."))
            topPackages.forEach { InfoRow(it, "") }

            SectionRow(getStringIfKorean("NDK (${ndkList.size})", "NDK (${ndkList.size})"))
            if (ndkList.isEmpty()) NoteRow(getStringIfKorean("설치된 NDK가 없습니다.", "No NDK installed."))
            ndkList.forEach { (version, active) ->
                SelectRow(
                    label = if (active) "$version  (active)" else version,
                    sub = "",
                    selected = active,
                ) {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            ToolchainManager(host)
                                .setActiveVersion(ToolchainManager.Kind.NDK, version)
                        }
                        toast(
                            if (ok) getStringIfKorean("활성 NDK: $version", "Active NDK: $version")
                            else getStringIfKorean("$version 활성화 실패", "Could not activate $version")
                        )
                        tick++
                    }
                }
            }

            SectionRow(getStringIfKorean("CMake (${cmakeList.size})", "CMake (${cmakeList.size})"))
            if (cmakeList.isEmpty()) NoteRow(getStringIfKorean("설치된 CMake가 없습니다.", "No CMake installed."))
            cmakeList.forEach { (version, active) ->
                SelectRow(
                    label = if (active) "$version  (active)" else version,
                    sub = "",
                    selected = active,
                ) {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            ToolchainManager(host)
                                .setActiveVersion(ToolchainManager.Kind.CMAKE, version)
                        }
                        toast(
                            if (ok) getStringIfKorean("활성 CMake: $version", "Active CMake: $version")
                            else getStringIfKorean("$version 활성화 실패", "Could not activate $version")
                        )
                        tick++
                    }
                }
            }

            SectionRow(getStringIfKorean("Platform tools", "Platform tools"))
            if (adbPath == null) NoteRow(getStringIfKorean("platform-tools가 설치되지 않았습니다 (adb 없음).", "platform-tools not installed (adb missing)."))
            else InfoRow(getStringIfKorean("adb", "adb"), adbPath ?: "")

            ActionRow(getStringIfKorean("새로고침", "Refresh")) { tick++ }
        }
    }

    // ------------------------------------------------------------
    // Languages & Frameworks > JVM Logging (real log files)
    // ------------------------------------------------------------
    private fun formatSize(bytes: Long): String = when {
        bytes >= 1024L * 1024 -> "%.1f MB".format(bytes / (1024.0 * 1024.0))
        bytes >= 1024 -> "%.1f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }

    @Composable
    private fun JvmLoggingPage() {
        var tick by remember { mutableStateOf(0) }
        var logs by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }

        LaunchedEffect(tick) {
            withContext(Dispatchers.IO) {
                val list = mutableListOf<Pair<String, String>>()
                fun scan(dir: File, prefix: String) {
                    dir.listFiles()?.forEach { f ->
                        if (f.isFile && (f.name.endsWith(".log") || f.name.endsWith(".txt"))) {
                            list += (prefix + f.name) to formatSize(f.length())
                        }
                    }
                }
                scan(filesDir, "")
                scan(cacheDir, "cache/")
                logs = list.sortedBy { it.first.lowercase() }
            }
        }

        Column(Modifier.fillMaxWidth()) {
            Text(
                "Log files written by the IDE and its background services.",
                color = Palette.desc,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(bottom = 6.dp),
            )
            SectionRow(getStringIfKorean("로그 파일 (${logs.size})", "Log files (${logs.size})"))
            if (logs.isEmpty()) NoteRow(getStringIfKorean("로그 파일이 아직 없습니다.", "No log files yet."))
            logs.forEach { (name, size) -> InfoRow(name, size) }
            ActionRow(getStringIfKorean("새로고침", "Refresh")) { tick++ }
            ActionRow(getStringIfKorean("로그 디렉터리 열기", "Open log directory")) {
                ToolchainFileExplorerActivity.startAt(host, "Logs", filesDir)
            }
            NoteRow(
                "The background AI service appends its output to background_ai.log in the files " +
                    "directory.",
            )
        }
    }

    // ------------------------------------------------------------
    // Languages & Frameworks > Kotlin > Kotlin Compiler
    // ------------------------------------------------------------
    @Composable
    private fun KotlinScriptingPage() {
        var tick by remember { mutableStateOf(0) }
        var loading by remember { mutableStateOf(true) }
        var kotlinHome by remember { mutableStateOf<String?>(null) }
        var version by remember { mutableStateOf("") }

        LaunchedEffect(tick) {
            loading = true
            withContext(Dispatchers.IO) {
                val home = File(filesDir, "toolchain/kotlin")
                if (home.isDirectory) {
                    kotlinHome = home.absolutePath
                    version = runCatching {
                        home.walkTopDown().maxDepth(3)
                            .map { it.name }
                            .firstNotNullOfOrNull { name ->
                                Regex("""kotlin-compiler-(\d+\.\d+\.\d+)""").find(name)
                                    ?.groupValues?.get(1)
                            } ?: ""
                    }.getOrDefault("")
                } else {
                    kotlinHome = null
                    version = ""
                }
            }
            loading = false
        }

        Column(Modifier.fillMaxWidth()) {
            SectionRow(getStringIfKorean("Kotlin 컴파일러", "Kotlin compiler"))
            when {
                loading -> NoteRow(getStringIfKorean("불러오는 중…", "Loading…"))
                kotlinHome == null -> NoteRow(getStringIfKorean("Kotlin 툴체인이 설치되어 있지 않습니다.", "The Kotlin toolchain is not installed."))
                else -> {
                    InfoRow(getStringIfKorean("홈", "Home"), kotlinHome ?: "")
                    InfoRow(getStringIfKorean("버전", "Version"), version.ifBlank { getStringIfKorean("알 수 없음", "unknown") })
                }
            }
            ActionRow(getStringIfKorean("새로고침", "Refresh")) { tick++ }
            ActionRow(getStringIfKorean("Kotlin 홈 열기", "Open Kotlin home")) {
                kotlinHome?.let {
                    ToolchainFileExplorerActivity.startAt(
                        host,
                        "Kotlin",
                        File(it),
                    )
                }
            }
            SectionRow(getStringIfKorean("컴파일러 메모리", "Compiler memory"))
            NumberRow(
                label = getStringIfKorean("Kotlin 힙 (MB):", "Kotlin heap (MB):"),
                value = btcInt("kotlin_heap") { BuildToolsConfig.kotlinHeapMb(host) },
            ) { putBtc("kotlin_heap", it) }
            NumberRow(
                label = getStringIfKorean("Kotlin 메타스페이스 (MB):", "Kotlin metaspace (MB):"),
                value = btcInt("kotlin_metaspace") { BuildToolsConfig.kotlinMetaspaceMb(host) },
            ) { putBtc("kotlin_metaspace", it) }
            NumberRow(
                label = getStringIfKorean("최대 워커 스레드:", "Max worker threads:"),
                value = btcInt("max_workers") { BuildToolsConfig.maxWorkers(host) },
            ) { putBtc("max_workers", it) }
        }
    }

    // ------------------------------------------------------------
    // Languages & Frameworks > Markdown
    // ------------------------------------------------------------
    @Composable
    private fun MarkdownPage() {
        Column(Modifier.fillMaxWidth()) {
            ComboRow(
                label = getStringIfKorean("미리보기 렌더링 엔진:", "Preview rendering engine:"),
                options = listOf("Compose (experimental)", "IntelliJ"),
                value = get("md_engine", "Compose (experimental)"),
                desc = "",
            ) { put("md_engine", it) }
            ComboRow(
                label = getStringIfKorean("기본 레이아웃:", "Default layout:"),
                options = listOf("Editor and Preview", "Editor only", "Preview only"),
                value = get("md_layout", "Editor and Preview"),
                desc = "",
            ) { put("md_layout", it) }
            ComboRow(
                label = getStringIfKorean("미리보기 레이아웃:", "Preview layout:"),
                options = listOf("Split vertically", "Split horizontally"),
                value = get("md_split", "Split vertically"),
                desc = "",
            ) { put("md_split", it) }
            ComboRow(
                label = getStringIfKorean("미리보기 글꼴 크기:", "Preview font size:"),
                options = listOf("9", "10", "11", "12", "13", "14", "15", "16", "18", "20", "24"),
                value = get("md_font_size", "13"),
                desc = "",
            ) { put("md_font_size", it) }
            CheckRow(
                checked = getBool("md_sync_scroll", true),
                label = getStringIfKorean("에디터와 미리보기 스크롤 동기화", "Sync scroll in the editor and preview"),
                desc = "",
            ) { putBool("md_sync_scroll", it) }
            CheckRow(
                checked = getBool("md_inject_languages", true),
                label = getStringIfKorean("코드 펜스 언어 주입", "Inject languages in code fences"),
                desc = "",
            ) { putBool("md_inject_languages", it) }
            CheckRow(
                checked = getBool("md_problems_in_fences", true),
                label = getStringIfKorean("코드 펜스의 문제 표시", "Show problems in code fences"),
                desc = "",
            ) { putBool("md_problems_in_fences", it) }
            CheckRow(
                checked = getBool("md_group_same_name", false),
                label = getStringIfKorean("이름은 같고 확장자가 다른 문서(.md, .html, .docx 등)를 그룹으로 묶기", "Group documents with the same name, but different extensions (.md, .html, .docx, ...)"),
                desc = "",
            ) { putBool("md_group_same_name", it) }
            CheckRow(
                checked = getBool("md_detect_commands", true),
                label = getStringIfKorean("Markdown 파일에서 바로 실행할 명령 감지", "Detect commands that can be run right from Markdown files"),
                desc = "",
            ) { putBool("md_detect_commands", it) }
            Text(
                "Markdown Extensions:",
                color = Palette.text,
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 14.dp, bottom = 4.dp),
            )
            Row(
                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(
                    checked = getBool("md_plantuml", false),
                    onCheckedChange = { putBool("md_plantuml", it) },
                    colors = CheckboxDefaults.colors(
                        checkedColor = Palette.link,
                        uncheckedColor = Palette.border,
                        checkmarkColor = Palette.onAccent,
                    ),
                )
                Text("PlantUML", color = Palette.text, fontSize = 14.sp)
                Spacer(Modifier.width(12.dp))
                Text(
                    "Install",
                    color = Palette.link,
                    fontSize = 13.sp,
                    modifier = Modifier.clickable {
                        openExternalUrl("https://plantuml.com/download")
                    },
                )
            }
            Collapsible("Custom CSS") {
                FieldRow(
                    label = getStringIfKorean("CSS 파일 경로:", "CSS file path:"),
                    value = get("md_css_path", ""),
                    numeric = false,
                    desc = getStringIfKorean("렌더링된 미리보기에 적용되는 CSS 파일입니다.", "A CSS file applied to the rendered preview."),
                ) { put("md_css_path", it) }
            }
            Collapsible("Pandoc Settings") {
                FieldRow(
                    label = getStringIfKorean("Pandoc 실행 파일:", "Pandoc executable:"),
                    value = get("md_pandoc_path", ""),
                    numeric = false,
                    desc = getStringIfKorean("설치되어 있을 때 Markdown을 다른 형식으로 내보내는 데 사용합니다.", "Used to export Markdown to other formats when installed."),
                ) { put("md_pandoc_path", it) }
                ComboRow(
                    label = getStringIfKorean("내보내기 형식:", "Export format:"),
                    options = listOf("HTML", "PDF", "DOCX", "LaTeX"),
                    value = get("md_export_format", "HTML"),
                    desc = "",
                ) { put("md_export_format", it) }
            }
        }
    }

    /** Opens a documentation/download page in the system browser. */
    private fun openExternalUrl(url: String) {
        runCatching {
            host.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            toast(getStringIfKorean("${url}을(를) 열 수 있는 앱이 없습니다", "No application can open $url"))
        }
    }

    // ------------------------------------------------------------
    // Tools > AI (llama.cpp engine, real model inventory)
    // ------------------------------------------------------------
    @Composable
    private fun AiPage() {
        var tick by remember { mutableStateOf(0) }
        var loading by remember { mutableStateOf(true) }
        var models by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
        var logInfo by remember { mutableStateOf("") }
        var serviceOn by remember { mutableStateOf(false) }

        LaunchedEffect(tick) {
            loading = true
            withContext(Dispatchers.IO) {
                val dir = File(filesDir, "AI/models")
                models = dir.listFiles()
                    ?.filter { it.isFile && it.name.endsWith(".gguf") }
                    ?.sortedBy { it.name }
                    ?.map { it.name to formatSize(it.length()) }
                    ?: emptyList()
                val log = File(filesDir, "background_ai.log")
                logInfo = if (log.isFile) "${formatSize(log.length())}  ·  ${log.absolutePath}"
                else "not written yet  ·  ${log.absolutePath}"
            }
            serviceOn = AIBackgroundService.isRunning
            loading = false
        }

        Column(Modifier.fillMaxWidth()) {
            Text(
                "Local AI assistant powered by the llama.cpp engine. Models are stored on this " +
                    "device and the assistant keeps running in a background service.",
                color = Palette.desc,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(bottom = 6.dp),
            )

            SectionRow(getStringIfKorean("엔진", "Engine"))
            InfoRow(getStringIfKorean("엔진", "Engine"), "llama.cpp")
            InfoRow(getStringIfKorean("서비스", "Service"), if (serviceOn) "running" else "stopped")
            InfoRow(getStringIfKorean("로그", "Log"), logInfo)

            SectionRow(getStringIfKorean("백그라운드 서비스", "Background service"))
            ActionRow(if (serviceOn) "Stop background service" else "Start background service") {
                if (serviceOn) {
                    AIBackgroundService.stopService(host)
                    toast(getStringIfKorean("백그라운드 AI 서비스가 중지되었습니다", "Background AI service stopped"))
                } else {
                    AIBackgroundService.startService(host)
                    toast(getStringIfKorean("백그라운드 AI 서비스가 시작되었습니다", "Background AI service started"))
                }
                tick++
            }
            NoteRow(
                "While the service runs, AI commands keep executing when the app is closed.",
            )

            SectionRow(getStringIfKorean("모델 (${models.size})", "Models (${models.size})"))
            if (loading) {
                NoteRow(getStringIfKorean("모델 디렉터리 스캔 중…", "Scanning models directory…"))
            } else if (models.isEmpty()) {
                NoteRow(
                    "No .gguf model installed. Download one from the AI workspace's model tab, or " +
                        "copy it into ${File(filesDir, "AI/models").absolutePath}.",
                )
            } else {
                models.forEach { (name, size) -> InfoRow(name, size) }
            }
            ActionRow(getStringIfKorean("새로고침", "Refresh")) { tick++ }
            ActionRow(getStringIfKorean("모델 디렉터리 열기", "Open models directory")) {
                ToolchainFileExplorerActivity.startAt(
                    host,
                    "AI models",
                    File(filesDir, "AI/models"),
                )
            }

            SectionRow(getStringIfKorean("워크스페이스", "Workspace"))
            ActionRow(getStringIfKorean("AI 워크스페이스 열기", "Open AI workspace")) {
                AiWorkspaceActivity.start(host, filesDir.absolutePath, null, null)
            }
            FieldRow(
                label = getStringIfKorean("기본 모델:", "Default model:"),
                value = get("ai_default_model", ""),
                numeric = false,
                desc = getStringIfKorean("비워 두면 가장 최근에 다운로드한 모델을 사용합니다.", "Leave empty to use the most recently downloaded model."),
            ) { put("ai_default_model", it) }
            NumberRow(
                label = getStringIfKorean("컨텍스트 크기:", "Context size:"),
                value = getInt("ai_context_size", 4096),
            ) { putInt("ai_context_size", it) }
            NumberRow(
                label = getStringIfKorean("GPU 스레드:", "GPU threads:"),
                value = getInt("ai_threads", 4),
            ) { putInt("ai_threads", it) }
        }
    }

    // ------------------------------------------------------------
    // Tools > Device Explorer / Device Mirroring (real adb devices)
    // ------------------------------------------------------------
    @Composable
    private fun DevicesPage() {
        var tick by remember { mutableStateOf(0) }
        var loading by remember { mutableStateOf(true) }
        var devices by remember { mutableStateOf<List<AdbDeviceManager.AdbDevice>>(emptyList()) }
        var adbPath by remember { mutableStateOf<String?>(null) }
        var error by remember { mutableStateOf("") }
        var hostAddr by remember { mutableStateOf("") }
        var port by remember { mutableStateOf("5555") }
        val scope = rememberCoroutineScope()

        LaunchedEffect(tick) {
            loading = true
            withContext(Dispatchers.IO) {
                error = ""
                val sdk = BuildToolchain.sdkDir(host)
                val adb = File(sdk, "platform-tools/adb")
                adbPath = if (adb.isFile) adb.absolutePath else null
                try {
                    devices = AdbDeviceManager.listDevices()
                } catch (t: Throwable) {
                    devices = emptyList()
                    error = t.message ?: "adb failed"
                }
            }
            loading = false
        }

        Column(Modifier.fillMaxWidth()) {
            Text(
                "Devices reported by adb. Wireless devices can be paired by address.",
                color = Palette.desc,
                fontSize = 14.sp,
                lineHeight = 20.sp,
                modifier = Modifier.padding(bottom = 6.dp),
            )

            SectionRow(getStringIfKorean("adb", "adb"))
            if (adbPath == null) {
                NoteRow(
                    "platform-tools not installed. Install it from Tools > Download Manager to " +
                        "use devices.",
                )
            } else {
                InfoRow(getStringIfKorean("경로", "Path"), adbPath ?: "")
            }

            SectionRow(getStringIfKorean("연결된 기기 (${devices.size})", "Connected devices (${devices.size})"))
            if (loading) {
                NoteRow(getStringIfKorean("adb 조회 중…", "Querying adb…"))
            } else if (devices.isEmpty()) {
                NoteRow(getStringIfKorean("연결된 기기가 없습니다. USB 디버깅을 켜거나 무선으로 연결하세요.", "No devices connected. Enable USB debugging or connect wirelessly."))
            }
            devices.forEach { d ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 5.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Text(
                        "●",
                        color = if (d.state == AdbDeviceManager.DeviceState.DEVICE) {
                            Color(0xFF4CAF50)
                        } else Color(0xFFFFA000),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 4.dp, end = 8.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            d.model.ifBlank { d.serial },
                            color = Palette.text,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        Text(
                            buildString {
                                append(d.serial)
                                append("  ·  ")
                                append(d.state.name.lowercase())
                                if (d.apiLevel > 0) {
                                    append("  ·  API ")
                                    append(d.apiLevel)
                                }
                                if (d.abi.isNotBlank()) {
                                    append("  ·  ")
                                    append(d.abi)
                                }
                                if (d.isEmulator) append("  ·  emulator")
                            },
                            color = Palette.dimText,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            lineHeight = 16.sp,
                        )
                    }
                    ActionRow(getStringIfKorean("Logcat", "Logcat")) {
                        LogcatActivity.start(
                            host,
                            d.product.ifBlank { d.model },
                            0,
                        )
                    }
                }
            }
            if (error.isNotBlank()) NoteRow(getStringIfKorean("adb: $error", "adb: $error"))
            ActionRow(getStringIfKorean("새로고침", "Refresh")) { tick++ }

            SectionRow(getStringIfKorean("무선 디버깅", "Wireless debugging"))
            FieldRow(
                label = getStringIfKorean("호스트:", "Host:"),
                value = hostAddr,
                numeric = false,
                desc = getStringIfKorean("기기 IP 주소 (예: 192.168.0.24)", "Device IP address, e.g. 192.168.0.24"),
            ) { hostAddr = it }
            FieldRow(
                label = getStringIfKorean("포트:", "Port:"),
                value = port,
                numeric = true,
                desc = "",
            ) { port = it }
            ActionRow(getStringIfKorean("연결", "Connect")) {
                scope.launch {
                    val targetHost = hostAddr.trim()
                    val targetPort = port.trim().toIntOrNull() ?: 5555
                    val result = withContext(Dispatchers.IO) {
                        runCatching {
                            AdbDeviceManager.connectWireless(targetHost, targetPort)
                        }
                    }
                    result.fold(
                        onSuccess = { ok ->
                            if (ok) toast(getStringIfKorean("$targetHost:${targetPort}에 연결되었습니다", "Connected to $targetHost:$targetPort"))
                            else toast(getStringIfKorean("연결 실패: adb 응답 없음", "Connect failed: no response from adb"))
                        },
                        onFailure = { toast(getStringIfKorean("연결 실패: ${it.message}", "Connect failed: ${it.message}")) },
                    )
                    tick++
                }
            }
            ActionRow(getStringIfKorean("adb용 터미널 열기", "Open terminal for adb")) {
                // Opens the in-IDE bottom-panel terminal under the editor.
                host.startActivity(
                    android.content.Intent(host, com.aide.mobilestudio.MainActivity::class.java)
                        .putExtra("open_terminal", true)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP),
                )
            }
        }
    }

    // ------------------------------------------------------------
    // Advanced Settings (search + modified filter)
    // ------------------------------------------------------------
    private data class AdvRow(
        val section: String,
        val key: String,
        val label: String,
        val def: Any,
        val desc: String = "",
    )

    private val ADVANCED_ROWS: List<AdvRow> = listOf(
        AdvRow(
            "Appearance", "advanced_islands_ui",
            "Enable Islands UI for custom themes", false, "Requires restart",
        ),
        AdvRow(
            "Bookmarks", "bookmarks_line_only",
            "Show only line bookmarks in popup", true,
        ),
        AdvRow(
            "Bookmarks", "bookmarks_restore_context",
            "Restore bookmark context on branch switching", true,
        ),
        AdvRow(
            "Build Tools. Gradle", "gradle_run_using",
            "Run using Gradle", true,
            "By default, the IDE uses Gradle to build the project and run tasks. " +
                "If disabled, application configurations will run using the IDE.",
        ),
        AdvRow(
            "Build Tools. Gradle", "gradle_download_sources",
            "Download sources", true,
            "Download sources for project dependencies during the project import. " +
                "A project sync is required to download the sources after selecting this option.",
        ),
        AdvRow(
            "Build Tools. Gradle", "gradle_attach_script_sources",
            "Attach scripts dependencies sources", false,
            "Attach sources for build scripts dependencies during the project import. " +
                "A project sync is required to attach the sources after selecting this option.",
        ),
        AdvRow(
            "C++ Projects", "cpp_compiler_timeout",
            "Timeout to execute compiler for collecting its information (in seconds)", 60,
        ),
        AdvRow(
            "C++ Projects", "cpp_show_all_external_sources",
            "Show all files in External Sources", false,
            "Show all filesystem contents in External Sources, not just project-referenced directories",
        ),
        AdvRow(
            "Clangd", "clangd_use_indexer",
            "Use Clangd-based indexer", false,
            "Provides faster and more accurate find usages. Requires restart.",
        ),
        AdvRow(
            "Clangd", "clangd_keep_obsolete_asts",
            "Keep obsolete ASTs in clangd", false,
            "Do not evict obsolete ASTs immediately. Speeds up navigation (and other requests) " +
                "in the future.",
        ),
        AdvRow(
            "Code Review Tools", "diff_all_in_one",
            "All-in-one Diff for Code Reviews", false,
            "If enabled, all changed files in code reviews are shown in a single scrollable Diff",
        ),
        AdvRow(
            "Code Review Tools", "diff_keep_thread_margins",
            "Keep increased margins for Diff threads", true,
        ),
        AdvRow(
            "Compiler", "auto_make_while_running",
            "Allow auto-make to start even if developed application is currently running", false,
            "Automatically started make may eventually delete some classes that are required " +
                "by the application",
        ),
        AdvRow(
            "Compiler", "compile_lower_priority",
            "Run compilation with lower priority", true,
            "Run external JPS process with IDLE priority on Windows and nice level 10 on Linux/macOS",
        ),
        AdvRow(
            "Compiler", "unified_java_kotlin_compilation",
            "Enable unified Java/Kotlin incremental compilation implementation", true,
            "External JPS process will use new incremental compilation implementation that can " +
                "handle both Java- and Kotlin-produced bytecode",
        ),
        AdvRow(
            "Compiler", "collect_debug_log",
            "Collect a detailed debug log report in case of build failures", false,
            "Saves detailed logs of failed builds to assist in debugging and troubleshooting. " +
                "Logs are stored alongside other build logs",
        ),
        AdvRow(
            "Debugger", "max_recent_expressions",
            "Maximum number of recent expressions", 50,
        ),
        AdvRow(
            "Debugger", "show_inline_run_cursor",
            "Show inline Run to Cursor popup", true,
        ),
    )

    @Composable
    private fun AdvancedPage() {
        var query by remember { mutableStateOf("") }
        var modifiedOnly by remember { mutableStateOf(false) }
        val q = query.trim().lowercase()

        val rows = remember(q, modifiedOnly, draft.size) {
            ADVANCED_ROWS.filter { r ->
                (q.isEmpty() || r.label.lowercase().contains(q) || r.section.lowercase().contains(q)) &&
                    (!modifiedOnly || isModified(r.key, r.def))
            }
        }
        val sections = remember(rows) { rows.map { it.section }.distinct() }

        Column(Modifier.fillMaxWidth()) {
            SearchBox(query, placeholder = getStringIfKorean("고급 설정 검색", "Search advanced settings")) { query = it }
            CheckRow(
                checked = modifiedOnly,
                label = getStringIfKorean("수정된 항목만 표시", "Show modified only"),
                desc = "",
            ) { modifiedOnly = it }

            sections.forEach { section ->
                SectionRow(section)
                rows.filter { it.section == section }.forEach { r ->
                    when (val d = r.def) {
                        is Boolean -> CheckRow(
                            checked = getBool(r.key, d),
                            label = r.label,
                            desc = r.desc,
                        ) { putBool(r.key, it) }
                        is Int -> NumberRow(label = "${r.label}:", value = getInt(r.key, d)) {
                            putInt(r.key, it)
                        }
                        else -> FieldRow(
                            label = r.label,
                            value = get(r.key, d.toString()),
                            numeric = false,
                            desc = r.desc,
                        ) { put(r.key, it) }
                    }
                }
            }
            if (rows.isEmpty()) NoteRow(getStringIfKorean("일치하는 설정이 없습니다.", "No matching settings."))
        }
    }

    // ------------------------------------------------------------
    // Backup and Sync
    // ------------------------------------------------------------
    @Composable
    private fun BackupSyncPage() {
        val googleAccounts = remember {
            runCatching {
                AccountManager.get(host).getAccountsByType("com.google").map { it.name }
            }.getOrDefault(emptyList())
        }
        val savedAccount = get("backup_email", "")
        val accounts = remember(googleAccounts, savedAccount) {
            (googleAccounts + listOfNotNull(savedAccount.takeIf { it.isNotBlank() }))
                .distinct()
        }
        val accountOptions = accounts.ifEmpty { listOf("Not signed in") }

        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Sync UI, Code and System settings, Keymaps, Plugins, and Tools.",
                    color = Palette.desc,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                "Learn more ↗",
                color = Palette.link,
                fontSize = 13.sp,
                modifier = Modifier
                    .clickable {
                        openExternalUrl(
                            "https://developer.android.com/studio/intro/studio-config#backup"
                        )
                    }
                    .padding(vertical = 6.dp),
            )
            CheckRow(
                checked = getBool("backup_enabled", false),
                label = getStringIfKorean("백업 및 동기화 사용", "Enable backup and sync"),
                desc = getStringIfKorean("앱이 유휴 상태일 때 IDE 설정을 업로드합니다.", "Uploads IDE settings when the app is idle."),
            ) { putBool("backup_enabled", it) }
            ComboRow(
                label = getStringIfKorean("계정:", "Account:"),
                options = accountOptions,
                value = savedAccount.ifBlank { accountOptions.first() },
                desc = if (accounts.isEmpty()) {
                    "No Google account is available on this device. Add one in Android Settings to sync."
                } else "",
            ) { put("backup_email", it) }
            SectionRow(getStringIfKorean("로컬 백업", "Local backup"))
            InfoRow(getStringIfKorean("환경설정 파일", "Preferences file"), File(filesDir, "shared_prefs/$PREFS_NAME.xml").absolutePath)
            ActionRow(getStringIfKorean("설정을 파일로 내보내기", "Export settings to a file")) { showExportSettingsDialog() }
            ActionRow(getStringIfKorean("파일에서 설정 가져오기", "Import settings from a file")) { showImportSettingsDialog() }
        }
    }

    // ------------------------------------------------------------
    // Languages & Frameworks > Schemas and DTDs
    // ------------------------------------------------------------
    private val DEFAULT_IGNORED_SCHEMA =
        "http://relaxng.org/ns/compatibility/annotations/1.0"

    @Composable
    private fun SchemasPage() {
        Column(Modifier.fillMaxWidth()) {
            SchemaListEditor(
                title = getStringIfKorean("외부 스키마 및 DTD:", "External schemas and DTDs:"),
                key = "schemas_external_list",
                defaults = emptyList(),
                emptyText = "No external resources",
            )
            Spacer(Modifier.height(18.dp))
            SchemaListEditor(
                title = getStringIfKorean("무시되는 스키마 및 DTD:", "Ignored schemas and DTDs:"),
                key = "schemas_ignored_list",
                defaults = listOf(DEFAULT_IGNORED_SCHEMA),
                emptyText = "No ignored resources",
            )
        }
    }

    @Composable
    private fun SchemaListEditor(
        title: String,
        key: String,
        defaults: List<String>,
        emptyText: String,
    ) {
        val stored = get(key, defaults.joinToString("\n"))
        val items = remember(stored) {
            stored.lines().map { it.trim() }.filter { it.isNotEmpty() }
        }
        var selected by remember(key) { mutableStateOf(-1) }
        if (selected >= items.size) selected = -1

        Column(Modifier.fillMaxWidth()) {
            Text(
                title,
                color = Palette.text,
                fontSize = 13.sp,
                modifier = Modifier.padding(bottom = 3.dp),
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .border(1.dp, Palette.border)
                    .background(Palette.fieldBg.copy(alpha = 0.35f)),
            ) {
                Row(
                    Modifier.fillMaxWidth().height(34.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SchemaToolGlyph("+") {
                        showSchemaInputDialog(getStringIfKorean("스키마 또는 DTD 추가", "Add schema or DTD"), "") { value ->
                            put(key, (items + value).joinToString("\n"))
                            selected = items.size
                        }
                    }
                    SchemaToolGlyph("−", enabled = selected in items.indices) {
                        if (selected in items.indices) {
                            put(key, items.filterIndexed { i, _ -> i != selected }.joinToString("\n"))
                            selected = -1
                        }
                    }
                    SchemaToolGlyph("✎", enabled = selected in items.indices) {
                        if (selected in items.indices) {
                            showSchemaInputDialog(getStringIfKorean("스키마 또는 DTD 편집", "Edit schema or DTD"), items[selected]) { value ->
                                put(
                                    key,
                                    items.mapIndexed { i, old -> if (i == selected) value else old }
                                        .joinToString("\n"),
                                )
                            }
                        }
                    }
                }
                HLine()
                if (items.isEmpty()) {
                    Box(
                        Modifier.fillMaxWidth().height(150.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(emptyText, color = Palette.dimText, fontSize = 13.sp)
                    }
                } else {
                    items.forEachIndexed { index, item ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .background(
                                    if (index == selected) Palette.selection else Color.Transparent
                                )
                                .clickable { selected = index }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                item,
                                color = Palette.text,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }

    @Composable
    private fun SchemaToolGlyph(glyph: String, enabled: Boolean = true, onClick: () -> Unit) {
        Box(
            Modifier
                .size(34.dp)
                .clickable(enabled = enabled) { onClick() },
            contentAlignment = Alignment.Center,
        ) {
            Text(
                glyph,
                color = if (enabled) Palette.text else Palette.disabledText,
                fontSize = 16.sp,
            )
        }
    }

    private fun showSchemaInputDialog(title: String, initial: String, onSave: (String) -> Unit) {
        val input = EditText(host).apply {
            setText(initial)
            hint = "https://example.com/schema.xsd"
            setSingleLine(true)
        }
        AlertDialog.Builder(host)
            .setTitle(title)
            .setView(input)
            .setPositiveButton(getStringIfKorean("확인", "OK")) { _, _ ->
                val value = input.text.toString().trim()
                if (value.isNotEmpty()) onSave(value)
            }
            .setNegativeButton(getStringIfKorean("취소", "Cancel"), null)
            .show()
    }

    // ------------------------------------------------------------
    // Simple list editor (add / remove string entries)
    // ------------------------------------------------------------
    @Composable
    private fun ListEditorPage(
        key: String,
        header: String,
        emptyText: String,
        itemHint: String,
    ) {
        val stored = get(key, "")
        val items = remember(stored) {
            stored.lines().map { it.trim() }.filter { it.isNotEmpty() }
        }
        var newItem by remember { mutableStateOf("") }

        Column(Modifier.fillMaxWidth()) {
            Text(
                header,
                color = Palette.text,
                fontSize = 14.sp,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            if (items.isEmpty()) {
                NoteRow(emptyText)
            }
            items.forEach { item ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        item,
                        color = Palette.text,
                        fontSize = 13.sp,
                        fontFamily = FontFamily.Monospace,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        Modifier
                            .size(28.dp)
                            .clickable {
                                put(key, items.filterNot { it == item }.joinToString("\n"))
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("✕", color = Palette.dimText, fontSize = 12.sp)
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .weight(1f)
                        .background(Palette.fieldBg)
                        .border(1.dp, Palette.border, RoundedCornerShape(4.dp)),
                ) {
                    BasicTextField(
                        value = newItem,
                        onValueChange = { newItem = it },
                        singleLine = true,
                        textStyle = TextStyle(
                            color = Palette.text,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                        ),
                        cursorBrush = SolidColor(Palette.link),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 7.dp),
                    )
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(
                    onClick = {
                        val v = newItem.trim()
                        if (v.isNotEmpty()) {
                            val next = (items + v).joinToString("\n")
                            put(key, next)
                            newItem = ""
                        }
                    },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Palette.link),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(4.dp),
                ) {
                    Text("Add", fontSize = 13.sp)
                }
            }
            if (itemHint.isNotBlank()) {
                NoteRow(itemHint)
            }
        }
    }

    // ------------------------------------------------------------
    // Fallback form definitions for remaining leaf pages
    // ------------------------------------------------------------
    private fun rowsFor(id: String): List<RowItem> = when (id) {
        // Appearance & Behavior
        "menus_toolbars" -> listOf(
            RowItem.Nte(getStringIfKorean("메뉴와 도구 모음 사용자 지정은 기본 제공 레이아웃을 따릅니다.", "Menu and toolbar customization is inherited from the built-in layout.")),
            RowItem.Chk("mt_show_icons", getStringIfKorean("메뉴에 아이콘 표시", "Show icons in menus"), def = true),
            RowItem.Chk("mt_show_shortcuts", getStringIfKorean("메뉴에 바로 가기 표시", "Show shortcuts in menus"), def = true),
        )
        "file_colors" -> listOf(
            RowItem.Nte(getStringIfKorean("파일 색상은 프로젝트 트리에서 범위별로 파일을 표시합니다.", "File colors mark files by scope in the project tree.")),
            RowItem.Chk("fc_enabled", getStringIfKorean("파일 색상 사용", "Enable file colors"), def = true),
            RowItem.Cbo("fc_source", getStringIfKorean("소스 파일:", "Source files:"), listOf("#2E7D32", "#1565C0", "#6A1B9A"), "#2E7D32"),
            RowItem.Cbo("fc_tests", getStringIfKorean("테스트 파일:", "Test files:"), listOf("#AD1457", "#EF6C00", "#00838F"), "#AD1457"),
        )
        "scopes" -> listOf(
            RowItem.Nte(getStringIfKorean("범위는 검색과 검사를 일부 파일로 제한합니다.", "Scopes restrict searches and inspections to a subset of files.")),
            RowItem.Chk("scope_project_files", getStringIfKorean("기본 범위에 프로젝트 파일 포함", "Include project files in default scope"), def = true),
        )
        "notifications" -> listOf(
            RowItem.Nte(getStringIfKorean(
                "앱 내 팁과 프로모션(자체 광고)은 하루에 하나씩 표시되며 메인 화면과 AI 작업 공간에 나타납니다. " +
                    "하나를 닫으면 초기화할 때까지 숨겨집니다.",
                "In-app tips and promos (house ads) rotate one per day and stay " +
                    "available on the main screen and in the AI workspace. Closing one hides " +
                    "it until you reset hidden tips from this page.",
            )),
            RowItem.Chk("housead_enabled", getStringIfKorean("앱 내 팁과 프로모션 표시", "Show in-app tips and promos"), def = true),
            RowItem.Chk("notify_balloon", getStringIfKorean("알림 풍선 표시", "Show notification balloons"), def = true),
            RowItem.Chk("notify_sound", getStringIfKorean("알림 소리 재생", "Play notification sound"), def = false),
            RowItem.Cbo("notify_duration", getStringIfKorean("풍선 지속 시간:", "Balloon duration:"),
                listOf("1 second", "3 seconds", "5 seconds", "10 seconds"), "3 seconds"),
            RowItem.Chk("notify_non_modal", getStringIfKorean("비모달 알림 표시", "Show non-modal notifications"), def = true),
            RowItem.Act(getStringIfKorean("숨긴 앱 내 팁 및 프로모션 초기화", "Reset hidden in-app tips & promos")) {
                HouseAds.resetDismissed(this)
            },
        )
        "quick_lists" -> listOf(
            RowItem.Nte(getStringIfKorean("빠른 목록은 바로 가기 기반으로 그룹화된 작업을 표시하는 팝업입니다.", "Quick lists are shortcut-driven popups of grouped actions.")),
            RowItem.Chk("ql_enabled", getStringIfKorean("빠른 목록 사용", "Enable quick lists"), def = true),
        )
        "required_plugins" -> listOf(
            RowItem.Nte(getStringIfKorean("이 빌드에는 필수로 표시된 플러그인이 없습니다.", "No plugins are marked as required in this build.")),
        )
        "trusted_locations" -> listOf(
            RowItem.Nte(getStringIfKorean("신뢰할 수 없는 위치에서 연 프로젝트는 확인이 필요합니다.", "Projects opened from untrusted locations require confirmation.")),
            RowItem.Chk("trust_remember", getStringIfKorean("신뢰할 수 없는 프로젝트에 대한 선택 기억", "Remember my choices for untrusted projects"), def = true),
            RowItem.Chk("trust_default_off", getStringIfKorean("기본적으로 신뢰 안 함", "Default to untrusted"), def = false),
        )
        "path_variables" -> listOf(
            RowItem.Nte(getStringIfKorean("경로 변수는 실행 구성과 템플릿에서 사용할 수 있습니다.", "Path variables can be used in run configurations and templates.")),
            RowItem.Txt("pv_sdk", "ANDROID_SDK_ROOT:", def = ""),
            RowItem.Txt("pv_ndk", "ANDROID_NDK_HOME:", def = ""),
        )
        "presentation_assistant" -> listOf(
            RowItem.Chk("pa_enabled", getStringIfKorean("발표 도우미 사용", "Enable presentation assistant"), def = false),
            RowItem.Chk("pa_show_gestures", getStringIfKorean("터치 제스처 표시", "Show touch gestures"), def = true),
        )
        "appearance" -> listOf(
            RowItem.Sec(getStringIfKorean("테마", "Theme")),
            RowItem.Cbo("theme", getStringIfKorean("테마:", "Theme:"),
                listOf("Dark", "Light", "Dracula", "Monokai", "Nord", "One Dark Pro"), "Dark"),
            RowItem.Cbo("color_scheme", getStringIfKorean("색 구성표:", "Color scheme:"),
                listOf("Default", "High contrast", "Warm", "Cool", "Sepia"), "Default"),
            RowItem.Sec(getStringIfKorean("창", "Window")),
            RowItem.Chk("win_show_menubar", getStringIfKorean("메뉴 모음 표시", "Show menu bar"), def = true),
            RowItem.Chk("win_show_toolbar", getStringIfKorean("도구 모음 표시", "Show toolbar"), def = true),
            RowItem.Chk("win_show_statusbar", getStringIfKorean("상태 표시줄 표시", "Show status bar"), def = true),
            RowItem.Chk("win_show_tabs", getStringIfKorean("탭 표시", "Show tabs"), def = true),
            RowItem.Sec(getStringIfKorean("창 제목", "Window title")),
            RowItem.Chk("win_show_project_name", getStringIfKorean("프로젝트 이름 표시", "Show project name"), def = true),
            RowItem.Chk("win_show_file_name", getStringIfKorean("파일 이름 표시", "Show file name"), def = true),
            RowItem.Chk("win_show_line_col", getStringIfKorean("줄과 열 표시", "Show line and column"), def = true),
        )
        "system_settings" -> listOf(
            RowItem.Sec(getStringIfKorean("메모리", "Memory")),
            RowItem.Cbo("mem_heap", getStringIfKorean("IDE 힙 크기:", "IDE heap size:"),
                listOf("512 MB", "1 GB", "2 GB", "4 GB", "8 GB"), "2 GB"),
            RowItem.Cbo("mem_metaspace", getStringIfKorean("메타스페이스 크기:", "Metaspace size:"),
                listOf("256 MB", "512 MB", "1 GB"), "512 MB"),
            RowItem.Sec(getStringIfKorean("파일 인코딩", "File encoding")),
            RowItem.Cbo("sys_default_encoding", getStringIfKorean("기본 인코딩:", "Default encoding:"),
                listOf("UTF-8", "UTF-16", "ISO-8859-1", "Windows-1252"), "UTF-8"),
            RowItem.Chk("sys_transparent_native", getStringIfKorean("투명한 native-to-unicode 변환 사용", "Use transparent native-to-unicode conversion"), def = false),
            RowItem.Sec(getStringIfKorean("새 파일의 인코딩", "File encodings for new files")),
            RowItem.Cbo("sys_new_file_encoding", getStringIfKorean("새 파일의 기본 인코딩:", "Default encoding for new files:"),
                listOf("UTF-8", "UTF-16", "ISO-8859-1", "Windows-1252"), "UTF-8"),
            RowItem.Sec(getStringIfKorean("줄바꿈 문자", "Line separator")),
            RowItem.Cbo("sys_line_separator", getStringIfKorean("줄바꿈 문자:", "Line separator:"),
                listOf("System default", "\n (Unix)", "\r\n (Windows)"), "System default"),
        )

        // Editor
        "ed_general" -> listOf(
            RowItem.Sec(getStringIfKorean("편집", "Editing")),
            RowItem.Chk("ed_show_line_numbers", getStringIfKorean("줄 번호 표시", "Show line numbers"), def = true),
            RowItem.Chk("ed_show_whitespace", getStringIfKorean("공백 문자 표시", "Show whitespace"), def = false),
            RowItem.Chk("ed_highlight_current", getStringIfKorean("현재 줄 강조 표시", "Highlight current line"), def = true),
            RowItem.Chk("ed_soft_wrap", getStringIfKorean("소프트 래핑", "Soft wrap lines"), def = false),
            RowItem.Sec(getStringIfKorean("스크롤", "Scrolling")),
            RowItem.Cbo("ed_scroll_lines", getStringIfKorean("기본 스크롤 양:", "Default scroll amount:"),
                listOf("1 line", "5 lines", "10 lines"), "5 lines"),
            RowItem.Chk("ed_smooth_scroll", getStringIfKorean("부드러운 스크롤", "Smooth scrolling"), def = true),
        )
        "ed_code_editing" -> listOf(
            RowItem.Chk("ed_auto_indent", getStringIfKorean("자동 들여쓰기", "Auto indent"), def = true),
            RowItem.Chk("ed_format_paste", getStringIfKorean("붙여넣을 때 포맷", "Format on paste"), def = true),
            RowItem.Chk("ed_complete_basic", getStringIfKorean("기본 완성 제안 표시", "Show basic completion suggestions"), def = true),
            RowItem.Chk("ed_complete_doc", getStringIfKorean("완성 시 문서 표시", "Show documentation on completion"), def = true),
            RowItem.Cbo("ed_completion_delay", getStringIfKorean("완성 지연 시간(ms):", "Completion delay (ms):"),
                listOf("0", "50", "100", "250"), "100"),
        )
        "ed_code_style" -> listOf(
            RowItem.Cbo("cs_language", getStringIfKorean("언어:", "Language:"), listOf("Kotlin", "Java", "XML", "Gradle"), "Kotlin"),
            RowItem.Cbo("cs_indent", getStringIfKorean("탭 크기:", "Tab size:"), listOf("2", "4", "8"), "4"),
            RowItem.Cbo("cs_continuation", getStringIfKorean("연속 들여쓰기:", "Continuation indent:"),
                listOf("4", "8", "16"), "8"),
            RowItem.Chk("cs_use_tabs", getStringIfKorean("탭 문자 사용", "Use tab characters"), def = false),
            RowItem.Chk("cs_smart_tabs", getStringIfKorean("스마트 탭", "Smart tabs"), def = true),
        )
        "ed_inspections" -> listOf(
            RowItem.Nte(getStringIfKorean("검사는 편집기와 빌드에서 실행됩니다.", "Inspections run in the editor and in the build.")),
            RowItem.Chk("insp_enabled", getStringIfKorean("검사 사용", "Enable inspections"), def = true),
            RowItem.Cbo("insp_scope", getStringIfKorean("검사 범위:", "Inspection scope:"),
                listOf("Project files", "Open files", "Modified files"), "Project files"),
            RowItem.Chk("insp_on_the_fly", getStringIfKorean("실시간 검사 실행", "Run inspections on the fly"), def = true),
        )
        "ed_file_templates" -> listOf(
            RowItem.Nte(getStringIfKorean("파일 템플릿은 새 파일의 초기 내용을 만듭니다.", "File templates create the initial content of new files.")),
            RowItem.Chk("tpl_include_date", getStringIfKorean("생성된 헤더에 날짜 포함", "Include date in generated headers"), def = false),
            RowItem.Chk("tpl_include_author", getStringIfKorean("생성된 헤더에 작성자 포함", "Include author in generated headers"), def = false),
        )
        "ed_encodings" -> listOf(
            RowItem.Cbo("enc_default", getStringIfKorean("기본 인코딩:", "Default encoding:"),
                listOf("UTF-8", "UTF-16", "ISO-8859-1"), "UTF-8"),
            RowItem.Chk("enc_bom", getStringIfKorean("BOM 자동 감지", "Detect BOM automatically"), def = true),
        )
        "ed_live_templates" -> listOf(
            RowItem.Nte(getStringIfKorean("라이브 템플릿은 약어를 코드 조각으로 확장합니다.", "Live templates expand abbreviations into code snippets.")),
            RowItem.Chk("lt_enabled", getStringIfKorean("라이브 템플릿 사용", "Enable live templates"), def = true),
            RowItem.Chk("lt_complete_on_tab", getStringIfKorean("Tab으로 확장", "Expand with Tab"), def = true),
        )
        "ed_file_types" -> listOf(
            RowItem.Nte(getStringIfKorean("파일 형식은 파일 확장자를 언어 파서에 매핑합니다.", "File types map file extensions to language parsers.")),
            RowItem.Chk("ft_detect_by_content", getStringIfKorean("내용으로 파일 형식 감지", "Detect file types by content"), def = true),
        )
        "ed_ui_tools" -> listOf(
            RowItem.Chk("uit_minimap", getStringIfKorean("편집기 미니맵 표시", "Show editor minimap"), def = false),
            RowItem.Chk("uit_breadcrumbs", getStringIfKorean("브레드크럼 표시", "Show breadcrumbs"), def = true),
            RowItem.Chk("uit_folding", getStringIfKorean("코드 접기 표시", "Show code folding"), def = true),
        )
        "ed_copyright" -> listOf(
            RowItem.Nte(getStringIfKorean("저작권 템플릿은 새 소스 파일에 삽입됩니다.", "Copyright templates are inserted into new source files.")),
            RowItem.Txt("cr_header", getStringIfKorean("저작권 헤더:", "Copyright header:"), def = "Copyright (c) MobileStudio"),
        )
        "ed_inlay_hints" -> listOf(
            RowItem.Chk("ih_parameters", getStringIfKorean("매개변수 이름 힌트 표시", "Show parameter name hints"), def = true),
            RowItem.Chk("ih_types", getStringIfKorean("타입 힌트 표시", "Show type hints"), def = false),
            RowItem.Chk("ih_chain_calls", getStringIfKorean("메서드 체인 힌트 표시", "Show method chain hints"), def = false),
        )
        "ed_emmet" -> listOf(
            RowItem.Chk("emmet_enabled", getStringIfKorean("Emmet 사용", "Enable Emmet"), def = true),
            RowItem.Cbo("emmet_theme", getStringIfKorean("Emmet 테마:", "Emmet theme:"), listOf("Default", "Inline"), "Default"),
        )
        "ed_intentions" -> listOf(
            RowItem.Chk("int_enabled", getStringIfKorean("인텐션 사용", "Enable intentions"), def = true),
            RowItem.Chk("int_show_gutter", getStringIfKorean("거터에 인텐션 아이콘 표시", "Show intention icons in the gutter"), def = true),
        )
        "ed_language_injections" -> listOf(
            RowItem.Chk("inj_enabled", getStringIfKorean("언어 삽입 사용", "Enable language injections"), def = true),
            RowItem.Chk("inj_comments", getStringIfKorean("주석에 삽입", "Inject into comments"), def = false),
        )
        "ed_live_edit" -> listOf(
            RowItem.Chk("le_enabled", getStringIfKorean("라이브 편집 사용", "Enable live edit"), def = false),
            RowItem.Cbo("le_delay", getStringIfKorean("업데이트 지연 시간(ms):", "Update delay (ms):"),
                listOf("100", "300", "500"), "300"),
        )
        "ed_natural_languages" -> listOf(
            RowItem.Cbo("nl_spell", getStringIfKorean("맞춤법 검사기:", "Spell checker:"),
                listOf("Disabled", "Typo detection only", "Typo and grammar"), "Typo detection only"),
            RowItem.Cbo("nl_dialect", getStringIfKorean("맞춤법 방언:", "Spelling dialect:"),
                listOf("American English", "British English", "Canadian English"), "American English"),
        )
        "ed_font" -> listOf(
            RowItem.Sec(getStringIfKorean("글꼴", "Font")),
            RowItem.Cbo("font_family", getStringIfKorean("글꼴:", "Font:"), listOf(
                "Monospace", "Courier New", "Consolas", "Fira Code", "JetBrains Mono",
                "Roboto Mono", "Source Code Pro", "Ubuntu Mono"), "Monospace"),
            RowItem.Cbo("font_size", getStringIfKorean("크기:", "Size:"), listOf(
                "8sp", "10sp", "12sp", "14sp", "16sp", "18sp", "20sp", "22sp", "24sp"), "14sp"),
            RowItem.Sec(getStringIfKorean("줄 간격", "Line spacing")),
            RowItem.Cbo("font_line_spacing", getStringIfKorean("줄 간격:", "Line spacing:"), listOf(
                "1.0", "1.15", "1.5", "2.0"), "1.0"),
        )
        "ed_color_scheme" -> listOf(
            RowItem.Sec(getStringIfKorean("구성표", "Scheme")),
            RowItem.Cbo("color_scheme", getStringIfKorean("구성표:", "Scheme:"), listOf(
                "Default", "Dark", "Light", "Dracula", "Monokai", "Nord", "One Dark Pro"), "Default"),
            RowItem.Sec(getStringIfKorean("색상", "Colors")),
            RowItem.Cbo("cs_gutter", getStringIfKorean("거터:", "Gutter:"), listOf(
                "#2B2B2B", "#1E1E1E", "#333333", "#000000"), "#2B2B2B"),
            RowItem.Cbo("cs_line_numbers", getStringIfKorean("줄 번호:", "Line numbers:"), listOf(
                "#858585", "#FFFFFF", "#000000", "#FF8888"), "#858585"),
            RowItem.Cbo("cs_selection", getStringIfKorean("선택 영역:", "Selection:"), listOf(
                "#3A3A3A", "#FFFFFF", "#0000FF", "#FF0000"), "#3A3A3A"),
        )
        "ed_copyright" -> listOf(
            RowItem.Sec(getStringIfKorean("저작권", "Copyright")),
            RowItem.Nte(getStringIfKorean("저작권 템플릿은 새 소스 파일에 삽입됩니다.", "Copyright templates are inserted into new source files.")),
            RowItem.Txt("cr_header", getStringIfKorean("저작권 헤더:", "Copyright header:"), def = "Copyright (c) MobileStudio"),
            RowItem.Chk("cr_update_year", getStringIfKorean("연도 자동 업데이트", "Update year automatically"), def = true),
        )
        "ed_inlay_hints" -> listOf(
            RowItem.Sec(getStringIfKorean("인레이 힌트", "Inlay hints")),
            RowItem.Chk("ih_parameters", getStringIfKorean("매개변수 이름 힌트 표시", "Show parameter name hints"), def = true),
            RowItem.Chk("ih_types", getStringIfKorean("타입 힌트 표시", "Show type hints"), def = false),
            RowItem.Chk("ih_chain_calls", getStringIfKorean("메서드 체인 힌트 표시", "Show method chain hints"), def = false),
            RowItem.Sec(getStringIfKorean("제외된 파일 및 폴더", "Excluded files and folders")),
            RowItem.Nte(getStringIfKorean("여기에 나열된 파일과 폴더에는 인레이 힌트가 표시되지 않습니다.", "Files and folders listed here will not show inlay hints.")),
        )

        // Version Control
        "vc_changelists" -> listOf(
            RowItem.Chk("vc_single_changelist", getStringIfKorean("단일 변경 목록 사용", "Use a single changelist"), def = true),
            RowItem.Chk("vc_auto_changelist", getStringIfKorean("변경 목록 자동 생성", "Create changelists automatically"), def = false),
        )
        "vc_commit" -> listOf(
            RowItem.Chk("vc_show_unversioned", getStringIfKorean("버전 관리되지 않는 파일 표시", "Show unversioned files"), def = true),
            RowItem.Chk("vc_reformat", getStringIfKorean("커밋 전 코드 재포맷", "Reformat code before committing"), def = false),
            RowItem.Chk("vc_optimize_imports", getStringIfKorean("커밋 전 가져오기 최적화", "Optimize imports before committing"), def = false),
            RowItem.Cbo("vc_commit_order", getStringIfKorean("파일 정렬 기준:", "Order files by:"),
                listOf("Default", "Name", "Path"), "Default"),
        )
        "vc_confirmation" -> listOf(
            RowItem.Cbo("vc_add", getStringIfKorean("파일 추가 시:", "When adding a file:"),
                listOf("Ask", "Add silently", "Do not add"), "Ask"),
            RowItem.Cbo("vc_remove", getStringIfKorean("파일 삭제 시:", "When deleting a file:"),
                listOf("Ask", "Delete silently", "Do not delete"), "Ask"),
        )
        "vc_directory_mappings" -> listOf(
            RowItem.Nte(getStringIfKorean("디렉터리 매핑은 프로젝트 디렉터리를 저장소와 연결합니다.", "Directory mappings associate project directories with repositories.")),
            RowItem.Chk("vc_auto_map", getStringIfKorean("저장소 루트 자동 감지", "Auto-detect repository roots"), def = true),
        )
        "vc_file_status_colors" -> listOf(
            RowItem.Chk("vc_colors", getStringIfKorean("파일 상태 색상 표시", "Show file status colors"), def = true),
            RowItem.Cbo("vc_modified", getStringIfKorean("수정됨:", "Modified:"), listOf("#1E88E5", "#43A047", "#FB8C00"), "#1E88E5"),
            RowItem.Cbo("vc_added", getStringIfKorean("추가됨:", "Added:"), listOf("#43A047", "#1E88E5", "#8E24AA"), "#43A047"),
        )
        "vc_issue_navigation" -> listOf(
            RowItem.Nte(getStringIfKorean("이슈 탐색은 커밋 메시지를 이슈 트래커와 연결합니다.", "Issue navigation links commit messages to your tracker.")),
            RowItem.Txt("vc_issue_url", getStringIfKorean("이슈 URL 패턴:", "Issue URL pattern:"), def = ""),
        )
        "vc_shelf" -> listOf(
            RowItem.Chk("vc_shelf_enabled", getStringIfKorean("Shelf 사용", "Enable shelf"), def = true),
            RowItem.Cbo("vc_shelf_format", getStringIfKorean("Shelf 형식:", "Shelf format:"),
                listOf("Patch", "Working tree"), "Patch"),
        )
        "vc_github" -> listOf(
            RowItem.Nte(getStringIfKorean("GitHub 연동을 위해서는 설정 > 백업 및 동기화에서 계정이 필요합니다.", "GitHub integration requires an account in Settings > Backup and Sync.")),
            RowItem.Chk("gh_enabled", getStringIfKorean("GitHub 연동 사용", "Enable GitHub integration"), def = false),
        )
        "vc_gitlab" -> listOf(
            RowItem.Nte(getStringIfKorean("GitLab 연동은 병합 요청 워크플로에 사용할 수 있습니다.", "GitLab integration is available for merge request workflows.")),
            RowItem.Chk("gl_enabled", getStringIfKorean("GitLab 연동 사용", "Enable GitLab integration"), def = false),
        )
        "vc_mercurial" -> listOf(
            RowItem.Nte(getStringIfKorean("이 빌드에는 Mercurial 지원이 포함되어 있지 않습니다.", "Mercurial support is not bundled with this build.")),
        )
        "vc_perforce" -> listOf(
            RowItem.Nte(getStringIfKorean("이 빌드에는 Perforce 지원이 포함되어 있지 않습니다.", "Perforce support is not bundled with this build.")),
        )
        "vc_subversion" -> listOf(
            RowItem.Nte(getStringIfKorean("이 빌드에는 Subversion 지원이 포함되어 있지 않습니다.", "Subversion support is not bundled with this build.")),
        )
        "vc_mercurial" -> listOf(
            RowItem.Nte(getStringIfKorean("이 빌드에는 Mercurial 지원이 포함되어 있지 않습니다.", "Mercurial support is not bundled with this build.")),
        )
        "vc_perforce" -> listOf(
            RowItem.Nte(getStringIfKorean("이 빌드에는 Perforce 지원이 포함되어 있지 않습니다.", "Perforce support is not bundled with this build.")),
        )

        // Build, Execution, Deployment
        "b_coverage" -> listOf(
            RowItem.Cbo("cov_engine", getStringIfKorean("커버리지 엔진:", "Coverage engine:"),
                listOf("JaCoCo", "IntelliJ"), "JaCoCo"),
            RowItem.Chk("cov_enabled", getStringIfKorean("커버리지 사용", "Enable coverage"), def = false),
        )
        "b_debugger" -> listOf(
            RowItem.Chk("dbg_attach_auto", getStringIfKorean("디버거 자동 연결", "Auto-attach debugger"), def = false),
            RowItem.Cbo("dbg_timeout", getStringIfKorean("연결 제한 시간(s):", "Connection timeout (s):"),
                listOf("5", "10", "30"), "10"),
            RowItem.Chk("dbg_hotswap", getStringIfKorean("편집 시 핫스왑 허용", "Allow hot swap on edit"), def = true),
        )
        "b_deployment" -> listOf(
            RowItem.Cbo("dep_target", getStringIfKorean("기본 배포 대상:", "Default deployment target:"),
                listOf("Same as selected device", "Emulator", "USB device"), "Same as selected device"),
            RowItem.Chk("dep_install", getStringIfKorean("배포 시 자동 설치", "Install automatically on deploy"), def = true),
        )
        "b_gradle_android_compiler" -> listOf(
            RowItem.Chk("gac_parallel", getStringIfKorean("병렬로 빌드", "Build in parallel"), def = true),
            RowItem.Chk("gac_cache", getStringIfKorean("Gradle 빌드 캐시 사용", "Use Gradle build cache"), def = true),
            RowItem.Cbo("gac_console", getStringIfKorean("콘솔:", "Console:"),
                listOf("plain", "console", "rich"), "plain"),
        )
        "b_remote_repos" -> listOf(
            RowItem.Nte(getStringIfKorean("원격 jar 저장소는 프로젝트 빌드 스크립트에 선언됩니다.", "Remote jar repositories are declared in the project build scripts.")),
            RowItem.Chk("repo_offline", getStringIfKorean("오프라인 모드", "Offline mode"), def = false),
        )
        "b_tools" -> listOf(
            RowItem.Sec("Gradle"),
            RowItem.Chk("gradle_daemon", getStringIfKorean("Gradle 데몬 사용", "Enable Gradle daemon"), def = true),
            RowItem.Chk("gradle_parallel", getStringIfKorean("병렬로 빌드", "Build in parallel"), def = true),
            RowItem.Chk("gradle_cache", getStringIfKorean("Gradle 빌드 캐시 사용", "Use Gradle build cache"), def = true),
            RowItem.Chk("gradle_verbose", getStringIfKorean("자세한 출력 표시", "Verbose output"), def = false),
            RowItem.Sec(getStringIfKorean("메모리", "Memory")),
            RowItem.Cbo("gradle_heap", getStringIfKorean("Gradle 힙 크기:", "Gradle heap size:"),
                listOf("512 MB", "1 GB", "2 GB", "4 GB", "8 GB"), "2 GB"),
            RowItem.Cbo("gradle_metaspace", getStringIfKorean("Gradle 메타스페이스:", "Gradle metaspace:"),
                listOf("256 MB", "512 MB", "1 GB"), "512 MB"),
            RowItem.Cbo("kotlin_heap", getStringIfKorean("Kotlin 힙 크기:", "Kotlin heap size:"),
                listOf("512 MB", "1 GB", "2 GB"), "1 GB"),
            RowItem.Cbo("kotlin_metaspace", getStringIfKorean("Kotlin 메타스페이스:", "Kotlin metaspace:"),
                listOf("256 MB", "512 MB"), "512 MB"),
            RowItem.Sec(getStringIfKorean("워커 및 스레드", "Workers & Threads")),
            RowItem.Cbo("max_workers", getStringIfKorean("최대 워커 수:", "Max workers:"),
                listOf("1", "2", "4", "8", "16"), "4"),
            RowItem.Chk("parallel", getStringIfKorean("병렬 실행", "Parallel execution"), def = true),
            RowItem.Sec(getStringIfKorean("VFS 및 콘솔", "VFS & Console")),
            RowItem.Chk("vfs_watch", getStringIfKorean("VFS 감시 사용", "Enable VFS watch"), def = false),
            RowItem.Cbo("console", getStringIfKorean("콘솔:", "Console:"), listOf("plain", "console", "rich"), "plain"),
            RowItem.Sec(getStringIfKorean("사용자 지정 JVM 인수", "Custom JVM Args")),
            RowItem.Txt("custom_args", getStringIfKorean("사용자 지정 Gradle JVM 인수:", "Custom Gradle JVM args:"), def = ""),
        )

        // Languages & Frameworks
        "l_mermaid" -> listOf(
            RowItem.Cbo("mm_theme", getStringIfKorean("테마:", "Theme:"),
                listOf("Follow IDE", "Light", "Dark", "Neutral", "Forest"), "Follow IDE"),
        )
        "kotlin_gradle" -> listOf(
            RowItem.Chk("kg_apply_kts", getStringIfKorean("Kotlin 스크립트 설정을 .kts 파일에 적용", "Apply Kotlin script settings to .kts files"), def = true),
            RowItem.Chk("kg_auto_sync", getStringIfKorean("Gradle 변경 시 자동 동기화", "Auto-sync on Gradle change"), def = true),
        )
        "kotlin_style" -> listOf(
            RowItem.Cbo("ks_indent", getStringIfKorean("탭 크기:", "Tab size:"), listOf("2", "4", "8"), "4"),
            RowItem.Cbo("ks_continuation", getStringIfKorean("연속 들여쓰기:", "Continuation indent:"),
                listOf("4", "8", "16"), "8"),
            RowItem.Chk("ks_chain_wrap", getStringIfKorean("메서드 체인 줄바꿈:", "Method chain wrap:"), def = false),
        )
        "experimental" -> listOf(
            RowItem.Nte(getStringIfKorean("실험적 기능은 향후 빌드에서 변경되거나 제거될 수 있습니다.", "Experimental features may change or be removed in future builds.")),
            RowItem.Chk("exp_editor_2", getStringIfKorean("차세대 편집기", "Next-generation editor"), def = false),
            RowItem.Chk("exp_compose_preview", getStringIfKorean("Compose 미리보기 v2", "Compose preview v2"), def = false),
            RowItem.Chk("exp_background_ai", getStringIfKorean("백그라운드 AI 서비스", "Background AI service"), def = true),
        )
        "studio_labs" -> listOf(
            RowItem.Nte(getStringIfKorean("Studio Labs는 옵트인 프로토타입을 수집합니다. 데이터는 기기를 벗어나지 않습니다.", "Studio Labs collects opt-in prototypes. No data leaves the device.")),
            RowItem.Chk("labs_enabled", getStringIfKorean("Studio Labs 기능 사용", "Enable Studio Labs features"), def = false),
        )
        "advanced" -> listOf(
            RowItem.Sec(getStringIfKorean("성능", "Performance")),
            RowItem.Chk("advanced_disable_animations", getStringIfKorean("UI 애니메이션 사용 안 함", "Disable UI animations"), def = false),
            RowItem.Chk("advanced_disable_shadows", getStringIfKorean("그림자 사용 안 함", "Disable shadows"), def = false),
            RowItem.Cbo("advanced_thread_priority", getStringIfKorean("스레드 우선순위:", "Thread priority:"),
                listOf("Low", "Normal", "High"), "Normal"),
            RowItem.Sec(getStringIfKorean("네트워크", "Network")),
            RowItem.Chk("advanced_http2", getStringIfKorean("HTTP/2 사용", "Use HTTP/2"), def = true),
            RowItem.Chk("advanced_disable_cache", getStringIfKorean("HTTP 캐시 사용 안 함", "Disable HTTP cache"), def = false),
            RowItem.Cbo("advanced_timeout", getStringIfKorean("연결 제한 시간(s):", "Connection timeout (s):"),
                listOf("5", "10", "30", "60"), "30"),
            RowItem.Sec(getStringIfKorean("로깅", "Logging")),
            RowItem.Cbo("advanced_log_level", getStringIfKorean("로그 수준:", "Log level:"),
                listOf("Verbose", "Debug", "Info", "Warn", "Error"), "Info"),
            RowItem.Chk("advanced_log_timestamps", getStringIfKorean("로그에 타임스탬프 표시", "Show timestamps in logs"), def = true),
        )

        // Tools > Terminal
        "terminal" -> listOf(
            RowItem.Sec(getStringIfKorean("셸", "Shell")),
            RowItem.Chk("term_confirm_exit", getStringIfKorean("종료 시 확인", "Confirm on exit"), def = true),
            RowItem.Chk("term_copy_on_select", getStringIfKorean("선택 시 복사", "Copy on selection"), def = false),
            RowItem.Chk("term_paste_on_middle", getStringIfKorean("가운데 클릭으로 붙여넣기", "Paste on middle click"), def = false),
            RowItem.Chk(
                "term_translate_messages",
                getStringIfKorean(
                    "셸 메시지 번역 (No such file or directory → 그런 파일이나 디렉터리가 없습니다)",
                    "Translate shell messages (No such file or directory → localized)",
                ),
                def = true,
            ),
            RowItem.Sec(getStringIfKorean("모양", "Appearance")),
            RowItem.Cbo("term_scheme", getStringIfKorean("색 구성표:", "Color scheme:"),
                listOf("Darcula", "Dark", "Light"), "Darcula"),
            RowItem.Cbo("term_font_size", getStringIfKorean("글꼴 크기:", "Font size:"),
                listOf("10sp", "12sp", "14sp", "16sp", "18sp"), "14sp"),
            RowItem.Chk("term_scrollback", getStringIfKorean("스크롤백 저장", "Save scrollback"), def = true),
        )

        // Tools > Logcat
        "logcat" -> listOf(
            RowItem.Chk("logcat_show_timestamp", getStringIfKorean("타임스탬프 표시", "Show timestamps"), def = true),
            RowItem.Chk("logcat_show_level", getStringIfKorean("로그 수준 표시", "Show log level"), def = true),
            RowItem.Cbo("logcat_level", getStringIfKorean("최소 수준:", "Minimum level:"),
                listOf("Verbose", "Debug", "Info", "Warn", "Error"), "Verbose"),
            RowItem.Chk("logcat_filter_app", getStringIfKorean("앱별 필터", "Filter by app"), def = true),
            RowItem.Txt("logcat_filter_text", getStringIfKorean("필터 텍스트:", "Filter text:"), def = ""),
        )

        // Tools > Emulator
        "emulator" -> listOf(
            RowItem.Chk("emu_quick_boot", getStringIfKorean("빠른 부팅", "Quick boot"), def = true),
            RowItem.Chk("emu_snapshot", getStringIfKorean("스냅샷 저장", "Save snapshots"), def = true),
            RowItem.Cbo("emu_network", getStringIfKorean("네트워크:", "Network:"),
                listOf("NAT", "Bridged", "Host-only"), "NAT"),
            RowItem.Txt("emu_avd", getStringIfKorean("기본 AVD:", "Default AVD:"), def = ""),
        )

        // Tools > Database Inspector
        "database_inspector" -> listOf(
            RowItem.Chk("db_auto_connect", getStringIfKorean("열 때 자동 연결", "Auto-connect on open"), def = true),
            RowItem.Chk("db_show_system", getStringIfKorean("시스템 테이블 표시", "Show system tables"), def = false),
            RowItem.Cbo("db_limit", getStringIfKorean("행 제한:", "Row limit:"),
                listOf("100", "500", "1000", "5000"), "500"),
        )

        // Tools > Layout Inspector
        "layout_inspector" -> listOf(
            RowItem.Chk("li_live_updates", getStringIfKorean("실시간 업데이트", "Live updates"), def = true),
            RowItem.Chk("li_show_attrs", getStringIfKorean("속성 표시", "Show attributes"), def = true),
            RowItem.Chk("li_show_ids", getStringIfKorean("리소스 ID 표시", "Show resource IDs"), def = false),
        )

        // Tools > Diff & Merge
        "diff_merge" -> listOf(
            RowItem.Cbo("diff_tool", getStringIfKorean("외부 diff 도구:", "External diff tool:"),
                listOf("Internal", "Meld", "KDiff3", "WinMerge"), "Internal"),
            RowItem.Chk("diff_ignore_ws", getStringIfKorean("공백 무시", "Ignore whitespace"), def = false),
            RowItem.Chk("diff_ignore_case", getStringIfKorean("대소문자 무시", "Ignore case"), def = false),
        )

        // Tools > CSV Formats
        "csv_formats" -> listOf(
            RowItem.Cbo("csv_separator", getStringIfKorean("구분 기호:", "Separator:"),
                listOf("Comma", "Tab", "Semicolon", "Space"), "Comma"),
            RowItem.Cbo("csv_quote", getStringIfKorean("따옴표 문자:", "Quote character:"),
                listOf("\"", "'", "None"), "\""),
            RowItem.Chk("csv_first_row_header", getStringIfKorean("첫 행을 헤더로 사용", "First row is header"), def = true),
        )

        // Tools > Actions on Save
        "actions_on_save" -> listOf(
            RowItem.Chk("aos_reformat", getStringIfKorean("코드 재포맷", "Reformat code"), def = false),
            RowItem.Chk("aos_optimize_imports", getStringIfKorean("가져오기 최적화", "Optimize imports"), def = false),
            RowItem.Chk("aos_run_inspections", getStringIfKorean("검사 실행", "Run inspections"), def = false),
        )

        // Tools > App Links Assistant
        "app_links" -> listOf(
            RowItem.Chk("al_auto_verify", getStringIfKorean("링크 자동 확인", "Auto-verify links"), def = true),
            RowItem.Txt("al_domain", getStringIfKorean("도메인:", "Domain:"), def = ""),
            RowItem.Txt("al_path", getStringIfKorean("경로 접두사:", "Path prefix:"), def = ""),
        )

        // Tools > Google Accounts
        "google_accounts" -> listOf(
            RowItem.Nte(getStringIfKorean("클라우드 서비스와 게시를 위한 Google 계정입니다.", "Google accounts for cloud services and publishing.")),
            RowItem.Chk("ga_sync", getStringIfKorean("Google과 동기화", "Sync with Google"), def = false),
            RowItem.Txt("ga_account", getStringIfKorean("계정 이메일:", "Account email:"), def = ""),
        )

        // Tools > Gradle Declarative Focus
        "gradle_decl_focus" -> listOf(
            RowItem.Chk("gdf_enabled", getStringIfKorean("선언적 포커스 사용", "Enable declarative focus"), def = true),
            RowItem.Cbo("gdf_scope", getStringIfKorean("포커스 범위:", "Focus scope:"),
                listOf("Project", "Module", "File"), "Project"),
        )

        // Tools > Screenshots & Screen Recordings
        "screenshots_recordings" -> listOf(
            RowItem.Cbo("sr_format", getStringIfKorean("스크린샷 형식:", "Screenshot format:"),
                listOf("PNG", "JPEG", "WebP"), "PNG"),
            RowItem.Cbo("sr_quality", getStringIfKorean("품질:", "Quality:"),
                listOf("Low", "Medium", "High", "Lossless"), "High"),
            RowItem.Chk("sr_show_cursor", getStringIfKorean("커서 표시", "Show cursor"), def = false),
        )

        // Languages & Frameworks > Data Editor
        "data_editor" -> listOf(
            RowItem.Chk("de_auto_save", getStringIfKorean("변경 사항 자동 저장", "Auto-save changes"), def = false),
            RowItem.Chk("de_show_null", getStringIfKorean("null 값 표시", "Show null values"), def = true),
            RowItem.Cbo("de_page_size", getStringIfKorean("페이지 크기:", "Page size:"),
                listOf("50", "100", "200", "500"), "100"),
        )

        else -> listOf(
            RowItem.Nte(
                getStringIfKorean(
                    "이 페이지에는 이 빌드에서 구성할 수 있는 옵션이 없습니다. 설정은 다른 IDE 환경설정과 함께 저장됩니다.",
                    "This page has no configurable options in this build. Settings for it are " +
                        "stored with the rest of the IDE preferences.",
                ),
            ),
        )
    }

    // ------------------------------------------------------------
    // Help / Export / Import dialogs
    // ------------------------------------------------------------
    private fun showHelpDialog(page: SPage?) {
        val title = page?.label ?: getStringIfKorean("설정", "Settings")
        val body = buildString {
            appendLine(title)
            appendLine()
            if (page != null && page.desc.isNotBlank()) {
                appendLine(page.desc)
                appendLine()
            }
            appendLine(getStringIfKorean("왼쪽 트리에서 설정을 찾아보세요. 검색창으로 트리를 필터링할 수 있습니다.", "Use the tree on the left to browse settings. The search box filters the tree."))
            appendLine(getStringIfKorean("핀 아이콘은 해당 페이지를 시작 페이지로 표시합니다.", "The pin icon marks a page as your start page."))
            appendLine(getStringIfKorean("변경 사항은 적용 또는 확인을 누를 때까지 임시 저장되며, 취소하면 폐기됩니다.", "Changes are staged until you press Apply or OK; Cancel discards them."))
        }
        AlertDialog.Builder(host)
            .setTitle(getStringIfKorean("설정 도움말", "Settings Help"))
            .setMessage(body)
            .setPositiveButton(getStringIfKorean("확인", "OK"), null)
            .show()
    }

    private fun showExportSettingsDialog() {
        val all = prefs.all
        val sb = StringBuilder()
        all.entries.sortedBy { it.key }.forEach { (k, v) ->
            sb.append("$k=$v\n")
        }
        if (sb.isEmpty()) sb.append(getStringIfKorean("(저장된 설정이 없습니다)", "(no settings stored yet)"))
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val scroll = ScrollView(this)
        val tv = TextView(this).apply {
            text = sb.toString()
            textSize = 12f
            setTypeface(Typeface.MONOSPACE)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setTextColor(0xFFE6E6E6.toInt())
            setBackgroundColor(0xFF1E1E22.toInt())
            setTextIsSelectable(true)
        }
        scroll.addView(tv)
        AlertDialog.Builder(host)
            .setTitle(getStringIfKorean("설정 내보내기", "Export Settings"))
            .setMessage(getStringIfKorean("아래 설정을 복사하여 파일로 저장하세요.", "Copy the settings below and save them to a file."))
            .setView(scroll)
            .setPositiveButton(getStringIfKorean("확인", "OK"), null)
            .show()
    }

    private fun showImportSettingsDialog() {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val input = EditText(this).apply {
            hint = getStringIfKorean("설정 붙여넣기 (한 줄에 key=value)", "Paste settings (key=value per line)")
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setMinLines(6)
        }
        AlertDialog.Builder(host)
            .setTitle(getStringIfKorean("설정 가져오기", "Import Settings"))
            .setMessage(getStringIfKorean("내보낸 설정을 붙여넣으세요. 한 줄에 key=value 쌍 하나씩 입력합니다.", "Paste exported settings, one key=value pair per line."))
            .setView(input)
            .setPositiveButton(getStringIfKorean("가져오기", "Import")) { _, _ ->
                val text = input.text.toString().trim()
                if (text.isBlank()) return@setPositiveButton
                val editor = prefs.edit()
                var count = 0
                for (line in text.lines()) {
                    val idx = line.indexOf('=')
                    if (idx > 0) {
                        val key = line.substring(0, idx).trim()
                        val value = line.substring(idx + 1).trim()
                        when (value) {
                            "true" -> editor.putBoolean(key, true)
                            "false" -> editor.putBoolean(key, false)
                            else -> {
                                val intVal = value.toIntOrNull()
                                when {
                                    intVal != null -> editor.putInt(key, intVal)
                                    value == "true" || value == "false" -> editor.putBoolean(key, value.toBoolean())
                                    else -> editor.putString(key, value)
                                }
                            }
                        }
                        count++
                    }
                }
                editor.apply()
                toast(getStringIfKorean("설정 ${count}개를 가져왔습니다", "Imported $count settings"))
            }
            .setNegativeButton(getStringIfKorean("취소", "Cancel"), null)
            .show()
    }
}

// ------------------------------------------------------------
// Theme
// ------------------------------------------------------------
@Composable
internal fun MobileStudioTheme(content: @Composable () -> Unit) {
    // Re-resolve the shared palette on every composition (the theme revision is
    // observed by ThemeManager.ProvideTheme wrapping this screen) so the
    // settings window follows the user's selected Light/Dracula/Nord theme.
    val context = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.remember(ThemeManager.themeRevision()) {
        val p = UiTheme.resolve(context)
        Palette.bg = Color(p.bg)
        Palette.panel = Color(p.surface)
        Palette.titleBar = Color(p.surface2)
        Palette.titleText = Color(p.textSoft)
        Palette.fieldBg = Color(p.surface2)
        Palette.border = Color(p.border)
        Palette.divider = Color(p.divider)
        Palette.selection = Color(p.selection)
        Palette.link = Color(p.accent)
        Palette.onAccent = Color(p.onAccent)
        Palette.okBlue = Color(p.info)
        Palette.text = Color(p.text)
        Palette.dimText = Color(p.muted)
        Palette.desc = Color(p.textSoft)
        Palette.disabledText = Color(p.disabled)
        Palette.success = Color(p.success)
        Palette.error = Color(p.error)
    }
    MaterialTheme(
        colorScheme = if (UiTheme.resolve(context).isDark) darkColorScheme(
            primary = Palette.link,
            onPrimary = Palette.onAccent,
            surface = Palette.bg,
            background = Palette.bg,
            onSurface = Palette.text,
            onBackground = Palette.text,
        ) else lightColorScheme(
            primary = Palette.link,
            onPrimary = Palette.onAccent,
            surface = Palette.bg,
            background = Palette.bg,
            onSurface = Palette.text,
            onBackground = Palette.text,
        ),
        content = content,
    )
}

// ------------------------------------------------------------
// Palette (fixed dark theme matching the reference screenshots)
// ------------------------------------------------------------
internal object Palette {
    var bg = Color(0xFF2B2B2B)
    var panel = Color(0xFF3C3F41)
    var titleBar = Color(0xFF3C3F41)
    var titleText = Color(0xFFBBBBBB)
    var fieldBg = Color(0xFF45494A)
    var border = Color(0xFF5E6060)
    var divider = Color(0xFF5A5A5A)
    var selection = Color(0xFF2F6CC4)
    var link = Color(0xFF6BA5F0)
    var onAccent = Color(0xFFFFFFFF)
    var okBlue = Color(0xFF3B78C9)
    var text = Color(0xFFDDDDDD)
    var dimText = Color(0xFF9A9A9A)
    var desc = Color(0xFFB0B0B0)
    var disabledText = Color(0xFF777777)
    var success = Color(0xFF57965C)
    var error = Color(0xFFF75464)
}

/** Preference key holding the last visited settings page. */
internal const val KEY_LAST_PAGE = "settings_last_page"

/** Draft key prefix for values committed into BuildToolsConfig. */
private const val BTC_PREFIX = "btc:"
