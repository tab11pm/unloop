package com.tabek.mindfulpause.data

import java.util.Calendar
import kotlin.math.roundToInt

const val USAGE_DAYS = 7
internal const val DAY_PARTS = 8 // three hours each
private const val CHART_MONTHS = 6

/** [ms] of use counted from [sinceMs], the moment Android's own history starts. */
data class TimeSince(val ms: Long, val sinceMs: Long)

/**
 * [days] run from oldest to newest, the last one is today. [today] splits today into [DAY_PARTS],
 * [months] is keyed by [monthKey] and covers only what Android still remembers by month.
 */
data class AppTime(
    val packageName: String, val days: List<Long>, val since: TimeSince?,
    val today: List<Long> = emptyList(), val months: Map<Int, Long> = emptyMap(),
) {
    val week: Long get() = days.sum()
    fun total(period: Period): Long = when (period) {
        Period.TODAY -> days.last()
        Period.WEEK -> week
        // The two histories come from different records, so never show less than the week we just showed.
        Period.ALL -> maxOf(since?.ms ?: 0L, week)
    }
}

/** What a year costs at the pace of the last week. */
fun yearAtPace(weekMs: Long): Long = weekMs * 365 / USAGE_DAYS
fun wholeDays(ms: Long): Int = (ms.toDouble() / EventLog.DAY_MS).roundToInt()

data class Bar(val label: String, val ms: Long, val current: Boolean = false)

private val weekdays = listOf("Вс", "Пн", "Вт", "Ср", "Чт", "Пт", "Сб")
private val shortMonths = listOf("янв", "фев", "мар", "апр", "май", "июн", "июл", "авг", "сен", "окт", "ноя", "дек")

/** The chart always explains the number above it: hours of today, days of the week or months. */
fun chart(times: List<AppTime>, period: Period, now: Long): List<Bar> = when (period) {
    Period.TODAY -> {
        val hour = calendar(now).get(Calendar.HOUR_OF_DAY)
        List(DAY_PARTS) { i ->
            val from = i * 24 / DAY_PARTS
            Bar("$from", times.sumOf { it.today.getOrElse(i) { 0L } }, hour / (24 / DAY_PARTS) == i)
        }
    }
    Period.WEEK -> dayStarts(now).mapIndexed { i, start ->
        Bar(weekdays[calendar(start).get(Calendar.DAY_OF_WEEK) - 1], times.sumOf { it.days[i] }, i == USAGE_DAYS - 1)
    }
    Period.ALL -> {
        val last = monthKey(now)
        val first = maxOf(times.flatMap { it.months.keys }.minOrNull() ?: last, last - CHART_MONTHS + 1)
        (first..last).map { key -> Bar(shortMonths[key % 12], times.sumOf { it.months[key] ?: 0L }, key == last) }
    }
}

private fun calendar(ms: Long) = Calendar.getInstance().apply { timeInMillis = ms }
internal fun monthKey(ms: Long) = calendar(ms).run { get(Calendar.YEAR) * 12 + get(Calendar.MONTH) }

/** Starts of the three-hour parts of the day that begins at [midnight]. */
internal fun dayParts(midnight: Long) = LongArray(DAY_PARTS) { i ->
    calendar(midnight).apply { set(Calendar.HOUR_OF_DAY, i * 24 / DAY_PARTS) }.timeInMillis
}

/** Local midnights of the last [USAGE_DAYS] days, oldest first. */
internal fun dayStarts(now: Long): LongArray {
    val c = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
        add(Calendar.DAY_OF_YEAR, 1 - USAGE_DAYS)
    }
    return LongArray(USAGE_DAYS) { c.timeInMillis.also { c.add(Calendar.DAY_OF_YEAR, 1) } }
}

/** Turns activity events into foreground time per app and calendar day. */
internal class ForegroundClock(private val starts: LongArray) {
    private class Open(val since: Long, val activities: MutableSet<String?>)

    val from: Long get() = starts.first()
    private val open = HashMap<String, Open>()
    private val totals = HashMap<String, LongArray>()

    fun event(type: Int, pkg: String, activity: String?, time: Long) {
        when (type) {
            RESUMED -> open.getOrPut(pkg) { Open(time, mutableSetOf()) }.activities.add(activity)
            PAUSED, STOPPED -> open[pkg]?.let {
                it.activities.remove(activity)
                if (it.activities.isEmpty()) close(pkg, time)
            }
            SCREEN_OFF, SHUTDOWN -> closeAll(time)
        }
    }

