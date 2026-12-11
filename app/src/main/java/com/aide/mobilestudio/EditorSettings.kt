package com.aide.mobilestudio

import android.content.Context
import android.content.SharedPreferences

/**
 * Central, typed reader for the `mobilestudio_settings` preferences — the
 * store every SettingsActivity toggle writes to.
 *
 * Before this bridge existed 175 of 184 settings were saved and never read
 * anywhere: the options rendered in the UI but had no effect. Each feature
 * now reads its values here so a toggle changes real behaviour.
 *
 * SharedPreferences are cached in memory by the framework, so reads inside
 * onDraw/loops are cheap. Writes from SettingsActivity become visible to any
 * reader that calls into this object afterwards — no restart required.
 */
object EditorSettings {

    private const val PREFS = "mobilestudio_settings"

    /**
     * Application context captured by [MobileStudioApp] at startup so
     * context-free code paths (HTTP transports, downloaders) can read
     * settings without threading a Context parameter through every caller.
     */
    @Volatile
    private var appContext: Context? = null

    fun init(context: Context) { appContext = context.applicationContext }

    private fun anyContext(): Context =
        appContext ?: throw IllegalStateException("EditorSettings.init(app) not called")

    fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun bool(context: Context, key: String, def: Boolean): Boolean {
        val v = prefs(context).all[key] ?: return def
        return when (v) {
            is Boolean -> v
            is String -> v.equals("true", ignoreCase = true) || v == "1"
            is Long -> v != 0L            // SharedPreferencesImpl stores ints as Long
            is Int -> v != 0
            else -> def
        }
    }

    /**
     * Type-tolerant int reader. Some combo rows store "14sp" instead of a
     * plain Int (terminal font size does), and getInt() would throw a
     * ClassCastException on those values — the setting saved but never took
     * effect, or crashed the pane that read it.
     */
    fun int(context: Context, key: String, def: Int): Int {
        val v = prefs(context).all[key] ?: return def
        return when (v) {
            is Number -> v.toInt()
            is String -> v.toIntOrNull()
                ?: (v.removeSuffix("sp").removeSuffix("pt").trim().toIntOrNull() ?: def)
            else -> def
        }
    }

    fun str(context: Context, key: String, def: String): String =
        prefs(context).getString(key, null) ?: def

    // Context-free readers (use the captured app context).
    fun boolR(key: String, def: Boolean): Boolean = bool(anyContext(), key, def)
    fun intR(key: String, def: Int): Int = int(anyContext(), key, def)
    fun strR(key: String, def: String): String = str(anyContext(), key, def)

    fun http2Enabled(): Boolean = boolR("advanced_http2", true)
    fun advancedTimeoutSec(): Int = intR("advanced_timeout", 30).coerceIn(5, 600)
    fun threadPriorityName(): String = strR("advanced_thread_priority", "Normal")

    // ------------------------------------------------------------- editor

    fun showLineNumbers(c: Context): Boolean = bool(c, "ed_show_line_numbers", true)
    fun highlightCurrentLine(c: Context): Boolean = bool(c, "ed_highlight_current", true)
    fun softWrap(c: Context): Boolean = bool(c, "ed_soft_wrap", false)
    fun showWhitespace(c: Context): Boolean = bool(c, "ed_show_whitespace", false)
    fun autoIndent(c: Context): Boolean = bool(c, "ed_auto_indent", true)
    fun smoothScroll(c: Context): Boolean = bool(c, "ed_smooth_scroll", true)
    fun formatPaste(c: Context): Boolean = bool(c, "ed_format_paste", false)
    fun scrollLines(c: Context): Int = int(c, "ed_scroll_lines", 3)
    fun completionDelayMs(c: Context): Int = int(c, "ed_completion_delay", 200)
    fun autoSaveDelaySec(c: Context): Int = int(c, "de_auto_save", 1).coerceIn(0, 60)
    fun fontSizeSp(c: Context): Float =
        str(c, "font_size", "14sp").removeSuffix("sp").toFloatOrNull() ?: 14f
    fun lineSpacing(c: Context): Float =
        str(c, "font_line_spacing", "1.0").toFloatOrNull() ?: 1.0f

