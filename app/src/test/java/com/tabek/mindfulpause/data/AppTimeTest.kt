package com.tabek.mindfulpause.data

import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class AppTimeTest {
    private val hour = Loss.HOUR_MS
    private val now = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 26, 22, 44, 0) }.timeInMillis
    private val starts = dayStarts(now)

    private fun clock(block: ForegroundClock.() -> Unit) = ForegroundClock(starts).apply(block).finish(now)

    @Test fun splitsASessionAtLocalMidnight() {
        val midnight = starts[6]
        val days = clock {
            event(ForegroundClock.RESUMED, "a", "Main", midnight - hour)
            event(ForegroundClock.PAUSED, "a", "Main", midnight + 2 * hour)
        }.getValue("a")
        assertEquals(hour, days[5])
        assertEquals(2 * hour, days[6])
        assertEquals(3 * hour, days.sum())
    }

    @Test fun movingBetweenScreensOfOneAppIsOneSession() {
        val t = starts[6]
        val days = clock {
            event(ForegroundClock.RESUMED, "a", "List", t)
            event(ForegroundClock.RESUMED, "a", "Video", t + 10)
            event(ForegroundClock.PAUSED, "a", "List", t + 20)
            event(ForegroundClock.STOPPED, "a", "List", t + 30)
            event(ForegroundClock.PAUSED, "a", "Video", t + hour)
            event(ForegroundClock.STOPPED, "a", "Video", t + 2 * hour)
        }.getValue("a")
        assertEquals(hour, days[6])
    }

    @Test fun screenOffClosesAndAnOpenAppRunsUntilNow() {
        val t = starts[6]
        val result = clock {
            event(ForegroundClock.PAUSED, "stray", "Main", t)
            event(ForegroundClock.RESUMED, "a", "Main", t)
            event(ForegroundClock.SCREEN_OFF, "", null, t + hour)
            event(ForegroundClock.RESUMED, "b", "Main", now - hour)
        }
        assertEquals(hour, result.getValue("a")[6])
        assertEquals(hour, result.getValue("b")[6])
        assertNull(result["stray"])
    }

    @Test fun daysFollowTheCalendarThroughClockChanges() {
        val zone = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Europe/Berlin"))
            val monday = Calendar.getInstance().apply { set(2026, Calendar.OCTOBER, 26, 12, 0, 0) }.timeInMillis
            val lengths = dayStarts(monday).toList().zipWithNext { a, b -> b - a }
            assertEquals(25 * hour, lengths.last())
            assertTrue(lengths.dropLast(1).all { it == 24 * hour })
        } finally {
            TimeZone.setDefault(zone)
        }
    }

    @Test fun lossIsNeverRoundedUpWhenItIsAFact() {
        assertNull(Loss.of(hour - 1))
        assertEquals("1 час", Loss.of(hour)!!.run { label(count) })
        assertEquals("23 часа", Loss.of(24 * hour - 1)!!.run { label(count) })
        assertEquals("7 дней", Loss.of((7.7 * 24 * hour).toLong())!!.run { label(count) })
        assertEquals("21 день", Loss.forecast(yearAtPace(588 * 60_000L))!!.run { label(count) })
    }

    @Test fun periodsNeverContradictEachOther() {
        val app = AppTime("a", listOf(1, 2, 3, 4, 5, 6, 7), TimeSince(10, 0))
        assertEquals(7, app.total(Period.TODAY))
        assertEquals(28, app.total(Period.WEEK))
        assertEquals(28, app.total(Period.ALL))
        assertEquals(500, app.copy(since = TimeSince(500, 0)).total(Period.ALL))
    }

    @Test fun russianWords() {
        assertEquals(listOf("дней", "день", "дня", "дней", "дней", "дней", "день", "дня"),
            listOf(0, 1, 2, 5, 11, 12, 21, 22).map(::daysWord))
        assertEquals("3 ч 36 мин", formatDuration(216 * 60_000L))
        assertEquals("2 ч", formatDuration(2 * hour))
        assertEquals("< 1 мин", formatDuration(30_000))
        assertEquals("При таком темпе это 511 часов: 3 месяца работы на полный день",
            workEquivalent(yearAtPace(588 * 60_000L)))
        assertNull(workEquivalent(10 * hour))
        assertEquals("26 декабря", formatDate(now, now))
        assertEquals("26 декабря 2026", formatDate(now, now + 30L * 24 * hour))
    }

    @Test fun everyPeriodHasItsOwnChart() {
        val key = monthKey(now)
        val app = AppTime("a", listOf(1, 2, 3, 4, 5, 6, 7).map { it * hour }, TimeSince(500 * hour, 0),
            today = listOf(0, 0, 0, 1, 2, 0, 1, 3).map { it * hour }, months = mapOf(key - 2 to 80 * hour, key to 70 * hour))
        val today = chart(listOf(app, app), Period.TODAY, now)
        assertEquals(listOf("0", "3", "6", "9", "12", "15", "18", "21"), today.map { it.label })
        // The bars add up to the number above them.
        assertEquals(2 * app.total(Period.TODAY), today.sumOf { it.ms })
        assertEquals("21", today.single { it.current }.label)
        val week = chart(listOf(app), Period.WEEK, now)
        assertEquals(listOf("Вс", "Пн", "Вт", "Ср", "Чт", "Пт", "Сб"), week.map { it.label })
        assertEquals(app.total(Period.WEEK), week.sumOf { it.ms })
        // A month without use stays on the axis.
        val all = chart(listOf(app), Period.ALL, now)
        assertEquals(listOf("окт", "ноя", "дек"), all.map { it.label })
        assertEquals(listOf(80 * hour, 0L, 70 * hour), all.map { it.ms })
        assertEquals(1, chart(listOf(app.copy(months = emptyMap())), Period.ALL, now).size)
    }

    @Test fun todaySplitsIntoThreeHourParts() {
        val midnight = starts[6]
        val clock = ForegroundClock(dayParts(midnight))
        clock.event(ForegroundClock.RESUMED, "a", "Main", midnight - hour)
        clock.event(ForegroundClock.PAUSED, "a", "Main", midnight + 4 * hour)
        assertEquals(listOf(3 * hour, hour, 0L, 0L, 0L, 0L, 0L, 0L), clock.finish(now).getValue("a").toList())
    }

    @Test fun barLabelsStayShort() {
        assertEquals(listOf("", "0:05", "1:55", "9:59", "10 ч", "84 ч"),
            listOf(0L, 5L, 115L, 599L, 600L, 5028L).map { formatBar(it * 60_000) })
    }
}
