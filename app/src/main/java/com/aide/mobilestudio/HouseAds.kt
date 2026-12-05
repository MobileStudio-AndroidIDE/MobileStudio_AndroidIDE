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
 * Adding a new ad = one entry in [ADS]; weight controls rotation frequency.
 */
object HouseAds {

    private const val DISMISS_HOURS = 24L

    data class Ad(
        val id: String,
        val title: String,
        val body: String,
        val cta: String,
        /** Where the CTA navigates: "models" | "terminal" | "ai" | "screenshot" | "none". */
        val action: String = "none",
        val weight: Int = 1,
    )

    private val ADS = listOf(
        Ad(
            id = "llama_local",
            title = "🦙 오프라인 AI",
            body = "llama.cpp 런타임 + GGUF 모델로 완전 오프라인 코딩 어시스턴트",
            cta = "AI 탭 열기",
            action = "ai",
            weight = 3,
        ),
        Ad(
            id = "tools_install",
            title = "🛠 쉘 도구 설치",
            body = "터미널에서 tools install jq · htop · tree — GitHub 레포도 바로 설치",
            cta = "터미널 열기",
            action = "terminal",
            weight = 2,
        ),
        Ad(
            id = "quick_open",
            title = "⌨ 빠른 파일 열기",
            body = "Ctrl+Shift+N (Quick Open)으로 프로젝트 전체를 한 번에 검색",
            cta = "확인",
            action = "none",
            weight = 2,
        ),
        Ad(
            id = "screenshot",
            title = "📸 화면 캡처",
            body = "File 메뉴 → Take Screenshot: 현재 화면을 그대로 저장",
            cta = "캡처하기",
            action = "screenshot",
            weight = 1,
        ),
        Ad(
            id = "compact",
            title = "💬 대화 압축",
            body = "AI 작업공간의 Compact로 긴 대화를 컨텍스트 한도 안에 유지",
            cta = "AI 탭 열기",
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
    }
}
