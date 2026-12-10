package io.github.evgenykon.parentcontrol.child.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.evgenykon.parentcontrol.child.core.DayMath
import io.github.evgenykon.parentcontrol.child.core.Platform
import io.github.evgenykon.parentcontrol.child.policy.PolicyStore
import io.github.evgenykon.parentcontrol.child.policy.UsageRepo
import io.github.evgenykon.parentcontrol.child.service.ChildService
import io.github.evgenykon.parentcontrol.shared.AppMode
import io.github.evgenykon.parentcontrol.shared.PolicyMsg
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Экран заблокированного приложения: статистика, остаток и запрос времени у родителя. */
class AppDetailActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val packageName = intent.getStringExtra(EXTRA_PACKAGE)
        if (packageName.isNullOrBlank()) {
            finish()
            return
        }
        setContent {
            ParentControlTheme {
                AppDetailScreen(packageName)
            }
        }
    }

    companion object {
        const val EXTRA_PACKAGE = "package"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppDetailScreen(packageName: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val policy by PolicyStore.policy.collectAsStateWithLifecycle()

    var usedSeconds by remember { mutableStateOf(0L) }

    LaunchedEffect(policy?.version) {
        while (true) {
            val reset = policy?.resetTime ?: "04:00"
            val now = System.currentTimeMillis()
            val usage = UsageRepo(context).usageSeconds(DayMath.dayStartMillis(now, reset), now)
            usedSeconds = usage[packageName] ?: 0L
            delay(5_000)
        }
    }

    val label = Platform.labelOf(context, packageName)
    val rule = policy?.ruleFor(packageName)
    val bonus = bonusMinutes(rule?.bonusDate, rule?.bonusMinutes ?: 0, policy)
    val limitMinutes = (rule?.dailyMinutes ?: 0) + bonus
    val limitSeconds = limitMinutes.toLong() * 60L
    val remaining = (limitSeconds - usedSeconds).coerceAtLeast(0)

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(label, maxLines = 1) },
                navigationIcon = {
                    IconButton(onClick = { (context as? ComponentActivity)?.finish() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Назад")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Card {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = when (rule?.mode) {
                            AppMode.BLOCK -> "Приложение заблокировано родителем"
                            AppMode.LIMIT -> if (remaining <= 0) "Время на сегодня закончилось" else "Осталось ${Platform.formatSeconds(remaining)}"
                            else -> "Приложение доступно без ограничений"
                        },
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text("Использовано сегодня: ${Platform.formatSeconds(usedSeconds)}")
                    if (limitMinutes > 0) {
                        Text("Лимит: $limitMinutes мин" + if (bonus > 0) " (+$bonus мин от родителей)" else "")
                        val progress = if (limitSeconds == 0L) 0f else (usedSeconds.toFloat() / limitSeconds).coerceIn(0f, 1f)
                        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                    }
                }
            }

            Text("Попросить время у родителя", fontWeight = FontWeight.Medium)

            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (minutes in listOf(15, 30, 60)) {
                    Button(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            val service = ChildService.instance
                            if (service == null) {
                                scope.launch { snackbar.showSnackbar("Сервис не запущен") }
                            } else {
                                service.requestTime(packageName, label, minutes)
                                scope.launch {
                                    snackbar.showSnackbar(
                                        if (minutes <= 30) "Запрос на $minutes мин принят" else "Запрос отправлен родителю",
                                    )
                                }
                            }
                        },
                    ) {
                        Text("+$minutes")
                    }
                }
            }

            Text(
                if (rule?.mode == AppMode.BLOCK) {
                    "Полный запрет: продление времени не разблокирует приложение — нужно изменить правило в приложении родителя."
                } else {
                    "До 30 минут сервер одобряет автоматически и сообщает родителю. Больше — только с его разрешения."
                },
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(Modifier.size(4.dp))
        }
    }
}

private fun bonusMinutes(bonusDate: String?, bonusMinutes: Int, policy: PolicyMsg?): Int {
    if (bonusMinutes <= 0) return 0
    val reset = policy?.resetTime ?: "04:00"
    return if (bonusDate == DayMath.dayKey(System.currentTimeMillis(), reset)) bonusMinutes else 0
}
