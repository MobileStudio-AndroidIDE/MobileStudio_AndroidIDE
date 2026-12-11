package com.aide.mobilestudio

import android.app.Dialog
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.*
import java.io.BufferedReader
import java.io.InputStreamReader

// VersionNoticeDialog
//
// 앱 실행 시 /assets/MobileStudioVersion.txt를 읽어 팝업으로 표시합니다.
//
// 소스 파일 형식 예시 (MobileStudioVersion.txt):
//
//    <Korean>
//    ## 26.6.15 Daisy
//
//    **26.6.15 Daisy** 버전??는 ??음 기능????함??어 ??습??다:
//
//    - **Gradle** ??디바이??빌드 ??스??지??
//    - **JDK** ??장 Java ?????
//    - **NDK (베??)** C/C++ ??이??브 빌드 지??
//    </Korean>
//    <English>
//    ## 26.6.15 Daisy
//
//    **26.6.15 Daisy** includes the following features:
//
//    - **Gradle** on-device build system
//    - **JDK** built-in Java runtime
//    - **NDK (beta)** C/C++ native build support
//    </English>
//
//  ??지??마크??운:
//    # ??목        ????굵?? ??목
//    ## ??제??    ??중간 굵?? ??목
//    **볼드**      ??굵게 + 밝?? ??
//    - ???        ??불릿 ??인??
//    ????        ????락 구분
//
//  ??MainActivity.kt onCreate() ????에 추??:
//    Handler(Looper.getMainLooper()).postDelayed({
//        VersionNoticeDialog.showIfNeeded(this)
//    }, 400)
object VersionNoticeDialog {

    private const val PREFS        = "ms_version_notice"
    private const val KEY_HIDE_UNTIL = "hide_until"
    private const val ASSET_FILE   = "MobileStudioVersion.txt"
    private const val VERSION_NAME = "26.12.10  ·  Magnolia🌸"
    
    fun showIfNeeded(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (System.currentTimeMillis() < prefs.getLong(KEY_HIDE_UNTIL, 0L)) return

        val raw      = readAsset(context) ?: defaultContent()
        val isKorean = AppLanguage.isKorean(context)
        val body     = parseSection(raw, isKorean)

        buildAndShow(context, body, isKorean, prefs)
    }

    // ???? Assets ??기 ??????????????????????????????????????????????????????????????????????????????????????????????????????????????

