package io.github.evgenykon.parentcontrol.parent.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.evgenykon.parentcontrol.parent.core.Prefs
import io.github.evgenykon.parentcontrol.parent.net.ParentApi
import io.github.evgenykon.parentcontrol.parent.state.ParentState
import io.github.evgenykon.parentcontrol.shared.AppInfo
import io.github.evgenykon.parentcontrol.shared.AppMode
import io.github.evgenykon.parentcontrol.shared.AppRulePatch
import io.github.evgenykon.parentcontrol.shared.DeviceView
import io.github.evgenykon.parentcontrol.shared.GeoDay
import io.github.evgenykon.parentcontrol.shared.LocationMsg
import io.github.evgenykon.parentcontrol.shared.PolicyPatch
import io.github.evgenykon.parentcontrol.shared.RequestInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------------------------------------------------------------- настройка

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SetupScreen(onConfigured: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { Prefs.of(context) }
    val scope = rememberCoroutineScope()

    var server by remember { mutableStateOf(prefs.serverUrl) }
    var token by remember { mutableStateOf(prefs.parentToken) }
    var code by remember { mutableStateOf(prefs.pairCode) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Scaffold(topBar = { TopAppBar(title = { Text("Подключение к серверу") }) }) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Адрес сервера и токен родителя", fontWeight = FontWeight.Medium)
            OutlinedTextField(
                value = server,
                onValueChange = { server = it },
                label = { Text("Адрес сервера") },
                placeholder = { Text("https://pc.example.com") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = token,
                onValueChange = { token = it },
                label = { Text("Токен родителя (PARENT_TOKEN)") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            Button(
                onClick = {
                    prefs.serverUrl = server.trim()
                    prefs.parentToken = token.trim()
                    if (prefs.isConfigured) onConfigured() else error = "Заполни оба поля"
                },
                enabled = server.isNotBlank() && token.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Сохранить") }

            Spacer(Modifier.height(16.dp))
            Text("Код пары для телефона ребёнка", fontWeight = FontWeight.Medium)
            Text(
                "Нажми «Получить код» и введи его на телефоне ребёнка в приложении «Семья».",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (code.isNotBlank()) {
                Text(code, fontSize = 40.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Text("Действует 10 минут", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedButton(
                onClick = {
                    if (!prefs.isConfigured) {
                        prefs.serverUrl = server.trim()
                        prefs.parentToken = token.trim()
                    }
                    scope.launch {
                        busy = true
                        error = null
                        runCatching { withContext(Dispatchers.IO) { ParentApi(context).pairStart() } }
                            .onSuccess { code = it; prefs.pairCode = it }
                            .onFailure { error = it.message }
                        busy = false
                    }
                },
                enabled = !busy && server.isNotBlank() && token.isNotBlank(),
            ) {
                if (busy) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp) else Text("Получить код")
            }
        }
    }
}

// ---------------------------------------------------------------- главный экран

private val TABS = listOf("Обзор", "Приложения", "Запросы", "Карта")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen() {
    val view by ParentState.view.collectAsStateWithLifecycle()
    val connected by ParentState.connected.collectAsStateWithLifecycle()
    var tab by remember { mutableStateOf(0) }
    val snackbar = remember { SnackbarHostState() }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(view?.name ?: "Родительский контроль") },
                actions = {
                    Text(
                        if (connected) "online" else "offline",
                        color = if (connected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(end = 12.dp),
                    )
                },
            )
        },
        bottomBar = {
            TabRow(selectedTabIndex = tab) {
                TABS.forEachIndexed { index, title ->
                    Tab(selected = tab == index, onClick = { tab = index }, text = { Text(title, fontSize = 13.sp) })
                }
            }
        },
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize()) {
            when (tab) {
                0 -> OverviewTab(view, snackbar)
                1 -> AppsTab(view, snackbar)
                2 -> RequestsTab(view, snackbar)
                else -> MapTab(view)
            }
        }
    }
}

private fun fmtTime(ms: Long?): String {
    if (ms == null || ms <= 0) return "—"
    return SimpleDateFormat("dd.MM HH:mm", Locale.getDefault()).format(Date(ms))
}

private fun fmtSeconds(seconds: Long): String {
    val total = seconds.coerceAtLeast(0)
    val h = total / 3600
    val m = (total % 3600) / 60
    return if (h > 0) "$h ч $m мин" else "$m мин"
}

// ---------------------------------------------------------------- обзор

@Composable
private fun OverviewTab(view: DeviceView?, snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val api = remember { ParentApi(context) }

    if (view == null) {
        Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Устройство не подключено")
            Text(
                "Открой на телефоне ребёнка приложение «Семья» и введи код из раздела подключения.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(view.name, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                Text("${view.model ?: "устройство"} · Android ${view.androidVersion ?: "?"} · приложение ${view.appVersion ?: "?"}")
                Text("Батарея: ${view.batteryPct?.toString() ?: "?"}% · на связи: ${fmtTime(view.lastSeenMs)}")
                Text(
                    if (view.isDeviceOwner) "Device Owner активен" else "Device Owner НЕ выдан — лимиты не работают",
                    color = if (view.isDeviceOwner) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Medium,
                )
                Text("Сброс суточных лимитов: ${view.policy.resetTime}")
            }
        }

        if (view.alerts.isNotEmpty()) {
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Тревога", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
                    view.alerts.forEach { alert ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(alert.message ?: "Просит помощи", modifier = Modifier.weight(1f))
                            TextButton(onClick = {
                                scope.launch { withContext(Dispatchers.IO) { runCatching { api.ackAlert(view.id, alert.id) } } }
                            }) { Text("Понятно") }
                        }
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    scope.launch {
                        runCatching { withContext(Dispatchers.IO) { api.approveInstall(view.id, 15) } }
                            .onSuccess { snackbar.showSnackbar("Установка разрешена на 15 минут") }
                            .onFailure { snackbar.showSnackbar(it.message ?: "Ошибка") }
                    }
                },
                modifier = Modifier.weight(1f),
            ) { Text("Установка 15 мин") }
            OutlinedButton(
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { runCatching { api.command(view.id, "sync") } }
                        snackbar.showSnackbar("Запрошена синхронизация")
                    }
                },
                modifier = Modifier.weight(1f),
            ) { Text("Синхронизировать") }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("Блокировать установку приложений", fontWeight = FontWeight.Medium)
                Text(
                    if (view.policy.installBlocked) "Новые приложения только после разрешения" else "Окно разрешения открыто до ${fmtTime(view.policy.approveUntilEpochMs)}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = view.policy.installBlocked,
                onCheckedChange = { checked ->
                    scope.launch {
                        runCatching {
                            withContext(Dispatchers.IO) {
                                api.putPolicy(view.id, PolicyPatch(installBlocked = checked))
                            }
                        }.onFailure { snackbar.showSnackbar(it.message ?: "Ошибка") }
                    }
                },
            )
        }

        Text("Использование сегодня", fontWeight = FontWeight.Medium)
        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val total = view.usage.apps.sumOf { it.usedSeconds }.toLong()
                Text("Всего: ${fmtSeconds(total)}", fontWeight = FontWeight.SemiBold)
                view.usage.apps.take(5).forEach { app ->
                    Row(Modifier.fillMaxWidth()) {
                        Text(app.label.ifBlank { app.packageName }, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(fmtSeconds(app.usedSeconds.toLong()))
                    }
                }
                if (view.usage.apps.isEmpty()) {
                    Text("Нет данных: проверь доступ к статистике на устройстве", fontSize = 12.sp)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- приложения

@Composable
private fun AppsTab(view: DeviceView?, snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val api = remember { ParentApi(context) }
    var editing by remember { mutableStateOf<AppInfo?>(null) }

    if (view == null) {
        Text("Устройство не подключено", modifier = Modifier.padding(20.dp))
        return
    }

    val usageMap = view.usage.apps.associate { it.packageName to it.usedSeconds }
    val installed = view.apps.filter { !it.system }.sortedByDescending { usageMap[it.packageName] ?: 0 }

    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp)) {
        items(installed, key = { it.packageName }) { app ->
            val rule = view.policy.apps.firstOrNull { it.packageName == app.packageName }
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { editing = app },
            ) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(app.label.ifBlank { app.packageName }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "сегодня: ${fmtSeconds((usageMap[app.packageName] ?: 0).toLong())}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(modeLabel(rule?.mode ?: AppMode.FREE, rule?.dailyMinutes ?: 0), fontSize = 13.sp)
                }
            }
        }
    }

    val app = editing
    if (app != null) {
        AppRuleDialog(
            app = app,
            current = view.policy.apps.firstOrNull { it.packageName == app.packageName },
            onDismiss = { editing = null },
            onSave = { mode, minutes ->
                editing = null
                scope.launch {
                    val patch = buildRulesPatch(view, app.packageName, mode, minutes, app.label)
                    runCatching { withContext(Dispatchers.IO) { api.putPolicy(view.id, patch) } }
                        .onSuccess { snackbar.showSnackbar("Правило сохранено") }
                        .onFailure { snackbar.showSnackbar(it.message ?: "Ошибка") }
                }
            },
        )
    }
}

