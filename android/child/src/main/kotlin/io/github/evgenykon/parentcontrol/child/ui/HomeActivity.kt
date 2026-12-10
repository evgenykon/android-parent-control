package io.github.evgenykon.parentcontrol.child.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.InstallMobile
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Sos
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.evgenykon.parentcontrol.child.core.DayMath
import io.github.evgenykon.parentcontrol.child.core.Platform
import io.github.evgenykon.parentcontrol.child.core.Prefs
import io.github.evgenykon.parentcontrol.child.net.Pairing
import io.github.evgenykon.parentcontrol.child.policy.Enforcer
import io.github.evgenykon.parentcontrol.child.policy.PolicyStore
import io.github.evgenykon.parentcontrol.child.policy.UsageRepo
import io.github.evgenykon.parentcontrol.child.service.ChildService
import io.github.evgenykon.parentcontrol.shared.AppMode
import io.github.evgenykon.parentcontrol.shared.PolicyMsg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Домашний экран (HOME + LAUNCHER): сетка приложений, затемнение заблокированных,
 * кнопка помощи. Пока устройство не сопряжено — показывает онбординг.
 */
class HomeActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = Prefs.of(this)
        if (prefs.isPaired) ChildService.start(this)
        setContent {
            ParentControlTheme {
                var paired by remember { mutableStateOf(Prefs.of(this).isPaired) }
                if (!paired) {
                    OnboardingScreen(onPaired = { paired = true })
                } else {
                    LauncherScreen()
                }
            }
        }
    }
}

// ---------------------------------------------------------------- онбординг