    // ----------------------------------------------------------- terminal

    fun terminalFontSize(c: Context): Int = int(c, "term_font_size", 12).coerceIn(8, 28)
    fun terminalScrollback(c: Context): Int = int(c, "term_scrollback", 2_000).coerceIn(100, 100_000)
    fun terminalScheme(c: Context): String = str(c, "term_scheme", "Default")
    fun terminalConfirmExit(c: Context): Boolean = bool(c, "term_confirm_exit", false)
    fun terminalCopyOnSelect(c: Context): Boolean = bool(c, "term_copy_on_select", false)
    /** Ubuntu-style translation of common shell messages in the terminal pane. */
    fun shellTranslateMessages(c: Context): Boolean = bool(c, "term_translate_messages", true)
    fun terminalPasteOnMiddle(c: Context): Boolean = bool(c, "term_paste_on_middle", false)

    /** Terminal palette override per `term_scheme`. (bg, text) as #RRGGBB. */
    fun terminalColors(c: Context): Pair<String, String> = when (terminalScheme(c)) {
        "High Contrast" -> "#000000" to "#FFFFFF"
        "Solarized" -> "#002B36" to "#93A1A1"
        "Light" -> "#FFFFFF" to "#202124"
        else -> "" to "" // fall through to the IDE palette
    }

    // ------------------------------------------------------------ logcat

    fun logcatLevel(c: Context): String = str(c, "logcat_level", "V")
    fun logcatFilterText(c: Context): String = str(c, "logcat_filter_text", "")
    fun logcatFilterApp(c: Context): String = str(c, "logcat_filter_app", "")
    fun logcatShowTimestamp(c: Context): Boolean = bool(c, "logcat_show_timestamp", true)
    fun logcatShowLevel(c: Context): Boolean = bool(c, "logcat_show_level", true)

    // ------------------------------------------------------- window chrome

    fun winShowTabs(c: Context): Boolean = bool(c, "win_show_tabs", true)
    fun winShowToolbar(c: Context): Boolean = bool(c, "win_show_toolbar", true)
    fun winShowStatusbar(c: Context): Boolean = bool(c, "win_show_statusbar", true)
    fun winShowMenubar(c: Context): Boolean = bool(c, "win_show_menubar", true)
    fun winShowProjectName(c: Context): Boolean = bool(c, "win_show_project_name", true)
    fun winShowFileName(c: Context): Boolean = bool(c, "win_show_file_name", true)
    fun winShowLineCol(c: Context): Boolean = bool(c, "win_show_line_col", true)

    // ------------------------------------------------------ editor extras

    fun completeBasic(c: Context): Boolean = bool(c, "ed_complete_basic", true)
    fun completeDoc(c: Context): Boolean = bool(c, "ed_complete_doc", true)
    fun folding(c: Context): Boolean = bool(c, "uit_folding", true)
    fun breadcrumbs(c: Context): Boolean = bool(c, "uit_breadcrumbs", false)
    fun minimap(c: Context): Boolean = bool(c, "uit_minimap", false)

    // -------------------------------------------------------- system/enc

    fun defaultEncoding(c: Context): String = str(c, "enc_default", "UTF-8")
    fun systemDefaultEncoding(c: Context): String = str(c, "sys_default_encoding", "UTF-8")
    fun newFileEncoding(c: Context): String = str(c, "sys_new_file_encoding", "UTF-8")
    fun bom(c: Context): Boolean = bool(c, "enc_bom", false)
    fun lineSeparator(c: Context): String = str(c, "sys_line_separator", "\n")
    fun transparentNative(c: Context): Boolean = bool(c, "sys_transparent_native", true)
    fun fileDetectByContent(c: Context): Boolean = bool(c, "ft_detect_by_content", false)

    // ------------------------------------------------------ notifications