private fun modeLabel(mode: AppMode, minutes: Int): String = when (mode) {
    AppMode.BLOCK -> "запрещено"
    AppMode.LIMIT -> "$minutes мин"
    AppMode.FREE -> "свободно"
}

private fun buildRulesPatch(
    view: DeviceView,
    packageName: String,
    mode: AppMode,
    minutes: Int,
    label: String,
): PolicyPatch {
    val existing = view.policy.apps.associateBy { it.packageName }
    val targets = view.apps.filter { !it.system }.map { it.packageName }
    val rules = targets.map { pkg ->
        if (pkg == packageName) {
            AppRulePatch(packageName = pkg, label = label, mode = mode, dailyMinutes = minutes)
        } else {
            val rule = existing[pkg]
            AppRulePatch(
                packageName = pkg,
                label = rule?.label ?: "",
                mode = rule?.mode ?: AppMode.FREE,
                dailyMinutes = rule?.dailyMinutes ?: 0,
            )
        }
    }
    return PolicyPatch(apps = rules)
}

@Composable
private fun AppRuleDialog(
    app: AppInfo,
    current: io.github.evgenykon.parentcontrol.shared.AppRule?,
    onDismiss: () -> Unit,
    onSave: (AppMode, Int) -> Unit,
) {
    var mode by remember { mutableStateOf(current?.mode ?: AppMode.FREE) }
    var minutes by remember { mutableStateOf((current?.dailyMinutes ?: 30).toString()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(app.label.ifBlank { app.packageName }) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(
                    AppMode.FREE to "Полная свобода",
                    AppMode.LIMIT to "Ограничение в день",
                    AppMode.BLOCK to "Полный запрет",
                ).forEach { (value, title) ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { mode = value }
                            .padding(vertical = 4.dp),
                    ) {
                        RadioButton(selected = mode == value, onClick = { mode = value })
                        Text(title)
                    }
                }
                if (mode == AppMode.LIMIT) {
                    OutlinedTextField(
                        value = minutes,
                        onValueChange = { minutes = it.filter { c -> c.isDigit() }.take(4) },
                        label = { Text("Минут в день") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val value = minutes.toIntOrNull() ?: 30
                onSave(mode, if (mode == AppMode.LIMIT) value.coerceIn(5, 720) else 0)
            }) { Text("Сохранить") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

// ---------------------------------------------------------------- запросы

@Composable
private fun RequestsTab(view: DeviceView?, snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val api = remember { ParentApi(context) }

    if (view == null) {
        Text("Устройство не подключено", modifier = Modifier.padding(20.dp))
        return
    }

    if (view.requests.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Активных запросов нет", fontWeight = FontWeight.Medium)
            Text(
                "Запросы до 30 минут сервер одобряет автоматически — они появятся в уведомлениях.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 13.sp,
            )
        }
        return
    }

    LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp)) {
        items(view.requests, key = { it.id }) { request ->
            RequestCard(
                request = request,
                onDecide = { approve, minutes ->
                    scope.launch {
                        runCatching { withContext(Dispatchers.IO) { api.decide(view.id, request.id, approve, minutes) } }
                            .onSuccess { snackbar.showSnackbar(if (approve) "Разрешено" else "Отклонено") }
                            .onFailure { snackbar.showSnackbar(it.message ?: "Ошибка") }
                    }
                },
            )
        }
    }
}

@Composable
private fun RequestCard(request: RequestInfo, onDecide: (Boolean, Int?) -> Unit) {
    Card(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                when (request.kind) {
                    "INSTALL" -> "Установка приложения"
                    else -> "Продление времени"
                },
                fontWeight = FontWeight.SemiBold,
            )
            Text(request.label ?: request.packageName ?: "—")
            if (request.kind == "TIME") Text("Просит ${request.minutes ?: 30} минут")
            request.message?.takeIf { it.isNotBlank() }?.let { Text("«$it»", fontSize = 13.sp) }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onDecide(true, request.minutes ?: 30) }) {
                    Text(if (request.kind == "INSTALL") "Разрешить 15 мин" else "Разрешить ${request.minutes ?: 30} мин")
                }
                OutlinedButton(onClick = { onDecide(false, null) }) { Text("Отклонить") }
            }
            if (request.kind == "TIME") {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(15, 30, 60).forEach { minutes ->
                        FilterChip(
                            selected = false,
                            onClick = { onDecide(true, minutes) },
                            label = { Text("+$minutes") },
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- карта

@Composable
private fun MapTab(view: DeviceView?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val api = remember { ParentApi(context) }
    var days by remember { mutableStateOf<List<GeoDay>>(emptyList()) }
    var points by remember { mutableStateOf<List<LocationMsg>>(emptyList()) }
    var selectedDay by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(view?.id) {
        val deviceId = view?.id ?: return@LaunchedEffect
        runCatching { withContext(Dispatchers.IO) { api.geoDays(deviceId) } }.onSuccess { days = it }
    }

    if (view == null) {
        Text("Устройство не подключено", modifier = Modifier.padding(20.dp))
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val location = view.location
        Card {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Последняя точка", fontWeight = FontWeight.SemiBold)
                if (location == null) {
                    Text("Пока нет данных")
                } else {
                    Text("${"%.5f".format(location.lat)}, ${"%.5f".format(location.lon)}")
                    Text("время: ${fmtTime(location.timestampMs)} · точность ${location.accuracyM?.toInt() ?: "?"} м")
                    OutlinedButton(onClick = {
                        val uri = Uri.parse("https://yandex.ru/maps/?pt=${location.lon},${location.lat}&z=16&l=map")
                        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, uri)) }
                    }) { Text("Открыть на карте") }
                }
                OutlinedButton(onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { runCatching { api.command(view.id, "location") } }
                    }
                }) { Text("Запросить обновление") }
            }
        }

        Text("История за 30 дней", fontWeight = FontWeight.Medium)
        days.forEach { day ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        selectedDay = day.date
                        scope.launch {
                            runCatching {
                                withContext(Dispatchers.IO) {
                                    api.geo(view.id, day.firstMs, day.lastMs)
                                }
                            }.onSuccess { points = it }
                        }
                    },
            ) {
                Row(Modifier.padding(12.dp)) {
                    Text(day.date, modifier = Modifier.weight(1f))
                    Text("${day.points} точек", fontSize = 13.sp)
                }
            }
        }
        if (days.isEmpty()) Text("Точек пока нет", fontSize = 13.sp)

        selectedDay?.let { day ->
            Text("Трек за $day", fontWeight = FontWeight.Medium)
            TrackCanvas(points)
            Text("${points.size} точек", fontSize = 12.sp)
        }
    }
}

