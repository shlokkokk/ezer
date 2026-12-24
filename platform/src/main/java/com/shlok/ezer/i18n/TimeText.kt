package com.shlok.ezer.i18n

import android.content.Context
import android.text.format.DateUtils
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import com.shlok.ezer.strings.S
import com.shlok.ezer.strings.platform

fun conversationTime(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val t = Instant.ofEpochMilli(at).atZone(zone)
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val day: LocalDate = t.toLocalDate()
    val days = today.toEpochDay() - day.toEpochDay()
    return when {
        days <= 0L -> "%d:%02d".format(t.hour, t.minute)
        days == 1L -> S.platform.drawerYesterday
        days < 7L -> t.dayOfWeek.getDisplayName(TextStyle.SHORT, uiLocale())
        else -> dayText(day, today)
    }
}

/** A day in short words, with the year only when it is not this one. */
fun dayText(day: LocalDate, today: LocalDate): String {
    val month = day.month.getDisplayName(TextStyle.SHORT, uiLocale())
    return if (day.year == today.year) S.platform.dateMonthDay(month = month, day = day.dayOfMonth)
    else S.platform.dateYearMonthDay(year = "%d".format(uiLocale(), day.year), month = month, day = day.dayOfMonth)
}

fun callTime(context: Context, ms: Long): String {
    val flags = DateUtils.FORMAT_SHOW_TIME or
        if (DateUtils.isToday(ms)) 0 else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH
    return DateUtils.formatDateTime(context, ms, flags)
}

/** A running or finished length of time as `m:ss`, or `h:mm:ss` from one hour. */
fun elapsedClock(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    val h = s / 3600
    val m = s % 3600 / 60
    val sec = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}