    fun notifySound(c: Context): Boolean = bool(c, "notify_sound", false)
    fun notifyBalloon(c: Context): Boolean = bool(c, "notify_balloon", true)
    fun notifyNonModal(c: Context): Boolean = bool(c, "notify_non_modal", true)
    fun notifyDuration(c: Context): Int = int(c, "notify_duration", 2).coerceIn(1, 10)

    // ---------------------------------------------------------- advanced

    fun disableAnimations(c: Context): Boolean = bool(c, "advanced_disable_animations", false)
    fun disableShadows(c: Context): Boolean = bool(c, "advanced_disable_shadows", false)
    fun disableCache(c: Context): Boolean = bool(c, "advanced_disable_cache", false)
    fun http2(c: Context): Boolean = bool(c, "advanced_http2", true)
    fun threadPriority(c: Context): String = str(c, "advanced_thread_priority", "Normal")
    fun advancedTimeout(c: Context): Int = int(c, "advanced_timeout", 30).coerceIn(5, 600)
    fun advancedLogLevel(c: Context): String = str(c, "advanced_log_level", "INFO")
    fun advancedLogTimestamps(c: Context): Boolean = bool(c, "advanced_log_timestamps", false)

    // ------------------------------------------------------ file tree

    fun treeShowIcons(c: Context): Boolean = bool(c, "mt_show_icons", true)
    fun treeShowShortcuts(c: Context): Boolean = bool(c, "mt_show_shortcuts", true)

    // ---------------------------------------------------------- diff

    fun diffTool(c: Context): String = str(c, "diff_tool", "Internal")
    fun diffIgnoreCase(c: Context): Boolean = bool(c, "diff_ignore_case", false)
    fun diffIgnoreWs(c: Context): Boolean = bool(c, "diff_ignore_ws", false)

    // ------------------------------------------------------ on-save actions

    fun onSaveReformat(c: Context): Boolean = bool(c, "aos_reformat", false)
    fun onSaveOptimizeImports(c: Context): Boolean = bool(c, "aos_optimize_imports", false)
    fun onSaveRunInspections(c: Context): Boolean = bool(c, "aos_run_inspections", false)

    // ----------------------------------------------------- code style

    fun indentSize(c: Context): Int = int(c, "cs_indent", 4).coerceIn(1, 8)
    fun useTabs(c: Context): Boolean = bool(c, "cs_use_tabs", false)
    fun smartTabs(c: Context): Boolean = bool(c, "cs_smart_tabs", true)
    fun continuationIndent(c: Context): Int = int(c, "cs_continuation", 4).coerceIn(0, 8)
    fun showGutter(c: Context): Boolean = bool(c, "cs_gutter", true)
    fun csLanguage(c: Context): String = str(c, "cs_language", "Kotlin")

    // ------------------------------------------------------ live templates

    fun liveTemplatesEnabled(c: Context): Boolean = bool(c, "lt_enabled", true)
    fun liveTemplatesOnTab(c: Context): Boolean = bool(c, "lt_complete_on_tab", false)

    // ------------------------------------------------------- inlay hints

    fun inlayHintsEnabled(c: Context): Boolean = bool(c, "ih_types", true) && bool(c, "inj_enabled", true)
    fun inlayHintsParams(c: Context): Boolean = bool(c, "ih_parameters", true)
    fun inlayHintsChainCalls(c: Context): Boolean = bool(c, "ih_chain_calls", false)
    fun inlayComments(c: Context): Boolean = bool(c, "inj_comments", true)
    fun intentionsEnabled(c: Context): Boolean = bool(c, "int_enabled", true)
    fun intentionsGutter(c: Context): Boolean = bool(c, "int_show_gutter", true)

    /** Code style: indent unit (spaces) — ks_indent / cs_indent. */
    fun indentUnit(c: Context): String {
        val size = str(c, "ks_indent", str(c, "cs_indent", "4")).toIntOrNull()?.coerceIn(2, 8) ?: 4
        return if (useTabs(c)) "\t" else " ".repeat(size)
    }