@Composable
private fun TrackCanvas(points: List<LocationMsg>) {
    if (points.size < 2) {
        Text("Недостаточно точек для трека", fontSize = 12.sp)
        return
    }
    val minLat = points.minOf { it.lat }
    val maxLat = points.maxOf { it.lat }
    val minLon = points.minOf { it.lon }
    val maxLon = points.maxOf { it.lon }
    val spanLat = (maxLat - minLat).takeIf { it > 1e-6 } ?: 1e-6
    val spanLon = (maxLon - minLon).takeIf { it > 1e-6 } ?: 1e-6

    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(220.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFFEFF3F7)),
    ) {
        val pad = 12f
        val width = size.width - pad * 2
        val height = size.height - pad * 2
        val path = Path()
        points.forEachIndexed { index, point ->
            val x = pad + ((point.lon - minLon) / spanLon).toFloat() * width
            val y = pad + (1f - ((point.lat - minLat) / spanLat).toFloat()) * height
            if (index == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, Color(0xFF2DA44E), style = Stroke(width = 4f))
        val last = points.last()
        val lx = pad + ((last.lon - minLon) / spanLon).toFloat() * width
        val ly = pad + (1f - ((last.lat - minLat) / spanLat).toFloat()) * height
        drawCircle(Color(0xFF1F6FEB), radius = 6f, center = Offset(lx, ly))
    }
}
