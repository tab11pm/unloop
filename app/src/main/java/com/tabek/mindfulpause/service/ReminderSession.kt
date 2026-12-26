package com.tabek.mindfulpause.service

import com.tabek.mindfulpause.data.ReminderConfig

/** Monotonic deadlines for one uninterrupted foreground session. */
internal class ReminderSession {
    private var targetPackage: String? = null
    private var deadlineMs: Long? = null
    private var awaitingChoice = false
    private var startedAt = 0L

    fun start(packageName: String, nowMs: Long, intervalMs: Long) {
        startedAt = nowMs
        targetPackage = packageName
        deadlineMs = nowMs + intervalMs
        awaitingChoice = false
    }

    fun cancel() {
        targetPackage = null
        deadlineMs = null
        awaitingChoice = false
    }

    fun takeDue(nowMs: Long, foregroundPackage: String?, screenActive: Boolean): String? {
        if (!screenActive || foregroundPackage != targetPackage) {
            cancel()
            return null
        }
        val deadline = deadlineMs ?: return null
        if (nowMs < deadline) return null
        deadlineMs = null
        awaitingChoice = true
        return targetPackage
    }

    fun snooze(packageName: String, nowMs: Long): Boolean {
        if (!awaitingChoice || targetPackage != packageName) return false
        // Snoozing continues the same visit.
        val began = startedAt
        start(packageName, nowMs, SNOOZE_MS)
        startedAt = began
        return true
    }

    /** Whole minutes since the user entered the app. */
    fun minutes(nowMs: Long): Int = ((nowMs - startedAt) / 60_000).toInt()

    companion object {
        val SNOOZE_MS = ReminderConfig.SNOOZE_MS
    }
}