    /** Continuation indent (extra spaces before wrapped members). */
    fun continuationUnit(c: Context): String {
        val size = str(c, "ks_continuation", str(c, "cs_continuation", "4")).toIntOrNull()?.coerceIn(0, 8) ?: 4
        return " ".repeat(size)
    }

    /** ks_chain_wrap (Settings → Kotlin Style): break long method chains. */
    fun chainWrap(c: Context): Boolean = bool(c, "ks_chain_wrap", false)

    // ------------------------------------------------------- inspections

    fun inspectionsEnabled(c: Context): Boolean = bool(c, "insp_enabled", true)
    fun inspectionsOnTheFly(c: Context): Boolean = bool(c, "insp_on_the_fly", true)
    fun inspectionsScope(c: Context): String = str(c, "insp_scope", "Project files")

    // --------------------------------------------------------------- git

    fun gitAutoChangelist(c: Context): Boolean = bool(c, "vc_auto_changelist", false)
    fun gitShowUnversioned(c: Context): Boolean = bool(c, "vc_show_unversioned", true)
    fun gitCommitOrder(c: Context): String = str(c, "vc_commit_order", "Alphabetical")
    fun gitIssueUrl(c: Context): String = str(c, "vc_issue_url", "")
    fun gitColors(c: Context): Boolean = bool(c, "vc_colors", true)
    fun gitSingleChangelist(c: Context): Boolean = bool(c, "vc_single_changelist", true)
    fun gitShelfEnabled(c: Context): Boolean = bool(c, "vc_shelf_enabled", true)
    fun gitShelfFormat(c: Context): String = str(c, "vc_shelf_format", "ZIP")
    fun gitAutoAdd(c: Context): Boolean = bool(c, "vc_add", false)
    fun gitAutoRemove(c: Context): Boolean = bool(c, "vc_remove", true)
    fun gitAutoMap(c: Context): Boolean = bool(c, "vc_auto_map", true)
    fun gitCommitReformat(c: Context): Boolean = bool(c, "vc_reformat", false)
    fun gitCommitOptimizeImports(c: Context): Boolean = bool(c, "vc_optimize_imports", false)
    fun gitModifiedMark(c: Context): Boolean = bool(c, "vc_modified", true)
    fun gitAddedMark(c: Context): Boolean = bool(c, "vc_added", true)

    // -------------------------------------------------------- experimental

    fun labsEnabled(c: Context): Boolean = bool(c, "labs_enabled", false)
    fun expBackgroundAi(c: Context): Boolean = labsEnabled(c) && bool(c, "exp_background_ai", false)
    fun expComposePreview(c: Context): Boolean = labsEnabled(c) && bool(c, "exp_compose_preview", false)
    fun expEditor2(c: Context): Boolean = labsEnabled(c) && bool(c, "exp_editor_2", false)

    // ------------------------------------------------------- new-file tpl

    fun templateIncludeAuthor(c: Context): Boolean = bool(c, "tpl_include_author", false)
    fun templateIncludeDate(c: Context): Boolean = bool(c, "tpl_include_date", false)
    fun copyrightHeader(c: Context): String = str(c, "cr_header", "")
    fun copyrightUpdateYear(c: Context): Boolean = bool(c, "cr_update_year", true)

    // ------------------------------------------------------ trusted locations

    fun trustDefaultOff(c: Context): Boolean = bool(c, "trust_default_off", false)
    fun trustRemember(c: Context): Boolean = bool(c, "trust_remember", true)

    // -------------------------------------------------------- diff/csv/db

    fun csvSeparator(c: Context): String = str(c, "csv_separator", ",")
    fun csvQuote(c: Context): String = str(c, "csv_quote", "\"")
    fun csvFirstRowHeader(c: Context): Boolean = bool(c, "csv_first_row_header", true)
    fun dbAutoConnect(c: Context): Boolean = bool(c, "db_auto_connect", true)
    fun dbLimit(c: Context): Int = int(c, "db_limit", 200).coerceIn(10, 10_000)
    fun dbShowSystem(c: Context): Boolean = bool(c, "db_show_system", false)
    fun pageSize(c: Context): Int = int(c, "de_page_size", 100).coerceIn(10, 1_000)
    fun showNullValues(c: Context): Boolean = bool(c, "de_show_null", true)