    private fun readAsset(context: Context): String? = runCatching {
        context.assets.open(ASSET_FILE).use { stream ->
            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).readText()
        }
    }.getOrNull()

    private fun parseSection(raw: String, isKorean: Boolean): String {
        val tag = if (isKorean) "Korean" else "English"
        return Regex("<$tag>(.*?)</$tag>", RegexOption.DOT_MATCHES_ALL)
            .find(raw)?.groupValues?.getOrNull(1)?.trim()
            ?: raw.trim()
    }

    private fun buildAndShow(
        context:  Context,
        body:     String,
        isKorean: Boolean,
        prefs:    SharedPreferences
    ) {
        val dialog = Dialog(context)
        dialog.setCancelable(true)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val density = context.resources.displayMetrics.density
        fun px(dp: Int) = (dp * density + 0.5f).toInt()

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(StudioUi.palette.card)
                cornerRadius = px(14).toFloat()
                setStroke(px(1), StudioUi.palette.border)
            }
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(20), px(18), px(20), px(14))
            background = GradientDrawable().apply {
                setColor(StudioUi.palette.surface2)
                cornerRadii = floatArrayOf(
                    px(14).toFloat(), px(14).toFloat(),
                    px(14).toFloat(), px(14).toFloat(),
                    0f, 0f,
                    0f, 0f
                )
            }
        }

        // 버전 배지
        header.addView(TextView(context).apply {
            text  = "v$VERSION_NAME"
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(StudioUi.palette.success)
            background = GradientDrawable().apply {
                setColor(StudioUi.palette.surface2)
                cornerRadius = px(4).toFloat()
                setStroke(px(1), StudioUi.palette.border)
            }
            setPadding(px(8), px(3), px(8), px(4))
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = px(10) })

        // 메인 제목
        header.addView(TextView(context).apply {
            text = if (isKorean) "버전 출시" else "What's New"
            textSize = 21f
            setTypeface(null, Typeface.BOLD)
            setTextColor(StudioUi.palette.text)
        })

        // 부제목
        header.addView(TextView(context).apply {
            text = if (isKorean)
                "MobileStudio Android IDE. 버전 출시:"
            else
                "MobileStudio Android IDE. What's New"
            textSize = 12f
            setTextColor(StudioUi.palette.muted)
            setPadding(0, px(4), 0, 0)
        })

        card.addView(header, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        fun addDivider() = card.addView(View(context).apply {
            setBackgroundColor(StudioUi.palette.divider)
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, px(1)))

        addDivider()

        val tvBody = TextView(context).apply {
            text = renderMarkdown(body)
            textSize = 13.5f
            setTextColor(StudioUi.palette.textSoft)
            setLineSpacing(px(2).toFloat(), 1.1f)
            setPadding(px(20), px(14), px(20), px(14))
        }

        val screenH    = context.resources.displayMetrics.heightPixels
        val maxScrollH = (screenH * 0.42f).toInt()

        val scroll = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val bounded = MeasureSpec.makeMeasureSpec(maxScrollH, MeasureSpec.AT_MOST)
                super.onMeasure(widthMeasureSpec, bounded)
            }
        }.apply { addView(tvBody) }

        card.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        addDivider()

        val btnArea = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16), px(12), px(16), px(14))
        }

        btnArea.addView(Button(context).apply {
            text     = if (isKorean) "닫기" else "Close"
            textSize = 14f
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(StudioUi.palette.accent)
                cornerRadius = px(9).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, px(46)
            ).apply { bottomMargin = px(8) }
            setOnClickListener { dialog.dismiss() }
        })

        val suppressRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity     = Gravity.CENTER_VERTICAL
        }

        fun suppressBtn(label: String, days: Long) = Button(context).apply {
            text     = label
            textSize = if (isKorean) 10.5f else 11f
            isAllCaps = false
            setTextColor(StudioUi.palette.muted)
            setBackgroundColor(Color.TRANSPARENT)
            layoutParams = LinearLayout.LayoutParams(0, px(38), 1f)
            setOnClickListener {
                prefs.edit()
                    .putLong(KEY_HIDE_UNTIL, System.currentTimeMillis() + days * 86_400_000L)
                    .apply()
                dialog.dismiss()
            }
        }

        fun vSep() = View(context).apply {
            setBackgroundColor(StudioUi.palette.border)
            layoutParams = LinearLayout.LayoutParams(px(1), px(18)).apply {
                gravity = Gravity.CENTER_VERTICAL
                topMargin = px(10)
            }
        }

        if (isKorean) {
            suppressRow.addView(suppressBtn("오늘 보지 않음",      1L))
            suppressRow.addView(vSep())
            suppressRow.addView(suppressBtn("3일동안 보지 않음",     3L))
            suppressRow.addView(vSep())
            suppressRow.addView(suppressBtn("1주동안 보지 않음",  7L))
        } else {
            suppressRow.addView(suppressBtn("Not today",  1L))
            suppressRow.addView(vSep())
            suppressRow.addView(suppressBtn("3 days",     3L))
            suppressRow.addView(vSep())
            suppressRow.addView(suppressBtn("1 week",     7L))
        }

        btnArea.addView(suppressRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        card.addView(btnArea, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        dialog.setContentView(card)
        dialog.window?.setLayout(
            (context.resources.displayMetrics.widthPixels * 0.88f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT
        )
        dialog.show()
    }

    // Markdown 렌더링 헬퍼
    //
    //  지원 문법:
    //    # 제목      큰 글자 + 굵음 + 밝은 흰색
    //    ## 소제목   중간 글자 + 굵음 + 밝은 흰색
    //    **text**    굵음 + 밝은 흰색
    //    - 불릿      "  •  " 불릿
    //    공백        단락 구분

    private fun renderMarkdown(text: String): SpannableStringBuilder {
        val sb = SpannableStringBuilder()

        fun span(start: Int, vararg spans: Any) {
            spans.forEach { sb.setSpan(it, start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        }

        fun appendHeading(content: String, sizeMul: Float, colorHex: String = "#DCDFE4") {
            val s = sb.length
            sb.append(content).append("\n")
            span(s,
                StyleSpan(Typeface.BOLD),
                RelativeSizeSpan(sizeMul),
                ForegroundColorSpan(Color.parseColor(colorHex))
            )
        }

        fun appendSubheading(content: String) {
            val s = sb.length
            sb.append(content).append("\n")
            span(s,
                StyleSpan(Typeface.BOLD),
                RelativeSizeSpan(1.05f),
                ForegroundColorSpan(StudioUi.palette.accent)
            )
        }

        fun appendInline(line: String) {
            val boldRx = Regex("""\*\*(.+?)\*\*""")
            var cursor = 0
            for (match in boldRx.findAll(line)) {
                // ??반 ??스???????
                sb.append(line.substring(cursor, match.range.first))
                // **굵게** 부??
                val s = sb.length
                sb.append(match.groupValues[1])
                span(s,
                    StyleSpan(Typeface.BOLD),
                    ForegroundColorSpan(StudioUi.palette.text)
                )
                cursor = match.range.last + 1
            }
            if (cursor < line.length) sb.append(line.substring(cursor))
        }

        for (raw in text.lines()) {
            val t = raw.trim()
            when {
                t.startsWith("# ") -> appendHeading(t.removePrefix("# "), 1.38f)
                t.startsWith("## ") -> appendHeading(t.removePrefix("## "), 1.18f)
                t.startsWith("### ") -> appendSubheading(t.removePrefix("### "))
                t.startsWith("- ") -> {
                    sb.append("  • ")
                    appendInline(t.removePrefix("- "))
                    sb.append("\n")
                }
                t.isEmpty() -> sb.append("\n")
                else -> { appendInline(t); sb.append("\n") }
            }
        }
        return sb
    }
    
    private fun defaultContent() = """
<Korean>
## 26.12.10 Magnolia🌸

**MobileStudio 26.12.10 Magnolia🌸** 업데이트 소식입니다.

### 이번 업데이트의 핵심 (신규)

- **셸 메시지 번역 (신규)** 우분투처럼 터미널 메시지가 모국어로 표시됩니다. "No such file or directory" → "그런 파일이나 디렉터리가 없습니다", "died" → "죽음", "Permission denied" → "권한이 거부되었습니다" 등 (설정 → 터미널에서 끌 수 있음)
- **/명령 자동완성 (OpenCode 방식)** `/s`를 입력하면 `/sessions` 제안이 뜨고, 클릭하면 입력창에 채워집니다. `/agents`(에이전트 전환), `/compact`(대화 압축)도 추가
- **AI 서브에이전트·모델 위임** AI가 `task`/`delegate` 도구로 작업을 다른 에이전트에게 위임하고, 로컬 모델과 API 모델 중 최적 모델을 골라 병렬 실행합니다 (의존성·백그라운드·재개 지원)
- **광고 복원** 인하우스 광고를 전부 닫아도 배너 자리에 "광고 숨김 중 — 탭하면 다시 표시" 한 줄이 남아 원클릭 복원됩니다
- **대규모 다국어 확대** 파일 매니저·설정 전체 페이지·레거시 다이얼로그·런타임 메시지까지 번역 — 35개 언어 지원

### 안정성 수정

- **드로어 크래시 수정** 프로젝트 선택 시 발생하던 `No drawer view found with gravity LEFT` 크래시 해결
- **AI 명령 실행 프리즈 제거** bash·gradle·python·logcat·git·UI 조작 도구가 백그라운드 스레드에서 실행되어 UI가 멈추지 않고, 도구 카드에 "명령 실행 중…" 표시
- **터미널 실행 표시** Enter·붙여넣기로 명령을 보내도 "명령 실행 중…" 오버레이가 표시됩니다
- **설정 중첩 스크롤 크래시 수정** 애널리틱스 동의 화면의 infinity height 크래시 해결
- **단위 테스트 컴파일 오류 수정** 애널리틱스·터미널 회귀 테스트 복구

### IDE 셸 개선

- **새 프로젝트 생성** 완전한 Android 프로젝트 자동 생성 (Gradle wrapper · Manifest · MainActivity · res)
- **실행 파이프라인** 빌드 → APK 설치 → 앱 실행, 빌드 중지/재빌드/정리 지원
- **빌드 버튼 롱프레스** Gradle 옵션 선택, 기본 `--stacktrace` 제거로 로그 깔끔해짐
- **Command Palette** Ctrl+Shift+P 로 모든 명령 검색, 키보드 단축키 지원
- **로그캣 탭** 실제 logcat 출력, 레벨 필터/일시정지/복사
- **상태바** Ln/Col · 언어 · 인코딩 · Git 브랜치 · 기기 표시
- **테마** Light/Dracula/Monokai/Nord 등 선택 시 전체 UI 즉시 반영

### 빌드 환경

- **Gradle 9.X** 최신 Gradle 9.7.0 및 이전 버전 지원
- **AGP 9.3.0** 최신 Android Gradle Plugin 정렬 완료
- **Windows .EXE 지원** 온디바이스 Windows 바이너리 빌드 및 실행 (Box64/Wine)
- **KTS / Groovy** build.gradle 모든 형식 지원
- **NDK 25~28** C/C++ 네이티브 빌드 지원 (ARM64)
- **CMake / Ninja** 고성능 네이티브 빌드 자동 구성

### JDK (Java Development Kit)

- **JDK 17 (LTS)** Android 개발을 위한 가장 안정적인 버전
- **JDK 21** Gradle 8.5+ 권장 버전. 다운로드 및 실행 오류 해결됨.
- **JDK 22** 최신 Java 기능 지원
- **표준 glibc 통합** 자체 AI 엔진 호환성 및 실행 안정성 대폭 향상 (aarch64 표준 빌드)
- **Fork Loader** 최신 Android에서 JDK 도구(javac 등) 실행 안정성 강화

### AI 코딩 및 터미널

- **MobileStudio AI (자체 엔진)** 온디바이스 코딩 도우미. "Permission denied" 오류 해결.
- **터미널 개선** `clear` 명령 지원, 터미널에 직접 입력, 셸 직접 입력 IME 호환

### 시각적 도구

- **XML 비주얼 편집기** 실제 핸드폰 프레임 적용, 70% 줌 최적화.
- **양방향 동기화** 시각적 편집 내용이 XML 코드에 즉시 자동 저장됩니다.
- **영역 제한** 컴포넌트가 가상 화면 밖으로 나가지 않도록 자동 조절됩니다.
</Korean>
<English>
## 26.12.10 Magnolia🌸

**MobileStudio 26.12.10 Magnolia🌸** release notes.

### Highlights of this update (new)

- **Shell message translation (new)** Ubuntu-style terminal messages in your language: "No such file or directory", "died", "Permission denied" and more are translated (Settings → Terminal to turn off)
- **/ command autocomplete (OpenCode-style)** typing `/s` suggests `/sessions`; tapping fills the composer. New `/agents` and `/compact` commands
- **AI subagents & model delegation** the AI hands work to subagents via `task`/`delegate`, picking the best local or API model and running tasks in parallel (dependencies, background, resume)
- **Ad restore** after dismissing every house ad, a quiet "Ads hidden — tap to restore" row stays in place
- **Major localization expansion** file manager, all settings pages, legacy dialogs and runtime messages — 35 languages

### Stability fixes

- **Drawer crash fixed** `No drawer view found with gravity LEFT` when selecting a project
- **AI tool execution no longer freezes the UI** bash, gradle, python, logcat, git and UI-control tools run off the main thread with a "running command…" label
- **Terminal running indicator** commands sent via Enter or paste show a "Running command…" overlay
- **Nested scroll crash fixed** analytics consent page infinity-height crash
- **Unit test compile errors fixed** analytics and terminal regression tests restored

### IDE Shell Improvements

- **New Project** Creates a complete Android project (Gradle wrapper, Manifest, MainActivity, res)
- **Run pipeline** Build -> install APK -> launch app, with stop/rebuild/clean
- **Build button long-press** choose Gradle options; default `--stacktrace` removed for cleaner logs
- **Command Palette** Ctrl+Shift+P to search all commands, keyboard shortcuts
- **Logcat tab** Real logcat output with level filters, pause and copy
- **Status bar** Ln/Col, language, encoding, Git branch and device
- **Themes** Light/Dracula/Monokai/Nord applied instantly across the UI

### Build System

- **Gradle 9.x Support** Now supports the latest Gradle versions including 9.7.0.
- **AGP 9.3.0** Full alignment with the newest Android Gradle Plugin.
- **Windows .EXE Support** Build and run Windows binaries on-device (Box64/Wine).
- **KTS / Groovy** Support for both build.gradle.kts and Groovy formats.
- **NDK 25~28** C/C++ native build support (ARM64).
- **CMake / Ninja** High-performance native build auto-configuration.

### JDK (Java Development Kit)

- **JDK 17 (LTS)** Most stable version for Android development.
- **JDK 21** Recommended for Gradle 8.5+. Fixed download and compatibility issues.
- **JDK 22** Latest Java features available.
- **Standard glibc Integration** Enhanced compatibility and stability for the built-in AI engine (Standard aarch64 build).
- **Fork Loader** Enhanced stability for JDK tools (javac, etc.) on modern Android.

### AI & Terminal

- **MobileStudio AI (built-in engine)** On-device coding helper. Fixed "Permission denied" errors.
- **Terminal Integration** `clear` support, direct terminal input and IME-compatible shell typing.

### Visual Tools

- **Visual XML Editor** New realistic phone frame, 70% zoom to fit, and bidirectional sync.
- **Live Preview** Real-time XML rendering with auto-save and boundary clamping.
- **Safety Clamping** Components stay safely inside the virtual screen.
</English>
""".trimIndent()
}