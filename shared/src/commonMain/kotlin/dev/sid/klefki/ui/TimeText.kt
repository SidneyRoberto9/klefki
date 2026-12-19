package dev.sid.klefki.ui

import dev.sid.klefki.backup.BackupFile

private const val MINUTE = 60L
private const val HOUR = 3_600L
private const val DAY = 86_400L
private val MONTHS = listOf("jan", "fev", "mar", "abr", "mai", "jun", "jul", "ago", "set", "out", "nov", "dez")

/** "há 2 min", "há 3 h", "há 1 dia": o tempo decorrido de [elapsedSeconds]; menos de um minuto é [justNow]. */
internal fun agoText(elapsedSeconds: Long, justNow: String): String {
    val seconds = elapsedSeconds.coerceAtLeast(0)
    return when {
        seconds < MINUTE -> justNow
        seconds < HOUR -> "há ${seconds / MINUTE} min"
        seconds < DAY -> "há ${seconds / HOUR} h"
        seconds < 2 * DAY -> "há 1 dia"
        else -> "há ${seconds / DAY} dias"
    }
}

/** "14 dez": o dia de [epochSeconds] no fuso de [utcOffsetSeconds]. */
internal fun dayMonthText(epochSeconds: Long, utcOffsetSeconds: Int): String {
    val (day, month) = BackupFile.civilDate((epochSeconds + utcOffsetSeconds).floorDiv(DAY)).split('/')
    return "${day.toInt()} ${MONTHS[month.toInt() - 1]}"
}