    // ------------------------------------------------------------ memory

    fun memHeapMb(c: Context): Int = int(c, "mem_heap", 512).coerceIn(128, 4096)
    fun memMetaspaceMb(c: Context): Int = int(c, "mem_metaspace", 128).coerceIn(64, 1024)

    // ------------------------------------------------------ miscellaneous

    fun fileColorsEnabled(c: Context): Boolean = bool(c, "fc_enabled", true)
    /** fc_source / fc_tests are COLOR strings (Cbo rows), not booleans. */
    fun fcSourceColor(c: Context): String = str(c, "fc_source", "#2E7D32")
    fun fcTestsColor(c: Context): String = str(c, "fc_tests", "#AD1457")
    fun spellCheck(c: Context): Boolean = bool(c, "nl_spell", false)
    fun naturalDialect(c: Context): String = str(c, "nl_dialect", "English")
    fun repoOffline(c: Context): Boolean = bool(c, "repo_offline", false)
    fun scopeProjectFilesOnly(c: Context): Boolean = bool(c, "scope_project_files", true)
    fun pathVarSdk(c: Context): String = str(c, "pv_sdk", "")
    fun pathVarNdk(c: Context): String = str(c, "pv_ndk", "")
    fun gradleAutoCache(c: Context): Boolean = bool(c, "gac_cache", true)
    fun gradleAutoConsole(c: Context): String = str(c, "gac_console", "Plain")
    fun gradleAutoParallel(c: Context): Boolean = bool(c, "gac_parallel", false)
    fun gitHubEnabled(c: Context): Boolean = bool(c, "gh_enabled", true)
    fun gradleLintEnabled(c: Context): Boolean = bool(c, "gl_enabled", true)
    fun gradleDaemonFilter(c: Context): String = str(c, "gdf_scope", "All")
    fun gradleDaemonFilterEnabled(c: Context): Boolean = bool(c, "gdf_enabled", true)
    fun autoLinkEnabled(c: Context): Boolean = bool(c, "al_auto_verify", true)
    /** Context-free readers for the App Links template hooks. */
    fun appLinksAutoVerify(): Boolean = boolR("al_auto_verify", true)
    fun appLinksDomain(): String = strR("al_domain", "")
    fun appLinksPath(): String = strR("al_path", "")
    fun quickListsEnabled(c: Context): Boolean = bool(c, "ql_enabled", true)
    fun presentationEnabled(c: Context): Boolean = bool(c, "pa_enabled", false)
    fun presentationGestures(c: Context): Boolean = bool(c, "pa_show_gestures", true)
    fun emmetEnabled(c: Context): Boolean = bool(c, "emmet_enabled", true)
    fun liveEditEnabled(c: Context): Boolean = bool(c, "le_enabled", true)
    fun liveEditDelay(c: Context): Int = int(c, "le_delay", 500).coerceIn(100, 5_000)
    fun layoutInspectorLive(c: Context): Boolean = bool(c, "li_live_updates", true)
    fun layoutInspectorAttrs(c: Context): Boolean = bool(c, "li_show_attrs", true)
    fun layoutInspectorIds(c: Context): Boolean = bool(c, "li_show_ids", false)
    fun debugTimeout(c: Context): Int = int(c, "dbg_timeout", 30).coerceIn(5, 600)
    fun debugHotswap(c: Context): Boolean = bool(c, "dbg_hotswap", true)
    fun debugAttachAuto(c: Context): Boolean = bool(c, "dbg_attach_auto", false)
    fun coverageEnabled(c: Context): Boolean = bool(c, "cov_enabled", false)
    fun coverageEngine(c: Context): String = str(c, "cov_engine", "JaCoCo")
    fun deploymentTarget(c: Context): String = str(c, "dep_target", "Device")
    fun deploymentAutoInstall(c: Context): Boolean = bool(c, "dep_install", true)
    fun gitAccountSync(c: Context): Boolean = bool(c, "ga_sync", false)
    fun gitAccountName(c: Context): String = str(c, "ga_account", "")
    fun kotlinGradleSync(c: Context): Boolean = bool(c, "kg_auto_sync", true)
    fun kotlinGradleApplyKts(c: Context): Boolean = bool(c, "kg_apply_kts", true)
    /** Context-free variant for static parsers. */
    fun kotlinGradleApplyKts(): Boolean = boolR("kg_apply_kts", true)
    fun mindMapTheme(c: Context): String = str(c, "mm_theme", "Default")
    fun screenRecordFormat(c: Context): String = str(c, "sr_format", "MP4")
    fun screenRecordQuality(c: Context): String = str(c, "sr_quality", "Medium")
    fun screenRecordCursor(c: Context): Boolean = bool(c, "sr_show_cursor", true)
    fun emulatorAvd(c: Context): String = str(c, "emu_avd", "")
    fun emulatorNetwork(c: Context): String = str(c, "emu_network", "NAT")
    fun emulatorQuickBoot(c: Context): Boolean = bool(c, "emu_quick_boot", true)
    fun emulatorSnapshot(c: Context): Boolean = bool(c, "emu_snapshot", true)
    fun emmetTheme(c: Context): String = str(c, "emmet_theme", "Default")

