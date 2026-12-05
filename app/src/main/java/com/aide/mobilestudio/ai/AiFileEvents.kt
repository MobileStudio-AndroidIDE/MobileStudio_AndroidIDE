package com.aide.mobilestudio.ai

import java.io.File
import java.util.concurrent.CopyOnWriteArraySet

/**
 * AI 도구(Patch/Fs write)가 프로젝트 파일을 수정했음을 IDE에 알리는 버스.
 *
 * 파일 뷰어(FileWatcher)가 놓칠 수 있는 인앱 쓰기(빠른 연속 쓰기, 감시 경로 밖
 * 작업 등)도 실시간 컴파일/진단이 반응하도록 MainActivity가 리스너를 등록해
 * BuildScheduler.schedule 로 이어준다.
 */
object AiFileEvents {

    private val listeners = CopyOnWriteArraySet<(File) -> Unit>()

    fun addListener(listener: (File) -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: (File) -> Unit) {
        listeners -= listener
    }

    fun notifyFileChanged(file: File) {
        listeners.forEach { runCatching { it(file) } }
    }
}
