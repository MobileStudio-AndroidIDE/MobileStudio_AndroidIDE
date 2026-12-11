package com.aide.mobilestudio.ai.ui.chat

import android.content.Context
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

    /** 채팅도 편집기와 같은 표면 색을 사용하며 순수 블랙을 강제하지 않는다. */
    fun background(context: Context): Int = StudioUi.palette.editorBg

    /** 사용자 말풍선은 테마의 두 번째 표면과 본문 대비를 그대로 따른다. */
    fun userBubble(context: Context): Int = StudioUi.palette.surface2

    fun userBubbleText(context: Context): Int = StudioUi.palette.text

    fun thinkingAccent(context: Context): Int = StudioUi.palette.error

    /** 보조 텍스트도 라이트/다크 테마가 계산한 대비를 사용한다. */
    fun reasoningText(context: Context): Int = StudioUi.palette.textSoft

    fun metaText(context: Context): Int = StudioUi.palette.textSoft

    fun composerBackground(context: Context): Int = StudioUi.palette.surface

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
