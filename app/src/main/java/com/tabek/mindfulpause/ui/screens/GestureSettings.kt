package com.tabek.mindfulpause.ui.screens

import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import com.tabek.mindfulpause.data.PauseConfig
import com.tabek.mindfulpause.ui.theme.Divider

@Composable
fun GestureSettings(
    config: PauseConfig,
    onBreathing: (Boolean) -> Unit,
    onTimer: (Boolean) -> Unit,
) {
    GlassCard {
        ToggleRow(
            title = "Время на вдох",
            subtitle = "${config.breathingSeconds} с на вдох с начала паузы",
            checked = config.breathingEnabled,
            onCheckedChange = onBreathing,
        )
        HorizontalDivider(color = Divider, thickness = 1.dp)

        ToggleRow(
            title = "Задержка свайпа",
            subtitle = "Свайп откроется через ${config.timerSeconds} с после входа в портал",
            checked = config.timerEnabled,
            onCheckedChange = onTimer,
        )
    }
}
