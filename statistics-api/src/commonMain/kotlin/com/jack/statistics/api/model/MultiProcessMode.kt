package com.jack.statistics.api.model

/**
 * Android 多进程采集策略。
 */
public enum class MultiProcessMode {
    /** 仅允许主进程采集与上报，子进程调用静默忽略（默认推荐） */
    MAIN_PROCESS_ONLY,

    /** 子进程按进程名隔离独立存储子目录，避免并发写同一映射文件 */
    SUBPROCESS_ISOLATED_DIR
}
