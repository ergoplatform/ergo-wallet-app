package org.ergoplatform.utils

import org.ergoplatform.uilogic.*
import java.text.DateFormat
import java.util.*

private const val MAX_SECONDS_JUST_NOW = 30
private const val MAX_SECONDS_MOMENTS_AGO = 120
private const val MAX_MINUTES_TO_SHOW = 120
private const val MAX_HOURS_TO_SHOW = 48

private const val SECONDS_PER_MINUTE = 60
private const val MINUTES_PER_HOUR = 60
private const val HOURS_PER_DAY = 24

fun getTimeSpanString(
    seconds: Long,
    stringProvider: StringProvider
): String {
    val timeSpanString: String
    if (seconds < MAX_SECONDS_JUST_NOW) {
        timeSpanString = stringProvider.getString(STRING_LABEL_TIME_SPAN_JUST_NOW)
    } else if (seconds < MAX_SECONDS_MOMENTS_AGO) {
        timeSpanString = stringProvider.getString(STRING_LABEL_TIME_SPAN_MOMENTS_AGO)
    } else {
        val minuteTimeSpan = seconds / SECONDS_PER_MINUTE
        if (minuteTimeSpan < MAX_MINUTES_TO_SHOW) {
            timeSpanString =
                stringProvider.getString(STRING_LABEL_TIME_SPAN_MINUTES_AGO, minuteTimeSpan)
        } else {
            val hourTimeSpan = minuteTimeSpan / MINUTES_PER_HOUR
            if (hourTimeSpan < MAX_HOURS_TO_SHOW)
                timeSpanString =
                    stringProvider.getString(STRING_LABEL_TIME_SPAN_HOURS_AGO, hourTimeSpan)
            else {
                val dayTimeSpan = hourTimeSpan / HOURS_PER_DAY
                timeSpanString =
                    stringProvider.getString(STRING_LABEL_TIME_SPAN_DAYS_AGO, dayTimeSpan)
            }
        }
    }
    return timeSpanString
}

/**
 * @return date without time in the user's locale, used as headline for a day in lists
 */
fun millisecondsToLocalDate(milliseconds: Long): String {
    val calendar = Calendar.getInstance()
    calendar.timeInMillis = milliseconds
    return DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault()).format(calendar.time)
}

/**
 * @return true when both timestamps are on the same day in the user's time zone
 */
fun isSameLocalDay(milliseconds1: Long, milliseconds2: Long): Boolean {
    val calendar1 = Calendar.getInstance()
    calendar1.timeInMillis = milliseconds1
    val calendar2 = Calendar.getInstance()
    calendar2.timeInMillis = milliseconds2
    return calendar1.get(Calendar.YEAR) == calendar2.get(Calendar.YEAR) &&
            calendar1.get(Calendar.DAY_OF_YEAR) == calendar2.get(Calendar.DAY_OF_YEAR)
}

/**
 * @return headline to show above a list entry with [timestamp] when it starts a new day compared
 *         to the entry before it ([previousTimestamp], null for the first entry), null otherwise.
 *         Entries without a timestamp (not confirmed yet) get no headline.
 */
fun getDayHeadline(timestamp: Long, previousTimestamp: Long?): String? =
    if (timestamp <= 0) null
    else if (previousTimestamp != null && previousTimestamp > 0 && isSameLocalDay(timestamp, previousTimestamp)) null
    else millisecondsToLocalDate(timestamp)

fun millisecondsToLocalTime(milliseconds: Long): String {
    val calendar = Calendar.getInstance()
    calendar.timeInMillis = milliseconds
    return DateFormat.getDateTimeInstance(DateFormat.DEFAULT, DateFormat.SHORT, Locale.getDefault()).format(calendar.time)
}