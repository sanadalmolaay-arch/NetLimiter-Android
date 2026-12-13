package com.netlimiter.android

import android.app.Activity
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.VpnService
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.delay

data class AppControlItem(
    val uid: Int,
    val name: String,
    val packageName: String,
    val icon: Drawable,
    val isSystem: Boolean,
    var isBlocked: Boolean = false,
    var downLimitKBps: Long = 0, // 0 = غير محدود
    var upLimitKBps: Long = 0,
    var currentDownSpeed: Long = 0,
    var currentUpSpeed: Long = 0,
    var totalDownBytes: Long = 0,
    var totalUpBytes: Long = 0
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF0F172A)) {
                    NetLimiterDashboard()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetLimiterDashboard() {
    val context = LocalContext.current
    var isVpnActive by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var showSystemApps by remember { mutableStateOf(false) }
    var appsList by remember { mutableStateOf<List<AppControlItem>>(emptyList()) }
    var refreshTrigger by remember { mutableIntStateOf(0) }

    val vpnLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val intent = Intent(context, LocalVpnService::class.java)
            context.startForegroundService(intent)
            isVpnActive = true
        }
    }

    LaunchedEffect(Unit) {
        val pm = context.packageManager
        val installed = pm.getInstalledApplications(PackageManager.GET_META_DATA)
        appsList = installed.mapNotNull { info ->
            if (info.packageName == context.packageName) return@mapNotNull null
            val isSys = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            AppControlItem(
                uid = info.uid,
                name = pm.getApplicationLabel(info).toString(),
                packageName = info.packageName,
                icon = pm.getApplicationIcon(info),
                isSystem = isSys
            )
        }.sortedBy { it.name }
    }

    LaunchedEffect(isVpnActive) {
        while (true) {
            if (isVpnActive) {
                appsList.forEach { app ->
                    val stats = TrafficEngine.getAppStats(app.uid)
                    app.currentDownSpeed = stats[0]
                    app.currentUpSpeed = stats[1]
                    app.totalDownBytes = stats[2]
                    app.totalUpBytes = stats[3]
                }
                refreshTrigger++
            }
            delay(800)
        }
    }

    val filteredApps = remember(appsList, searchQuery, showSystemApps, refreshTrigger) {
        appsList.filter {
            (showSystemApps || !it.isSystem) &&
            (searchQuery.isBlank() || it.name.contains(searchQuery, ignoreCase = true))
        }.sortedByDescending { it.currentDownSpeed + it.currentUpSpeed }
    }

    val totalDownSpeed = filteredApps.sumOf { it.currentDownSpeed }
    val totalUpSpeed = filteredApps.sumOf { it.currentUpSpeed }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("NetLimiter Pro", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                        Text(
                            "التنزيل: ${formatSpeed(totalDownSpeed)} | الرفع: ${formatSpeed(totalUpSpeed)}",
                            fontSize = 12.sp,
                            color = Color(0xFF38BDF8)
                        )
                    }
                },
                actions = {
                    Button(
                        onClick = {
                            if (!isVpnActive) {
                                val intent = VpnService.prepare(context)
                                if (intent != null) {
                                    vpnLauncher.launch(intent)
                                } else {
                                    context.startForegroundService(Intent(context, LocalVpnService::class.java))
                                    isVpnActive = true
                                }
                            } else {
                                val stopIntent = Intent(context, LocalVpnService::class.java).apply {
                                    action = "STOP_VPN"
                                }
                                context.startService(stopIntent)
                                isVpnActive = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (isVpnActive) Color(0xFFEF4444) else Color(0xFF10B981)
                        )
                    ) {
                        Text(if (isVpnActive) "إيقاف" else "تشغيل", fontWeight = FontWeight.Bold)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF1E293B))
            )
        },
        containerColor = Color(0xFF0F172A)
    ) { padding ->
        Column(modifier = Modifier.padding(padding).padding(12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text("ابحث عن تطبيق...") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(12.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                FilterChip(
                    selected = showSystemApps,
                    onClick = { showSystemApps = !showSystemApps },
                    label = { Text("النظام") }
                )
            }

            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(filteredApps, key = { it.packageName }) { app ->
                    AppControlCard(app = app, onRuleChanged = {
                        TrafficEngine.setAppRule(app.uid, app.isBlocked, app.downLimitKBps, app.upLimitKBps)
                        refreshTrigger++
                    })
                }
            }
        }
    }
}

