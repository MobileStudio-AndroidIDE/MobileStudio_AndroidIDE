package com.aide.mobilestudio

import android.content.Context

/**
 * In-house ad rotation — no external SDK, no network calls, fully offline.
 *
 * Each ad is an app tip or feature promo shown in a dismissible banner.
 * Dismissing an ad hides it for [DISMISS_HOURS]; dismissal is persisted per
 * ad id in `mobilestudio_settings` under the `housead_dismissed_<id>` key so
 * the banner never nags more than once a day per creative.
 *
 * Every creative carries an explicit EN/KO pair; other languages go through
 * [AppLanguage.literal] so the banners follow the app language like the rest
 * of the UI. Adding a new ad = one entry in [ADS]; weight controls rotation.
 */
object HouseAds {

    private const val DISMISS_HOURS = 24L

    /**
     * Bumped whenever the dismissal set changes (dismiss / reset). The Compose
     * banner caches its creative in a `remember`, so without this a reset would
     * not repaint until the activity was recreated.
     */
    private val revision = androidx.compose.runtime.mutableStateOf(0)

    /** Read this inside composition to re-evaluate the current creative. */
    fun revisionValue(): Int = revision.value

    data class Ad(
        val id: String,
        val titleEn: String,
        val titleKo: String,
        val bodyEn: String,
        val bodyKo: String,
        val ctaEn: String,
        val ctaKo: String,
        /** Where the CTA navigates: "models" | "terminal" | "ai" | "screenshot" | "none". */
        val action: String = "none",
        val weight: Int = 1,
    ) {
        /** Strings resolved for the current app language. */
        fun localized(context: Context): Localized = Localized(
            title = pick(context, titleEn, titleKo),
            body = pick(context, bodyEn, bodyKo),
            cta = pick(context, ctaEn, ctaKo),
            action = action,
        )

        private fun pick(context: Context, en: String, ko: String): String = when {
            AppLanguage.isKorean(context) -> ko
            AppLanguage.current(context).code == "en" -> en
            else -> AppLanguage.literal(context, en)
        }
    }

    data class Localized(
        val title: String,
        val body: String,
        val cta: String,
        val action: String,
    )

    private val ADS = listOf(
        Ad(
            id = "llama_local",
            titleEn = "Offline AI",
            titleKo = "🦙 오프라인 AI",
            bodyEn = "llama.cpp runtime + GGUF models — a fully offline coding assistant",
            bodyKo = "llama.cpp 런타임 + GGUF 모델로 완전 오프라인 코딩 어시스턴트",
            ctaEn = "Open AI",
            ctaKo = "AI 탭 열기",
            action = "ai",
            weight = 3,
        ),
        Ad(
            id = "tools_install",
            titleEn = "Shell tools",
            titleKo = "🛠 쉘 도구 설치",
            bodyEn = "In the terminal: tools install jq · htop · tree — GitHub repos too",
            bodyKo = "터미널에서 tools install jq · htop · tree — GitHub 레포도 바로 설치",
            ctaEn = "Open terminal",
            ctaKo = "터미널 열기",
            action = "terminal",
            weight = 2,
        ),
        Ad(
            id = "quick_open",
            titleEn = "Quick file open",
            titleKo = "⌨ 빠른 파일 열기",
            bodyEn = "Ctrl+Shift+N (Quick Open) searches the whole project at once",
            bodyKo = "Ctrl+Shift+N (Quick Open)으로 프로젝트 전체를 한 번에 검색",
            ctaEn = "Got it",
            ctaKo = "확인",
            action = "none",
            weight = 2,
        ),
        Ad(
            id = "screenshot",
            titleEn = "Screenshot",
            titleKo = "📸 화면 캡처",
            bodyEn = "File menu → Take Screenshot saves the current screen as-is",
            bodyKo = "File 메뉴 → Take Screenshot: 현재 화면을 그대로 저장",
            ctaEn = "Capture",
            ctaKo = "캡처하기",
            action = "screenshot",
            weight = 1,
        ),
        Ad(
            id = "compact",
            titleEn = "Compact chat",
            titleKo = "💬 대화 압축",
            bodyEn = "Keep long AI conversations inside the context limit with Compact",
            bodyKo = "AI 작업공간의 Compact로 긴 대화를 컨텍스트 한도 안에 유지",
            ctaEn = "Open AI",
            ctaKo = "AI 탭 열기",
            action = "ai",
            weight = 1,
        ),
    )

    /**
     * The ad to show right now, or null when every ad is currently dismissed.
     * Rotates by day-of-epoch + weight so the creative changes daily.
     */
    fun current(context: Context): Ad? {
        val prefs = EditorSettings.prefs(context)
        val now = System.currentTimeMillis()
        val eligible = ADS.filter { ad ->
            val until = prefs.getLong("housead_dismissed_${ad.id}", 0L)
            now >= until
        }
        if (eligible.isEmpty()) return null
        val day = now / (24 * 60 * 60 * 1000L)
        val totalWeight = eligible.sumOf { it.weight }
        // Deterministic pick for the whole day: same ad all day, rotates daily.
        var pick = ((day * 31 + totalWeight) % totalWeight).toInt()
        for (ad in eligible) {
            pick -= ad.weight
            if (pick < 0) return ad
        }
        return eligible.first()
    }

    /** Hides [ad] for [DISMISS_HOURS]. */
    fun dismiss(context: Context, ad: Ad) {
        EditorSettings.prefs(context).edit()
            .putLong("housead_dismissed_${ad.id}", System.currentTimeMillis() + DISMISS_HOURS * 60 * 60 * 1000L)
            .apply()
        revision.value++
    }

    /**
     * Clears every dismissal, so the banners are eligible again. Needed after
     * all creatives have been closed: [current] returns null until then and no
     * banner is shown anywhere (which looks like "the ads are broken").
     */
    fun resetDismissed(context: Context) {
        val prefs = EditorSettings.prefs(context)
        val edit = prefs.edit()
        ADS.forEach { edit.remove("housead_dismissed_${it.id}") }
        edit.apply()
        revision.value++
    }
}
