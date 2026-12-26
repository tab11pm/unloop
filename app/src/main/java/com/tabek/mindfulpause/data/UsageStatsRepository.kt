package com.tabek.mindfulpause.data

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import android.os.Process

/** Check if the user has granted PACKAGE_USAGE_STATS permission. */
fun hasUsageStatsPermission(context: Context): Boolean {
    val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
    // unsafeCheckOpNoThrow exists only on API 29+; on API 26-28 the equivalent
    // is the now-deprecated checkOpNoThrow. minSdk is 26, so guard the call.
    @Suppress("DEPRECATION")
    val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        appOps.unsafeCheckOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName,
        )
    } else {
        appOps.checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,
            Process.myUid(),
            context.packageName,
        )
    }
    return mode == AppOpsManager.MODE_ALLOWED
}

/**
 * Foreground time per app over the last [USAGE_DAYS] calendar days, so an app that
 * wasn't used today but was used earlier in the week still counts.
 *
 * Requires PACKAGE_USAGE_STATS permission granted in system settings.
 */
fun getUsageStats(context: Context): Map<String, Long> =
    usageByDay(context).mapValues { it.value.sum() }.filterValues { it > 0 }

/** The same week and the long-run totals for the apps the user pauses, longest first. */
fun getAppTimes(context: Context, packages: Set<String>): List<AppTime> {
    val days = ForegroundClock(dayStarts(System.currentTimeMillis()))
    val parts = ForegroundClock(dayParts(dayStarts(System.currentTimeMillis()).last()))
    val now = readEvents(context, days, parts)
    val week = days.finish(now)
    val today = parts.finish(now)
    val longest = longestTotals(context)
    val months = monthlyTotals(context)
    return packages.map { pkg ->
        AppTime(pkg, week[pkg]?.toList() ?: List(USAGE_DAYS) { 0L }, longest[pkg],
            today[pkg]?.toList().orEmpty(), months[pkg].orEmpty())
    }.filter { it.week > 0 || it.since != null }.sortedByDescending { it.week }
}

/** Everything Android remembers about [pkg], or null when it has nothing. */
fun getLongestTotal(context: Context, pkg: String): TimeSince? = longestTotals(context)[pkg]

// INTERVAL_DAILY buckets start at the hour the device happened to roll over, not at midnight.
// Events give honest days. Android keeps them a little longer than a week.
private fun usageByDay(context: Context): Map<String, LongArray> {
    val clock = ForegroundClock(dayStarts(System.currentTimeMillis()))
    return clock.finish(readEvents(context, clock))
}

/** Feeds the same events to every clock and returns the moment they were read. */
private fun readEvents(context: Context, vararg clocks: ForegroundClock): Long {
    val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    val now = System.currentTimeMillis()
    val events = usm.queryEvents(clocks.minOf { it.from }, now) ?: return now
    val event = UsageEvents.Event()
    while (events.getNextEvent(event)) for (clock in clocks) {
        clock.event(event.eventType, event.packageName.orEmpty(), event.className, event.timeStamp)
    }
    return now
}

// Android's "month" is 30 days from its own rollover, so a bucket goes to the month its middle falls into.
private fun monthlyTotals(context: Context): Map<String, Map<Int, Long>> {
    val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    val now = System.currentTimeMillis()
    return usm.queryUsageStats(UsageStatsManager.INTERVAL_MONTHLY, now - 200 * EventLog.DAY_MS, now).orEmpty()
        .filter { it.totalTimeInForeground > 0 }
        .groupBy { it.packageName }
        .mapValues { (_, buckets) ->
            buckets.groupBy { monthKey(it.firstTimeStamp / 2 + it.lastTimeStamp / 2) }
                .mapValues { (_, same) -> same.sumOf { it.totalTimeInForeground } }
        }
}

// Yearly buckets are the longest history Android offers. They start whenever the device rolled over,
// so callers must show the real start date instead of assuming January.
private fun longestTotals(context: Context): Map<String, TimeSince> {
    val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    val now = System.currentTimeMillis()
    return usm.queryUsageStats(UsageStatsManager.INTERVAL_YEARLY, now - 365 * EventLog.DAY_MS, now).orEmpty()
        .filter { it.totalTimeInForeground > 0 }
        .groupBy { it.packageName }
        .mapValues { (_, buckets) ->
            TimeSince(buckets.sumOf { it.totalTimeInForeground }, buckets.minOf { it.firstTimeStamp })
        }
}
