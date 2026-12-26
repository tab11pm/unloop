package com.tabek.mindfulpause.ui.screens

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tabek.mindfulpause.data.*
import com.tabek.mindfulpause.ui.MainViewModel
import com.tabek.mindfulpause.ui.StatsState
import com.tabek.mindfulpause.ui.motion.*
import com.tabek.mindfulpause.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal val Period.title get() = when (this) {
    Period.TODAY -> "Сегодня"
    Period.WEEK -> "Неделя"
    Period.ALL -> "Всё время"
}

@Composable
fun StatsScreen(vm: MainViewModel) {
    val state by vm.stats.collectAsState()
    val times by vm.appTimes.collectAsState()
    val hasUsage by vm.hasUsagePermission.collectAsState()
    val installed by vm.installedApps.collectAsState()
    val limits by vm.dailyLimits.collectAsState()
    val blocks by vm.timedBlocks.collectAsState()
    val context = LocalContext.current

    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    var limiting by rememberSaveable { mutableStateOf<String?>(null) }
    val covered = detail != null || showAll
    val sounds = LocalSounds.current
    fun closeAll() { sounds?.close(); showAll = false }
    fun closeDetail() { sounds?.close(); detail = null }
    val breakdowns = remember(times) { times?.map { AppBreakdown(it.packageName, 0, 0) } }
    val art = rememberArt(breakdowns)

    Box(Modifier.fillMaxSize().background(Midnight)) {
        Box(if (covered) Modifier.clearAndSetSemantics {} else Modifier) {
            StatsContent(state, times, hasUsage, art, vm.introPlayed, { vm.introPlayed = true }, vm::setPeriod,
                openApp = { detail = it }, openAll = { showAll = true },
                requestUsage = { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) })
        }
        if (showAll) {
            BackHandler { closeAll() }
            Box(if (detail != null) Modifier.clearAndSetSemantics {} else Modifier) {
                AllApps(times.orEmpty(), state.period, art, ::closeAll) { detail = it }
            }
        }
        detail?.let { pkg ->
            BackHandler { closeDetail() }
            AppDetail(art.art(pkg), times?.firstOrNull { it.packageName == pkg } ?: AppTime(pkg, List(USAGE_DAYS) { 0L }, null),
                state.summary?.perApp?.firstOrNull { it.packageName == pkg }, state.period, limits[pkg],
                onLimit = { limiting = pkg }, onClose = ::closeDetail)
        }
    }
    limiting?.let { pkg ->
        val now by produceState(System.currentTimeMillis()) {
            while (true) {
                delay(1000)
                value = System.currentTimeMillis()
            }
        }
        BlockSheet(
            app = installed.firstOrNull { it.packageName == pkg } ?: AppInfo(pkg, art.art(pkg).label, null),
            now = now, activeBlock = blocks[pkg], dailyLimit = limits[pkg],
            onBlock = { vm.blockApp(pkg, it); limiting = null },
            onUnblock = { vm.unblockApp(pkg); limiting = null },
            onSetLimit = { vm.setDailyLimit(pkg, it) },
            onDismiss = { limiting = null },
        )
    }
}

@Composable
internal fun StatsContent(
    state: StatsState, times: List<AppTime>?, hasUsage: Boolean, art: Map<String, AppArt>,
    played: Boolean, markPlayed: () -> Unit, setPeriod: (Period) -> Unit,
    openApp: (String) -> Unit, openAll: () -> Unit, requestUsage: () -> Unit,
) {
    val motion = motionEnabled()
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val week = times?.sumOf { it.week } ?: 0L
    val loss = Loss.forecast(yearAtPace(week))
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val screen = maxHeight
        val toWeek = with(LocalDensity.current) { screen.roundToPx() }
        // Wait for the year instead of showing the lower blocks and then pushing them away.
        val loading = hasUsage && times == null
        Column(Modifier.fillMaxSize().verticalScroll(scroll)) {
            if (loss != null) {
                YearHero(loss, yearAtPace(week), screen, motion, played, markPlayed) {
                    scope.launch { if (motion) scroll.animateScrollTo(toWeek, tween(620)) else scroll.scrollTo(toWeek) }
                }
            } else {
                Text("Статистика", Modifier.padding(start = 20.dp, top = 28.dp).semantics { heading() },
                    color = TextPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            }
            if (!loading) Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 28.dp)) {
                GlassTabs(Period.entries.map { it.title }, state.period.ordinal) { setPeriod(Period.entries[it]) }
                Spacer(Modifier.height(24.dp))
                when {
                    !hasUsage -> UsageRequest(requestUsage)
                    times.isNullOrEmpty() -> Note("Пока пусто", "Когда ты откроешь приложение, для которого включена пауза, здесь появится время в нём.")
                    else -> {
                        WeekBlock(times, state.period, motion)
                        Spacer(Modifier.height(32.dp))
                        AppsBlock(times, state.period, art, motion, openApp, openAll)
                    }
                }
                Spacer(Modifier.height(28.dp))
                val summary = state.summary
                when {
                    state.failed -> {
                        Text("Не удалось загрузить историю пауз", color = TextPrimary)
                        TextButton(onClick = tapping { setPeriod(state.period) }) { Text("Повторить", color = Ice) }
                    }
                    summary != null && summary.total > 0 -> Decisions(summary, motion)
                }
            }
        }
    }
}

