package com.jack.statistics.apm

public actual class PlatformApmController actual constructor(
    private val config: ApmConfig
) {
    public actual fun start() = Unit
    public actual fun stop() = Unit
    public actual fun currentMonotonicMs(): Long = System.nanoTime() / 1_000_000L
    public actual fun latestFps(): Double = 60.0
}
