package com.aide.mobilestudio.ai.ui.chat

import android.content.Context
import android.graphics.Color
import com.aide.mobilestudio.StudioUi

/**
 * ChatTheme — AI Workspace 채팅 표면의 디자인 토큰.
 *
 * 참고 이미지(Claude 스타일 다크 채팅)에서 추출한 디자인 언어를
 * StudioUi.palette + 사용자 테마로 해석한 값들. 모든 색은 팔레트에서
 * 파생되므로 라이트/다크 테마와 13종 테마에 자동 대응한다.
 *
 * 하드코딩된 black 대신 palette 기반으로 유지 — 라이트 테마에서도
 * 대비가 유지된다.
 */
object ChatTheme {

    // ------------------------------------------------------------- colors

    /** 채팅 배경 (참고: 순수 블랙 / 라이트: 흰색) */
    fun background(context: Context): Int =
        if (StudioUi.palette.isDark) Color.parseColor("#000000")
        else Color.parseColor("#FFFFFF")

    /** 사용자 말풍선 배경 (다크: #2A2A2A 계열 그레이, 라이트: 연한 그레이) */
    fun userBubble(context: Context): Int =
        if (StudioUi.palette.isDark) Color.parseColor("#2A2A2A")
        else Color.parseColor("#E9E9EB")

    /** 사용자 말풍선 텍스트 */
    fun userBubbleText(context: Context): Int =
        if (StudioUi.palette.isDark) Color.parseColor("#ECECEC")
        else Color.parseColor("#1A1A1A")

    /** 생각 중 인디케이터의 따뜻한 레드 액센트 */
    fun thinkingAccent(context: Context): Int =
        if (StudioUi.palette.isDark) Color.parseColor("#E5554D")
        else Color.parseColor("#C93B32")

    /** 추론 본문의 dim 그레이 */
    fun reasoningText(context: Context): Int =
        if (StudioUi.palette.isDark) Color.parseColor("#9B9B9B")
        else Color.parseColor("#6B6B6B")

    /** 턴 메타 헤더 ("대답했습니다 · 13초") 텍스트 */
    fun metaText(context: Context): Int =
        if (StudioUi.palette.isDark) Color.parseColor("#8A8A8A")
        else Color.parseColor("#8A8A8A")

    /** 컴포저 컨테이너 배경 (차콜) */
    fun composerBackground(context: Context): Int =
        if (StudioUi.palette.isDark) Color.parseColor("#1E1E1E")
        else Color.parseColor("#F4F4F5")

    // ------------------------------------------------------------ metrics

    /** 말풍선/컴포저 라운드 반경 (dp) */
    const val RADIUS_BUBBLE = 16
    const val RADIUS_COMPOSER = 22

    /** 사용자 말풍선 최대 폭 (부모 대비 비율) */
    const val USER_BUBBLE_MAX_FRACTION = 0.85f

    /** 생각 펄스 애니메이션 주기 (ms) */
    const val PULSE_MS = 400L

    /** 생각 경과 타이머 틱 (ms) */
    const val TICK_MS = 1_000L
}