// ---- The year ----

@Composable
private fun YearHero(
    loss: Loss, yearMs: Long, screen: androidx.compose.ui.unit.Dp, motion: Boolean,
    played: Boolean, markPlayed: () -> Unit, down: () -> Unit,
) {
    val timing = remember(loss) { LossTiming(if (loss.inDays) loss.count else 0, 40, hold = 700f, maxStep = 170f, flight = 1500f, span = 3600f) }
    val total = timing.end + 800f
    val clock = remember { Animatable(if (played || !motion) total else 0f) }
    val sounds by rememberUpdatedState(LocalSounds.current)
    var replay by remember { mutableIntStateOf(0) }
    LaunchedEffect(timing, motion, replay) {
        if (!motion || (played && replay == 0)) {
            clock.snapTo(total)
            return@LaunchedEffect
        }
        clock.snapTo(0f)
        withFrameNanos { }
        markPlayed()
        var fallen = 0
        clock.animateTo(total, tween(total.toInt(), easing = LinearEasing)) {
            val now = timing.departed(value)
            if (now > fallen) sounds?.day(now, timing.embers)
            fallen = now
        }
    }
    val shown by remember(timing) { derivedStateOf { if (loss.inDays) timing.shown(timing.departed(clock.value)) else loss.count } }
    val late = Modifier.graphicsLayer { alpha = ((clock.value - (timing.end - timing.flight)) / 800f).unit() }
    Column(
        Modifier.fillMaxWidth().heightIn(min = screen).drawBehind {
            drawRect(Brush.radialGradient(0f to Color(0xFF373382).copy(.78f), .62f to Iris.copy(.08f), 1f to Iris.copy(0f),
                center = Offset(size.width / 2, size.height * .34f), radius = size.width * .9f))
        }.padding(top = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Text("Статистика", Modifier.fillMaxWidth().padding(horizontal = 20.dp).semantics { heading() },
            color = TextPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        BoxWithConstraints(Modifier.fillMaxWidth().height((screen - 260.dp).coerceIn(300.dp, 520.dp))) {
            // The same geometry FallingRing draws in.
            val unit = minOf(maxWidth / 350f, maxHeight / 500f)
            FallingRing(timing, { clock.value }, Modifier.matchParentSize())
            Column(
                Modifier.align(Alignment.TopCenter).offset(y = unit * 52f).size(unit * 244f)
                    .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null,
                        onClickLabel = "Проиграть ещё раз") { replay++ }
                    .clearAndSetSemantics {
                        contentDescription = "${loss.label(loss.count)} уйдёт за год"
                        onClick("Проиграть ещё раз") { replay++; true }
                    },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                val size = unit.value * (if (loss.label(loss.count).length > 7) 44f else 54f)
                // The circle doesn't grow with the system font, so neither does the number inside it.
                val font = LocalDensity.current.fontScale
                Text(loss.label(shown), color = Color.White, fontSize = (size / font).sp, lineHeight = (size * 1.12f / font).sp,
                    fontWeight = FontWeight.Bold, letterSpacing = (-1.6).sp, softWrap = false)
                Text("уйдёт за год", color = Mist, fontSize = (unit.value * 18f / font).sp)
            }
        }
        Column(Modifier.padding(horizontal = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("Каждая точка — день твоего года.", color = TextPrimary, fontSize = 18.sp, lineHeight = 25.sp, textAlign = TextAlign.Center)
            Text(if (loss.inDays) "${loss.count} из них ${plural(loss.count, "уйдёт", "уйдут", "уйдут")} в экран." else "Меньше одного уйдёт в экран.",
                late, color = TextPrimary, fontSize = 18.sp, lineHeight = 25.sp, textAlign = TextAlign.Center)
            workEquivalent(yearMs)?.let {
                Text("$it.", late.padding(top = 7.dp).widthIn(max = 290.dp), color = Mist, fontSize = 14.sp,
                    lineHeight = 19.sp, textAlign = TextAlign.Center)
            }
        }
        DownHint(motion, down)
    }
}

@Composable
private fun DownHint(motion: Boolean, onClick: () -> Unit) {
    val sounds = LocalSounds.current
    val wave = if (motion) rememberInfiniteTransition(label = "Вниз").animateFloat(0f, 1f,
        infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "Вниз") else null
    Canvas(Modifier.padding(top = 6.dp, bottom = 10.dp).size(56.dp, 60.dp)
        .clickable(onClickLabel = "Листать вниз", role = Role.Button, onClick = { sounds?.open(); onClick() })
        .semantics { contentDescription = "Листать вниз" }) {
        val dp = 1.dp.toPx()
        val stroke = Stroke(2.4f * dp, cap = StrokeCap.Round, join = StrokeJoin.Round)
        repeat(3) { i ->
            val light = wave?.let { .2f + .8f * chevron(it.value - i * .1f) } ?: (.35f + .3f * i)
            val drop = wave?.let { 4f * chevron(it.value - i * .1f) } ?: 0f
            val y = (11f + 13f * i + drop) * dp
            val path = Path().apply {
                moveTo(center.x - 12 * dp, y); lineTo(center.x, y + 11 * dp); lineTo(center.x + 12 * dp, y)
            }
            drawPath(path, Iris.copy(.3f * light), style = Stroke(7f * dp, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(path, Color(0xFFF1F5FF).copy(light), style = stroke)
        }
    }
}

private fun chevron(wave: Float): Float {
    val u = (wave + 1f) % 1f
    return if (u < .25f) (u / .25f).smooth() else (1f - (u - .25f) / .45f).smooth()
}

// ---- Blocks that play when they scroll into view ----

/** A clock in milliseconds that starts the first time its block is seen and can be replayed. */
private class Reveal(val length: Int, still: Boolean) {
    val clock = Animatable(if (still) length.toFloat() else 0f)
    var run by mutableIntStateOf(0)
    fun Modifier.whenSeen() = onGloballyPositioned {
        // boundsInRoot is already clipped by the scrolling viewport.
        if (run == 0 && it.boundsInRoot().height >= it.size.height * .55f) run = 1
    }
    /** A cue sounds once as its moment passes. After a stalled frame, never play a backlog. */
    fun play(cues: Map<Int, InterfaceSounds.() -> Unit>, previous: Float, now: Float, sounds: InterfaceSounds?) {
        if (sounds != null) cues.forEach { (at, cue) -> if (at > previous && at <= now && now - at < 120f) sounds.cue() }
    }
    fun part(start: Int, duration: Int): Float = ((clock.value - start) / duration).unit().let { 1f - (1f - it) * (1f - it) * (1f - it) }
}

@Composable
private fun rememberReveal(
    length: Int, motion: Boolean, key: Any?, cues: Map<Int, InterfaceSounds.() -> Unit>,
): Reveal {
    val sounds by rememberUpdatedState(LocalSounds.current)
    val score by rememberUpdatedState(cues)
    val reveal = remember { Reveal(length, !motion) }
    LaunchedEffect(motion, reveal.run, key) {
        if (!motion) reveal.clock.snapTo(length.toFloat())
        else if (reveal.run > 0) {
            reveal.clock.snapTo(0f)
            var previous = 0f
            reveal.clock.animateTo(length.toFloat(), tween(length, easing = LinearEasing)) {
                reveal.play(score, previous, value, sounds)
                previous = value
            }
        }
    }
    return reveal
}

@Composable
private fun WeekBlock(times: List<AppTime>, period: Period, motion: Boolean) {
    val total = times.sumOf { it.total(period) }
    val bars = remember(times, period) { chart(times, period, System.currentTimeMillis()) }
    val top = bars.maxOf { it.ms }
    val reveal = rememberReveal(2200, motion, period, buildMap {
        put(1) { rise() }
        bars.forEachIndexed { i, bar -> if (bar.ms > 0) put(200 + i * 100) { bar(bar.ms.toFloat() / top) } }
        if (top > 0) put(1600) { peak() }
    })
    val average = times.sumOf { it.week } / USAGE_DAYS
    Column(with(reveal) { Modifier.whenSeen() }) {
        Text(formatDuration((total * reveal.part(200, 1500)).toLong()),
            Modifier.fillMaxWidth().clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null,
                onClickLabel = "Проиграть ещё раз") { reveal.run++ }
                .clearAndSetSemantics {
                    contentDescription = "${formatDuration(total)}, ${period.title}"
                    onClick("Проиграть ещё раз") { reveal.run++; true }
                },
            color = TextPrimary, fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp)
        val since = times.mapNotNull { it.since?.sinceMs }.minOrNull()
        Text(if (period == Period.ALL && since != null) "С ${formatDate(since, System.currentTimeMillis())}. На графике последние месяцы"
            else (if (period == Period.TODAY) "По часам. " else "") + "В среднем ${formatDuration(average)} в день",
            Modifier.padding(top = 4.dp, bottom = 18.dp), color = Mist, fontSize = 15.sp)
        Bars(bars, period, reveal)
    }
}

private fun Bar.spoken(period: Period) = when (period) {
    Period.TODAY -> "с $label часов"
    else -> label
}

@Composable
private fun Bars(bars: List<Bar>, period: Period, reveal: Reveal) {
    val top = bars.maxOf { it.ms }.coerceAtLeast(1)
    val peakAt = bars.indexOfFirst { it.ms == top }
    Row(Modifier.fillMaxWidth().clearAndSetSemantics {
        contentDescription = "Время по частям: " + bars.filter { it.ms > 0 }.joinToString { "${it.spoken(period)} ${formatDuration(it.ms)}" }
    }, horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
        bars.forEachIndexed { i, item ->
            val peak = i == peakAt
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(formatBar(item.ms), color = if (peak) TextPrimary else Mist,
                    fontSize = 13.sp, fontWeight = if (peak) FontWeight.SemiBold else FontWeight.Normal, softWrap = false)
                Spacer(Modifier.height(8.dp))
                // The slot keeps its final height, so the numbers above don't jump while the bars grow.
                Canvas(Modifier.width(26.dp).height((128f * item.ms / top).coerceAtLeast(4f).dp)) {
                    val height = size.height * reveal.part(200 + i * 100, 1000)
                    val at = Offset(0f, size.height - height)
                    val bar = androidx.compose.ui.geometry.Size(size.width, height)
                    val radius = androidx.compose.ui.geometry.CornerRadius(minOf(size.width, height) / 2)
                    if (item.ms == 0L) return@Canvas drawRoundRect(SurfaceElevated, at, bar, radius)
                    drawRoundRect(Brush.verticalGradient(0f to Accent, .4f to Iris, 1f to Color(0xFF3B3690), startY = at.y, endY = size.height),
                        at, bar, radius)
                    if (peak) drawRoundRect(Brush.verticalGradient(0f to Color(0xFFFFD2B8), .22f to Ember, 1f to EmberDeep, startY = at.y, endY = size.height),
                        at, bar, radius, alpha = reveal.part(1600, 600))
                }
                Spacer(Modifier.height(8.dp))
                Text(item.label, color = if (item.current) TextPrimary else TextMuted, fontSize = 13.sp, softWrap = false,
                    fontWeight = if (item.current) FontWeight.SemiBold else FontWeight.Normal)
            }
        }
    }
}

/** Up to five apps fit as they are. Beyond that the small ones share one row. */
internal fun <T> topApps(apps: List<T>): List<T> = if (apps.size <= 5) apps else apps.take(4)

@Composable
private fun AppsBlock(
    times: List<AppTime>, period: Period, art: Map<String, AppArt>, motion: Boolean,
    openApp: (String) -> Unit, openAll: () -> Unit,
) {
    val sorted = remember(times, period) { times.filter { it.total(period) > 0 }.sortedByDescending { it.total(period) } }
    if (sorted.isEmpty()) return
    val top = topApps(sorted)
    val reveal = rememberReveal(1900, motion, period, buildMap {
        val most = sorted.first().total(period).toFloat()
        top.forEachIndexed { i, app -> put(200 + i * 180) { bar(app.total(period) / most) } }
    })
    val rest = sorted.drop(top.size)
    Column(with(reveal) { Modifier.whenSeen() }) {
        Text("Кто забрал", Modifier.padding(bottom = 12.dp).semantics { heading() },
            color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        GlassCard {
            top.forEachIndexed { i, app ->
                if (i > 0) RowDivider(78)
                AppRank(app, period, sorted.first().total(period), art, 48, { reveal.part(200 + i * 180, 1000) }) { openApp(app.packageName) }
            }
            if (rest.isNotEmpty()) {
                val sum = rest.sumOf { it.total(period) }
                Row(Modifier.fillMaxWidth().background(Iris.copy(.12f)).clickable(role = Role.Button, onClick = tapping(openAll))
                    .padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(48.dp)) {
                        listOf(0 to 0, 19 to 3, 8 to 19).zip(rest).forEach { (at, app) ->
                            AppCoin(art.art(app.packageName), Modifier.offset(at.first.dp, at.second.dp).size(29.dp))
                        }
                    }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        NameAndTime("Остальные ${rest.size}", sum)
                        val first = sorted.first()
                        Text(if (sum > first.total(period)) "Вместе больше, чем ${art.art(first.packageName).label}" else pace(rest.sumOf { it.week }),
                            Modifier.padding(top = 4.dp), color = Color(0xFFFFB4A8), fontSize = 14.sp)
                    }
                    Canvas(Modifier.padding(start = 10.dp).size(8.dp, 14.dp)) {
                        val path = Path().apply { moveTo(0f, 0f); lineTo(size.width, size.height / 2); lineTo(0f, size.height) }
                        drawPath(path, Mist, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                }
            }
        }
    }
}

@Composable
private fun RowDivider(start: Int) = Box(Modifier.fillMaxWidth().padding(start = start.dp).height(1.dp).background(Divider))

private fun pace(weekMs: Long) = Loss.forecast(yearAtPace(weekMs))?.let { "${it.label(it.count)} в год" } ?: "Меньше часа в год"

@Composable
private fun NameAndTime(name: String, ms: Long) = Row(verticalAlignment = Alignment.CenterVertically) {
    Text(name, Modifier.weight(1f), color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Medium)
    Spacer(Modifier.width(8.dp))
    Text(formatDuration(ms), color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun AppRank(app: AppTime, period: Period, max: Long, art: Map<String, AppArt>, coin: Int, grown: () -> Float, onClick: () -> Unit) {
    val info = art.art(app.packageName)
    val big = coin > 40
    Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = tapping(onClick))
        .padding(horizontal = 16.dp, vertical = if (big) 12.dp else 9.dp), verticalAlignment = Alignment.CenterVertically) {
        AppCoin(info, Modifier.size(coin.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            NameAndTime(info.label, app.total(period))
            Canvas(Modifier.fillMaxWidth().padding(vertical = if (big) 7.dp else 5.dp).height(if (big) 6.dp else 4.dp)) {
                val radius = androidx.compose.ui.geometry.CornerRadius(size.height / 2)
                drawRoundRect(SurfaceElevated, cornerRadius = radius)
                val width = (size.width * app.total(period) / max).coerceAtLeast(size.height) * grown()
                drawRoundRect(Brush.horizontalGradient(listOf(EmberDeep, Ember), endX = width.coerceAtLeast(1f)),
                    size = androidx.compose.ui.geometry.Size(width, size.height), cornerRadius = radius)
            }
            Text(pace(app.week), color = Mist, fontSize = 14.sp)
        }
    }
}

@Composable
private fun Decisions(s: Stats, motion: Boolean) {
    val reveal = rememberReveal(1000, motion, s, mapOf(200 to { rise() }))
    Column(with(reveal) { Modifier.whenSeen() }) {
        Text("Ты хотел зайти ${s.total} ${timesWord(s.total)}", Modifier.padding(bottom = 12.dp).semantics { heading() },
            color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        GlassCard {
            Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                val share = s.reflected.toFloat() / s.total
                Box(Modifier.size(104.dp)) { ShareRing(share * reveal.part(200, 800), Modifier.matchParentSize()) }
                Spacer(Modifier.width(18.dp))
                Column(Modifier.weight(1f)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                        Count(s.reflected, "ушёл", Color(0xFFC6C8FF))
                        Count(s.continued, "зашёл", TextPrimary)
                    }
                    if (s.streakDays > 0) Text("${s.streakDays} ${daysWord(s.streakDays)} подряд с уходом",
                        Modifier.padding(top = 12.dp), color = Lagoon, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun Count(n: Int, what: String, color: Color) = Column(Modifier.semantics(mergeDescendants = true) {}) {
    Text("$n", color = color, fontSize = 32.sp, lineHeight = 35.sp, fontWeight = FontWeight.Bold, letterSpacing = (-1).sp)
    Text("${timesWord(n)} $what", color = Mist, fontSize = 15.sp)
}

@Composable
private fun UsageRequest(request: () -> Unit) = GlassCard {
    Column(Modifier.padding(18.dp)) {
        Text("Покажи, куда уходит время", color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Text("Для этого Android просит разрешить Unloop доступ к истории использования. Данные остаются на телефоне.",
            Modifier.padding(top = 6.dp), color = TextMuted, fontSize = 14.sp, lineHeight = 20.sp)
        TextButton(onClick = tapping(request), contentPadding = PaddingValues(0.dp)) { Text("Разрешить доступ") }
    }
}

@Composable
private fun Note(title: String, text: String) = GlassCard {
    Column(Modifier.padding(horizontal = 24.dp, vertical = 28.dp)) {
        Text(title, color = TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Text(text, Modifier.padding(top = 6.dp), color = TextMuted, fontSize = 14.sp, lineHeight = 20.sp)
    }
}

// ---- All apps ----

@Composable
private fun AllApps(times: List<AppTime>, period: Period, art: Map<String, AppArt>, onBack: () -> Unit, openApp: (String) -> Unit) {
    val sounds = LocalSounds.current
    LaunchedEffect(Unit) { sounds?.open() }
    val sorted = remember(times, period) { times.filter { it.total(period) > 0 }.sortedByDescending { it.total(period) } }
    Column(Modifier.fillMaxSize().background(Midnight).verticalScroll(rememberScrollState())
        .padding(horizontal = 20.dp).padding(top = 16.dp, bottom = 28.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.size(48.dp).clickable(role = Role.Button, onClickLabel = "Назад", onClick = onBack)
                .semantics { contentDescription = "Назад" }) {
                val dp = 1.dp.toPx()
                val path = Path().apply {
                    moveTo(center.x + 7 * dp, center.y); lineTo(center.x - 8 * dp, center.y)
                    moveTo(center.x - 2 * dp, center.y - 6 * dp); lineTo(center.x - 8 * dp, center.y); lineTo(center.x - 2 * dp, center.y + 6 * dp)
                }
                drawPath(path, TextPrimary, style = Stroke(2 * dp, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            Text("Кто забрал", Modifier.semantics { heading() }, color = TextPrimary, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
        Text("${sorted.size} ${plural(sorted.size, "приложение", "приложения", "приложений")}, ${formatDuration(sorted.sumOf { it.total(period) })} ${period.during}",
            Modifier.padding(top = 6.dp, bottom = 14.dp), color = Mist, fontSize = 15.sp)
        GlassCard {
            sorted.forEachIndexed { i, app ->
                if (i > 0) RowDivider(68)
                AppRank(app, period, sorted.first().total(period), art, 38, { 1f }) { openApp(app.packageName) }
            }
        }
    }
}

private val Period.during get() = when (this) {
    Period.TODAY -> "сегодня"
    Period.WEEK -> "за неделю"
    Period.ALL -> "за всё время"
}

// ---- One app ----

@Composable
private fun AppDetail(
    art: AppArt, time: AppTime, decisions: AppBreakdown?, period: Period, limit: Int?,
    onLimit: () -> Unit, onClose: () -> Unit,
) {
    val motion = motionEnabled()
    val enter = remember { Animatable(if (motion) 0f else 1f) }
    val sounds = LocalSounds.current
    LaunchedEffect(Unit) {
        sounds?.open()
        enter.animateTo(1f, spring(.86f, 420f))
    }
    val soft = lerp(art.tint, Color.White, .82f)
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(32.dp)
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = enter.value.unit() }.background(Midnight)
            .clickable(remember { androidx.compose.foundation.interaction.MutableInteractionSource() }, null, onClick = onClose),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(art.tint.copy(.2f), art.tint.copy(0f)))))
        Column(
            Modifier.padding(20.dp).widthIn(max = 420.dp).fillMaxWidth().heightIn(max = 660.dp).graphicsLayer {
                scaleX = .94f + .06f * enter.value
                scaleY = scaleX
            }.background(Brush.verticalGradient(0f to lerp(CardInk, art.tint, .38f), .55f to lerp(CardInk, art.tint, .22f), 1f to lerp(CardInk, art.tint, .08f)), shape)
                .drawBehind { waves(soft) }
                .border(1.dp, Brush.linearGradient(listOf(lerp(art.tint, Color.White, .4f), art.tint.copy(.25f), art.tint.copy(.6f))), shape)
                .clickable(enabled = false) {}.verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Canvas(Modifier.align(Alignment.End).padding(10.dp).size(48.dp).clickable(role = Role.Button, onClick = onClose)
                .semantics { contentDescription = "Закрыть" }) {
                val d = 7.dp.toPx()
                val w = 2.dp.toPx()
                drawLine(Color.White, center - Offset(d, d), center + Offset(d, d), w, StrokeCap.Round)
                drawLine(Color.White, center + Offset(-d, d), center + Offset(d, -d), w, StrokeCap.Round)
            }
            AppCoin(art, Modifier.size(112.dp))
            Column(Modifier.padding(horizontal = 24.dp).padding(top = 20.dp, bottom = 20.dp)) {
                Text(art.label, Modifier.semantics { heading() }, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                val year = Loss.forecast(yearAtPace(time.week))
                Text(year?.let { it.label(it.count) } ?: "< 1 часа", Modifier.padding(top = 8.dp), color = Color.White,
                    fontSize = 54.sp, lineHeight = 62.sp, fontWeight = FontWeight.Bold, letterSpacing = (-2).sp)
                Text("в год, если смотреть как сейчас", color = soft, fontSize = 17.sp)
                Row(Modifier.padding(top = 24.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Fact(formatDuration(time.week), "за эту неделю", soft, Modifier.weight(1f))
                    Fact(formatDuration(time.week / USAGE_DAYS), "в среднем в день", soft, Modifier.weight(1f))
                }
                if (decisions != null && decisions.total > 0) {
                    Box(Modifier.padding(vertical = 20.dp).fillMaxWidth().height(1.dp).background(soft.copy(.22f)))
                    Text("Ты хотел зайти ${decisions.total} ${timesWord(decisions.total)} ${period.during}",
                        Modifier.padding(bottom = 12.dp), color = soft, fontSize = 15.sp)
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Fact("${decisions.reflected}", "${timesWord(decisions.reflected)} ушёл", soft, Modifier.weight(1f))
                        Fact("${decisions.continued}", "${timesWord(decisions.continued)} зашёл", soft, Modifier.weight(1f))
                    }
                }
                Box(
                    Modifier.padding(top = 26.dp).fillMaxWidth().heightIn(min = 56.dp)
                        .background(Color.White.copy(.14f), androidx.compose.foundation.shape.CircleShape)
                        .border(1.dp, Color.White.copy(.4f), androidx.compose.foundation.shape.CircleShape)
                        .clickable(role = Role.Button, onClick = tapping(onLimit)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (limit == null) "Поставить лимит" else "Лимит: $limit ${timesWord(limit)} в день",
                        color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun Fact(value: String, label: String, soft: Color, modifier: Modifier) =
    Column(modifier.semantics(mergeDescendants = true) {}) {
        Text(value, color = Color.White, fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
        Text(label, color = soft.copy(.85f), fontSize = 14.sp)
    }

private fun androidx.compose.ui.graphics.drawscope.DrawScope.waves(color: Color) {
    val x = size.width / 350f
    val dp = 1.dp.toPx()
    repeat(16) { k ->
        val path = Path().apply {
            moveTo(-10 * x, (60 + k * 6) * dp)
            cubicTo(80 * x, (20 + k * 6) * dp, 150 * x, (130 + k * 5) * dp, 240 * x, (70 + k * 6) * dp)
            quadraticTo(350 * x, (40 + k * 6) * dp, size.width, (50 + k * 6) * dp)
        }
        clipRect { drawPath(path, color.copy(.05f + .012f * k), style = Stroke(dp)) }
    }
}
