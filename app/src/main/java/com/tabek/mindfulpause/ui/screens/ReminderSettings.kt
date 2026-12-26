package com.tabek.mindfulpause.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.tabek.mindfulpause.data.ReminderConfig

@Composable
fun ReminderSettings(
    config: ReminderConfig,
    onEnabled: (Boolean) -> Unit,
    onInterval: (Int) -> Unit,
) {
    GlassCard {
        ToggleRow(
            title = "Напомнить выйти",
            subtitle = if (config.enabled) "Первый вопрос через" else "Спросит, закончил ли ты дела в приложении",
            checked = config.enabled,
            onCheckedChange = onEnabled,
        )
        AnimatedVisibility(config.enabled) {
            Box(Modifier.padding(start = 8.dp, end = 8.dp, bottom = 8.dp)) {
                GlassTabs(ReminderConfig.INTERVALS.map { "$it мин" }, ReminderConfig.INTERVALS.indexOf(config.intervalMinutes)) {
                    onInterval(ReminderConfig.INTERVALS[it])
                }
            }
        }
    }
}