    // ------------------------------------------------------------- gradle

    fun gradleDaemon(c: Context): Boolean = bool(c, "gradle_daemon", true)
    fun gradleParallel(c: Context): Boolean = bool(c, "gradle_parallel", false)
    fun gradleCache(c: Context): Boolean = bool(c, "gradle_cache", false)
    fun gradleVerbose(c: Context): Boolean = bool(c, "gradle_verbose", false)
    fun gradleHeapMb(c: Context): Int = int(c, "gradle_heap", 1024).coerceIn(256, 8192)
    fun gradleMetaspaceMb(c: Context): Int = int(c, "gradle_metaspace", 256).coerceIn(64, 2048)
    fun kotlinHeapMb(c: Context): Int = int(c, "kotlin_heap", 512).coerceIn(128, 4096)
    fun kotlinMetaspaceMb(c: Context): Int = int(c, "kotlin_metaspace", 128).coerceIn(64, 1024)
    fun maxWorkers(c: Context): Int = int(c, "max_workers", 0) // 0 = Gradle default
    fun gradleCustomArgs(c: Context): String = str(c, "custom_args", "")

    /**
     * Rendered gradle.properties content for [BuildToolchain]'s GRADLE_USER_HOME.
     *
     * Values come from [BuildToolsConfig] — the same source the build button
     * injects via -D flags — so shells started from the terminal (`gradle`,
     * `./gradlew`) behave identically to IDE builds. Only the keys the build
     * runner does NOT own are written: `org.gradle.jvmargs` and
     * `org.gradle.daemon` are rewritten per-build by GradleRunner's daemon
     * sync (device-aware memory budget), so writing them here would be
     * churn the next build overwrites anyway.
     */
    fun gradlePropertiesContent(context: Context): String = buildString {
        appendLine("# Generated from MobileStudio Settings — do not hand-edit")
        appendLine("org.gradle.parallel=${BuildToolsConfig.parallel(context)}")
        appendLine("org.gradle.caching=${BuildToolsConfig.buildCache(context)}")
        val workers = BuildToolsConfig.maxWorkers(context)
        if (workers > 0) appendLine("org.gradle.workers.max=$workers")
        if (BuildToolsConfig.vfsWatch(context)) {
            appendLine("org.gradle.vfs.watch=true")
        }
        appendLine(
            "kotlin.daemon.jvmargs=-Xmx${BuildToolsConfig.kotlinHeapMb(context)}m " +
                "-XX:MaxMetaspaceSize=${BuildToolsConfig.kotlinMetaspaceMb(context)}m"
        )
    }
}
