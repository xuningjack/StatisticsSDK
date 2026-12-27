package com.jack.statistics.autotrack

public actual class PlatformAutoTrackBinder actual constructor(
    private val config: AutoTrackConfig
) {
    public actual fun bind() = Unit
    public actual fun unbind() = Unit
}