@Composable
fun AppControlCard(app: AppControlItem, onRuleChanged: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    var blockedState by remember { mutableStateOf(app.isBlocked) }
    var downLimit by remember { mutableFloatStateOf(app.downLimitKBps.toFloat()) }

    Card(
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val bitmap = remember(app.packageName) { app.icon.toBitmap(96, 96).asImageBitmap() }
                Image(bitmap = bitmap, contentDescription = null, modifier = Modifier.size(42.dp))
                Spacer(modifier = Modifier.width(10.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Text(app.name, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1)
                    Text(
                        "↓ ${formatSpeed(app.currentDownSpeed)}  ↑ ${formatSpeed(app.currentUpSpeed)} | الكلي: ${formatBytes(app.totalDownBytes + app.totalUpBytes)}",
                        fontSize = 11.sp,
                        color = Color(0xFF94A3B8)
                    )
                }

                IconButton(onClick = { expanded = !expanded }) {
                    Icon(
                        imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.Tune,
                        contentDescription = "تحديد السرعة",
                        tint = Color(0xFF38BDF8)
                    )
                }

                Switch(
                    checked = !blockedState,
                    onCheckedChange = { allowed ->
                        blockedState = !allowed
                        app.isBlocked = blockedState
                        onRuleChanged()
                    }
                )
            }

            if (expanded) {
                Spacer(modifier = Modifier.height(8.dp))
                HorizontalDivider(color = Color(0xFF334155))
                Spacer(modifier = Modifier.height(8.dp))

                val limitText = if (downLimit.toLong() == 0L) "غير محدود" else "${downLimit.toLong()} KB/s"
                Text("الحد الأقصى للسرعة: $limitText", color = Color(0xFFE2E8F0), fontSize = 13.sp)

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        downLimit = (downLimit - 10f).coerceAtLeast(0f)
                        app.downLimitKBps = downLimit.toLong()
                        app.upLimitKBps = downLimit.toLong()
                        onRuleChanged()
                    }) {
                        Icon(Icons.Default.Remove, contentDescription = "خفض", tint = Color.White)
                    }

                    Slider(
                        value = downLimit,
                        onValueChange = {
                            downLimit = it
                            app.downLimitKBps = it.toLong()
                            app.upLimitKBps = it.toLong()
                            onRuleChanged()
                        },
                        valueRange = 0f..2048f,
                        modifier = Modifier.weight(1f)
                    )

                    IconButton(onClick = {
                        downLimit = (downLimit + 10f).coerceAtMost(2048f)
                        app.downLimitKBps = downLimit.toLong()
                        app.upLimitKBps = downLimit.toLong()
                        onRuleChanged()
                    }) {
                        Icon(Icons.Default.Add, contentDescription = "رفع", tint = Color.White)
                    }
                }
            }
        }
    }
}

fun formatSpeed(bytesPerSec: Long): String {
    return when {
        bytesPerSec >= 1024 * 1024 -> String.format("%.2f MB/s", bytesPerSec / (1024.0 * 1024.0))
        bytesPerSec >= 1024 -> String.format("%.1f KB/s", bytesPerSec / 1024.0)
        else -> "$bytesPerSec B/s"
    }
}

fun formatBytes(bytes: Long): String {
    return when {
        bytes >= 1024 * 1024 * 1024 -> String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024 * 1024 -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024 -> String.format("%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}
