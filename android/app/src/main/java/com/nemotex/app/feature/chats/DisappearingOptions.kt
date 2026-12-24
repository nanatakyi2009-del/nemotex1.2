package com.nemotex.app.feature.chats

import androidx.annotation.StringRes
import com.nemotex.app.R

/** Values accepted for disappearing messages, in seconds. 0 turns it off. */
val DISAPPEARING_OPTIONS = listOf(0, 60, 3600, 86400, 604800)

@StringRes
fun disappearingLabelRes(seconds: Int?): Int = when (seconds ?: 0) {
    60 -> R.string.disappearing_1m
    3600 -> R.string.disappearing_1h
    86400 -> R.string.disappearing_1d
    604800 -> R.string.disappearing_7d
    else -> R.string.disappearing_off
}
