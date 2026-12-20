package io.tvled.service

import io.tvled.data.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A single run of the backlight. All times use elapsedRealtime, including standby. */
data class SleepTimer(val minutes: Int, val deadline: Long) {
    fun remaining(now: Long) = (deadline - now).coerceAtLeast(0)

    fun fade(settings: Settings, now: Long): Settings {
        val left = remaining(now)
        if (left >= 30_000) return settings
        fun dim(value: Int) = (value * left / 30_000).toInt().coerceAtLeast(1)
        return settings.copy(minBrightness = dim(settings.minBrightness), maxBrightness = dim(settings.maxBrightness))
    }

    companion object {
        private val options = listOf(0, 15, 30, 60, 90)
        private val timer = MutableStateFlow<SleepTimer?>(null)
        val active = timer.asStateFlow()

        fun step(direction: Int, now: Long) {
            val index = options.indexOf(timer.value?.minutes ?: 0)
            val minutes = options[(index + direction).mod(options.size)]
            timer.value = if (minutes == 0) null else SleepTimer(minutes, now + minutes * 60_000L)
        }

        fun clear() { timer.value = null }
    }
}
