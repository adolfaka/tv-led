package io.tvled.data

import androidx.annotation.StringRes
import io.tvled.R

data class Tuning(val min: Int, val max: Int, val saturation: Int, val speed: Speed)

enum class Profile(@StringRes val title: Int, val tuning: Tuning?) {
    CUSTOM(R.string.profile_custom, null),
    CINEMA(R.string.profile_cinema, Tuning(5, 60, 110, Speed.SMOOTH)),
    GAMES(R.string.profile_games, Tuning(5, 90, 150, Speed.FAST)),
    SPORT(R.string.profile_sport, Tuning(5, 80, 100, Speed.FAST)),
    NIGHT(R.string.profile_night, Tuning(1, 20, 80, Speed.SMOOTH)),
    VIVID(R.string.profile_vivid, Tuning(5, 100, 200, Speed.ADAPTIVE)),
}

fun Settings.selectProfile(next: Profile): Settings {
    val current = Tuning(minBrightness, maxBrightness, saturation, speed)
    val value = next.tuning ?: savedCustom ?: current
    return copy(
        profile = next,
        savedCustom = if (next == Profile.CUSTOM) null else savedCustom ?: current,
        minBrightness = value.min, maxBrightness = value.max,
        saturation = value.saturation, speed = value.speed,
    )
}