@Composable
private fun OnboardingScreen(onPaired: () -> Unit) {
    val context = LocalContext.current
    val prefs = remember { Prefs.of(context) }
    val scope = rememberCoroutineScope()

    var server by remember { mutableStateOf(prefs.serverUrl) }
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var isOwner by remember { mutableStateOf(false) }
    var usageOk by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        while (true) {
            isOwner = Enforcer(context).isDeviceOwner()
            usageOk = Platform.hasUsageAccess(context)
            delay(1500)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Настройка устройства", fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
        Text(
            "Введи адрес сервера и код из приложения родителя. Затем проверь пункты ниже.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        StatusRow("Device Owner", isOwner, "выполнен на компьютере через adb")
        StatusRow("Доступ к статистике", usageOk, "нужен для учёта времени приложений")
        StatusRow("Геолокация", Platform.hasLocationPermission(context), "выдаётся автоматически при Device Owner")

        OutlinedTextField(
            value = server,
            onValueChange = { server = it },
            label = { Text("Адрес сервера") },
            placeholder = { Text("https://pc.example.com") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
            modifier = Modifier.fillMaxWidth(),
        )

        OutlinedTextField(
            value = code,
            onValueChange = { code = it.filter { c -> c.isDigit() }.take(6) },
            label = { Text("Код пары (6 цифр)") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            modifier = Modifier.fillMaxWidth(),
        )

        error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

        Button(
            onClick = {
                scope.launch {
                    busy = true
                    error = null
                    runCatching {
                        withContext(Dispatchers.IO) {
                            Pairing.claim(
                                baseUrl = server,
                                code = code,
                                name = "Телефон ребёнка",
                                model = Platform.model(),
                                androidVersion = Platform.androidVersion(),
                                appVersion = Platform.versionName(context),
                            )
                        }
                    }.onSuccess { response ->
                        prefs.serverUrl = Pairing.normalizeBase(server)
                        prefs.deviceId = response.deviceId
                        prefs.token = response.token
                        busy = false
                        ChildService.start(context)
                        onPaired()
                    }.onFailure {
                        busy = false
                        error = it.message ?: "Не удалось подключиться"
                    }
                }
            },
            enabled = !busy && server.isNotBlank() && code.length >= 4,
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (busy) CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp) else Text("Подключить устройство")
        }

        if (!usageOk) {
            OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }) {
                Text("Открыть доступ к статистике")
            }
        }
        OutlinedButton(onClick = {
            runCatching {
                context.startActivity(
                    Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:${context.packageName}"),
                    ),
                )
            }
        }) {
            Text("Снять ограничения батареи")
        }
        Text(
            "HyperOS: включи автозапуск для приложения и выбери «Без ограничений» в настройках батареи, иначе сервис будет останавливаться.",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun StatusRow(title: String, ok: Boolean, hint: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(if (ok) "✓" else "•", color = if (ok) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error)
        Spacer(Modifier.size(8.dp))
        Column {
            Text(title, fontWeight = FontWeight.Medium)
            if (!ok) Text(hint, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

// ---------------------------------------------------------------- лаунчер

private data class LauncherApp(
    val packageName: String,
    val label: String,
    val icon: ImageBitmap?,
)

private const val ICON_PX = 144

private fun loadLauncherApps(context: Context): List<LauncherApp> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    val result = LinkedHashMap<String, LauncherApp>()
    for (info in pm.queryIntentActivities(intent, 0)) {
        val packageName = info.activityInfo.packageName
        if (packageName == context.packageName) continue
        if (result.containsKey(packageName)) continue
        val icon = runCatching { info.loadIcon(pm).toBitmap(ICON_PX, ICON_PX).asImageBitmap() }.getOrNull()
        result[packageName] = LauncherApp(packageName, info.loadLabel(pm).toString(), icon)
    }
    return result.values.sortedBy { it.label.lowercase() }
}

private fun usageNow(context: Context, policy: PolicyMsg?): Map<String, Long> {
    val reset = policy?.resetTime ?: "04:00"
    val now = System.currentTimeMillis()
    return UsageRepo(context).usageSeconds(DayMath.dayStartMillis(now, reset), now)
}

private fun blockedReason(policy: PolicyMsg?, usage: Map<String, Long>, packageName: String): String? {
    val rule = policy?.ruleFor(packageName) ?: return null
    val now = System.currentTimeMillis()
    return when (rule.mode) {
        AppMode.BLOCK -> "заблокировано родителем"
        AppMode.LIMIT -> {
            val bonus = if (rule.bonusDate == DayMath.dayKey(now, policy.resetTime)) rule.bonusMinutes else 0
            val limitSeconds = (rule.dailyMinutes + bonus).toLong() * 60L
            val used = usage[packageName] ?: 0L
            if (limitSeconds > 0 && used >= limitSeconds) "время на сегодня вышло" else null
        }
        AppMode.FREE -> null
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LauncherScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val policy by PolicyStore.policy.collectAsStateWithLifecycle()

    var apps by remember { mutableStateOf<List<LauncherApp>>(emptyList()) }
    var usage by remember { mutableStateOf<Map<String, Long>>(emptyMap()) }
    var helpDialog by remember { mutableStateOf(false) }
    var helpText by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        apps = withContext(Dispatchers.IO) { loadLauncherApps(context) }
    }
    LaunchedEffect(policy?.version) {
        while (true) {
            usage = withContext(Dispatchers.Default) { usageNow(context, policy) }
            delay(15_000)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Приложения") },
                actions = {
                    TextButton(onClick = {
                        val blocked = policy?.installBlocked ?: true
                        if (blocked) {
                            ChildService.instance?.requestInstall()
                            scope.launch { snackbar.showSnackbar("Запрос отправлен родителю") }
                        } else {
                            val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q="))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            runCatching { context.startActivity(market) }
                        }
                    }) {
                        Icon(Icons.Filled.InstallMobile, contentDescription = null)
                        Spacer(Modifier.size(4.dp))
                        Text(if (policy?.installBlocked == true) "Запросить установку" else "Установить")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                modifier = Modifier.weight(1f),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(apps, key = { it.packageName }) { app ->
                    AppTile(
                        app = app,
                        blocked = blockedReason(policy, usage, app.packageName),
                        onClick = {
                            val blocked = blockedReason(policy, usage, app.packageName)
                            if (blocked != null) {
                                context.startActivity(
                                    Intent(context, AppDetailActivity::class.java)
                                        .putExtra(AppDetailActivity.EXTRA_PACKAGE, app.packageName),
                                )
                            } else {
                                val launch = context.packageManager.getLaunchIntentForPackage(app.packageName)
                                if (launch != null) {
                                    runCatching { context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                }
                            }
                        },
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Button(
                    onClick = { helpDialog = true },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Filled.Sos, contentDescription = null)
                    Spacer(Modifier.size(8.dp))
                    Text("Нужна помощь")
                }
            }
        }
    }

    if (helpDialog) {
        AlertDialog(
            onDismissRequest = { helpDialog = false },
            title = { Text("Сообщить родителю") },
            text = {
                OutlinedTextField(
                    value = helpText,
                    onValueChange = { helpText = it.take(300) },
                    label = { Text("Что случилось?") },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val service = ChildService.instance
                    if (service == null) {
                        scope.launch { snackbar.showSnackbar("Сервис не запущен") }
                    } else {
                        service.sendSos(helpText.ifBlank { "Тревога" })
                        scope.launch { snackbar.showSnackbar("Сигнал отправлен") }
                    }
                    helpText = ""
                    helpDialog = false
                }) { Text("Отправить") }
            },
            dismissButton = { TextButton(onClick = { helpDialog = false }) { Text("Отмена") } },
        )
    }
}

@Composable
private fun AppTile(app: LauncherApp, blocked: String?, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(4.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (app.icon != null) {
                Image(
                    bitmap = app.icon,
                    contentDescription = app.label,
                    modifier = Modifier
                        .size(52.dp)
                        .alpha(if (blocked != null) 0.35f else 1f),
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                )
            }
            if (blocked != null) {
                Icon(
                    Icons.Filled.Lock,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = app.label,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            color = if (blocked != null) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
        )
    }
}