    fun finish(now: Long): Map<String, LongArray> {
        closeAll(now)
        return totals
    }

    private fun closeAll(time: Long) = open.keys.toList().forEach { close(it, time) }

    private fun close(pkg: String, end: Long) {
        val start = open.remove(pkg)?.since ?: return
        val days = totals.getOrPut(pkg) { LongArray(starts.size) }
        for (i in starts.indices) {
            val next = if (i < starts.lastIndex) starts[i + 1] else Long.MAX_VALUE
            days[i] += (minOf(end, next) - maxOf(start, starts[i])).coerceAtLeast(0)
        }
    }

    // UsageEvents.Event names three of these only from API 28-29, but the numbers are older.
    companion object {
        const val RESUMED = 1
        const val PAUSED = 2
        const val SCREEN_OFF = 16
        const val STOPPED = 23
        const val SHUTDOWN = 26
    }
}

// ---- Words. The UI is Russian-only whatever the device locale is. ----

internal fun plural(n: Int, one: String, few: String, many: String): String = when {
    n % 10 == 1 && n % 100 != 11 -> one
    n % 10 in 2..4 && n % 100 !in 12..14 -> few
    else -> many
}

internal fun daysWord(n: Int) = plural(n, "день", "дня", "дней")
internal fun hoursWord(n: Int) = plural(n, "час", "часа", "часов")
internal fun minutesWord(n: Int) = plural(n, "минута", "минуты", "минут")
internal fun timesWord(n: Int) = plural(n, "раз", "раза", "раз")

internal fun formatDuration(ms: Long): String {
    val minutes = ms / 60_000
    return when {
        minutes < 1 -> "< 1 мин"
        minutes < 60 -> "$minutes мин"
        minutes % 60 == 0L -> "${minutes / 60} ч"
        else -> "${minutes / 60} ч ${minutes % 60} мин"
    }
}

private val months = listOf("января", "февраля", "марта", "апреля", "мая", "июня", "июля", "августа",
    "сентября", "октября", "ноября", "декабря")

/** Short enough to stand over a bar. */
internal fun formatBar(ms: Long): String {
    val minutes = ms / 60_000
    return when {
        minutes == 0L -> ""
        minutes >= 600 -> "${(minutes + 30) / 60} ч"
        else -> "${minutes / 60}:${(minutes % 60).toString().padStart(2, '0')}"
    }
}

/** "27 октября", with the year only when it is not the current one. */
internal fun formatDate(ms: Long, now: Long): String {
    val date = Calendar.getInstance().apply { timeInMillis = ms }
    val year = date.get(Calendar.YEAR)
    val current = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.YEAR)
    return "${date.get(Calendar.DAY_OF_MONTH)} ${months[date.get(Calendar.MONTH)]}" +
        if (year == current) "" else " $year"
}

/** A loss as one countable number: full days, or hours while there is less than a day. */
internal data class Loss(val count: Int, val inDays: Boolean) {
    fun label(n: Int) = "$n " + if (inDays) daysWord(n) else hoursWord(n)

    companion object {
        /** Null below an hour: too little to be worth showing. */
        fun of(ms: Long): Loss? = when {
            ms >= EventLog.DAY_MS -> Loss((ms / EventLog.DAY_MS).toInt(), true)
            ms >= HOUR_MS -> Loss((ms / HOUR_MS).toInt(), false)
            else -> null
        }

        /** The same for a forecast, rounded instead of cut: it is an estimate anyway. */
        fun forecast(ms: Long): Loss? = if (ms >= EventLog.DAY_MS) Loss(wholeDays(ms), true) else of(ms)

        const val HOUR_MS = 3_600_000L
    }
}

/** "511 часов: 3 месяца работы на полный день". Null when there is no month or week to speak of. */
internal fun workEquivalent(ms: Long): String? {
    val hours = (ms / Loss.HOUR_MS).toInt()
    val workdays = hours / 8
    val size = when {
        workdays >= 42 -> (workdays / 21).let { "$it ${plural(it, "месяц", "месяца", "месяцев")} работы на полный день" }
        workdays >= 2 -> "$workdays ${plural(workdays, "рабочий день", "рабочих дня", "рабочих дней")}"
        else -> return null
    }
    return "При таком темпе это $hours ${hoursWord(hours)}: $size"
}
