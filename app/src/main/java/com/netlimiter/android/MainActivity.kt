package com.netlimiter.android

import android.app.Activity
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.TrafficStats
import android.net.VpnService
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.delay

enum class RuleState {
    NONE,    // لم يتم الضغط على شيء -> يعمل بصورة طبيعية
    ALLOW,   // علامة صح (✓) -> سماح / تفعيل القاعدة
    BLOCK    // علامة خطأ (✕) -> إيقاف وحظر الإنترنت
}

enum class SortOption(val label: String) {
    SPEED("السرعة الحالية"),
    USAGE("الأكثر استهلاكاً"),
    NAME("الاسم (أ-ي)"),
    LIMITED("القواعد المفعّلة")
}

enum class SpeedUnit(val label: String, val multiplierToBytes: Long) {
    B("B/s", 1L),
    KB("KB/s", 1024L),
    MB("MB/s", 1024L * 1024L)
}

data class AppRuleModel(
    val uid: Int,
    val name: String,
    val packageName: String,
    val icon: Drawable,
    val isSystem: Boolean,
    var ruleState: RuleState = RuleState.NONE,
    var downLimitBytes: Long = 0L,
    var upLimitBytes: Long = 0L,
    var currentDownSpeed: Long = 0L,
    var currentUpSpeed: Long = 0L,
    var totalDownBytes: Long = 0L,
    var totalUpBytes: Long = 0L,
    var lastRxBytes: Long = 0L,
    var lastTxBytes: Long = 0L
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Color(0xFF00E5FF),
                    secondary = Color(0xFF00E676),
                    background = Color(0xFF0B0F19),
                    surface = Color(0xFF131A2A)
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF0B0F19)) {
                    NetLimiterProScreen()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetLimiterProScreen() {
    val context = LocalContext.current
    var isVpnRunning by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var showSystemApps by remember { mutableStateOf(false) }
    var currentSort by remember { mutableStateOf(SortOption.SPEED) }
    var apps by remember { mutableStateOf<List<AppRuleModel>>(emptyList()) }
    var tick by remember { mutableIntStateOf(0) }
    var selectedAppForEdit by remember { mutableStateOf<AppRuleModel?>(null) }

    val vpnPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            context.startForegroundService(Intent(context, LocalVpnService::class.java))
            isVpnRunning = true
        }
    }

    LaunchedEffect(Unit) {
        val pm = context.packageManager
        val installed = pm.getInstalledApplications(PackageManager.GET_META_DATA)
        apps = installed.mapNotNull { info ->
            if (info.packageName == context.packageName) return@mapNotNull null
            val isSys = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0
            val rx = TrafficStats.getUidRxBytes(info.uid).coerceAtLeast(0L)
            val tx = TrafficStats.getUidTxBytes(info.uid).coerceAtLeast(0L)
            AppRuleModel(
                uid = info.uid,
                name = pm.getApplicationLabel(info).toString(),
                packageName = info.packageName,
                icon = pm.getApplicationIcon(info),
                isSystem = isSys,
                lastRxBytes = rx,
                lastTxBytes = tx
            )
        }
    }

    // تحديث السرعة والاستهلاك الحقيقي من النظام كل ثانية
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000)
            apps.forEach { app ->
                val currentRx = TrafficStats.getUidRxBytes(app.uid).coerceAtLeast(0L)
                val currentTx = TrafficStats.getUidTxBytes(app.uid).coerceAtLeast(0L)
                if (app.ruleState == RuleState.BLOCK) {
                    app.currentDownSpeed = 0L
                    app.currentUpSpeed = 0L
                } else {
                    val dRx = (currentRx - app.lastRxBytes).coerceAtLeast(0L)
                    val dTx = (currentTx - app.lastTxBytes).coerceAtLeast(0L)
                    app.currentDownSpeed = dRx
                    app.currentUpSpeed = dTx
                    app.totalDownBytes += dRx
                    app.totalUpBytes += dTx
                }
                app.lastRxBytes = currentRx
                app.lastTxBytes = currentTx
            }
            tick++
        }
    }

    val displayedApps = remember(apps, searchQuery, showSystemApps, currentSort, tick) {
        val filtered = apps.filter {
            (showSystemApps || !it.isSystem) &&
            (searchQuery.isBlank() || it.name.contains(searchQuery, ignoreCase = true) || it.packageName.contains(searchQuery, ignoreCase = true))
        }
        when (currentSort) {
            SortOption.SPEED -> filtered.sortedByDescending { it.currentDownSpeed + it.currentUpSpeed }
            SortOption.USAGE -> filtered.sortedByDescending { it.totalDownBytes + it.totalUpBytes }
            SortOption.NAME -> filtered.sortedBy { it.name.lowercase() }
            SortOption.LIMITED -> filtered.sortedByDescending {
                when (it.ruleState) {
                    RuleState.BLOCK -> 3
                    RuleState.ALLOW -> 2
                    RuleState.NONE -> if (it.downLimitBytes > 0 || it.upLimitBytes > 0) 1 else 0
                }
            }
        }
    }

    val totalDown = displayedApps.sumOf { it.currentDownSpeed }
    val totalUp = displayedApps.sumOf { it.currentUpSpeed }
    val maxAppSpeed = (displayedApps.maxOfOrNull { it.currentDownSpeed + it.currentUpSpeed } ?: 1L).coerceAtLeast(1024L)

    Scaffold(
        topBar = {
            Column(modifier = Modifier.background(Color(0xFF131A2A))) {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Speed, contentDescription = null, tint = Color(0xFF00E5FF), modifier = Modifier.size(26.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text("NetLimiter", fontWeight = FontWeight.ExtraBold, fontSize = 19.sp, color = Color.White)
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("↓ ${formatRate(totalDown)}", fontSize = 11.sp, color = Color(0xFF00E676), fontFamily = FontFamily.Monospace)
                                    Spacer(modifier = Modifier.width(10.dp))
                                    Text("↑ ${formatRate(totalUp)}", fontSize = 11.sp, color = Color(0xFF00E5FF), fontFamily = FontFamily.Monospace)
                                }
                            }
                        }
                    },
                    actions = {
                        Button(
                            onClick = {
                                if (!isVpnRunning) {
                                    val intent = VpnService.prepare(context)
                                    if (intent != null) vpnPermissionLauncher.launch(intent)
                                    else {
                                        context.startForegroundService(Intent(context, LocalVpnService::class.java))
                                        isVpnRunning = true
                                    }
                                } else {
                                    context.startService(Intent(context, LocalVpnService::class.java).apply { action = "STOP_VPN" })
                                    isVpnRunning = false
                                }
                            },
                            shape = RoundedCornerShape(8.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isVpnRunning) Color(0xFFFF1744) else Color(0xFF00C853)
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            Icon(if (isVpnRunning) Icons.Default.Stop else Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text(if (isVpnRunning) "إيقاف" else "تشغيل", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF131A2A))
                )

                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        placeholder = { Text("بحث بالاسم...", fontSize = 13.sp) },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                        singleLine = true,
                        modifier = Modifier.weight(1f).height(48.dp),
                        shape = RoundedCornerShape(8.dp),
                        textStyle = LocalTextStyle.current.copy(fontSize = 13.sp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    FilterChip(
                        selected = showSystemApps,
                        onClick = { showSystemApps = !showSystemApps },
                        label = { Text("النظام", fontSize = 12.sp) }
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    SortOption.entries.forEach { option ->
                        val selected = currentSort == option
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (selected) Color(0xFF00E5FF).copy(alpha = 0.2f) else Color(0xFF1E293B),
                            border = BorderStroke(1.dp, if (selected) Color(0xFF00E5FF) else Color.Transparent),
                            modifier = Modifier.clickable { currentSort = option }
                        ) {
                            Text(
                                text = option.label,
                                color = if (selected) Color(0xFF00E5FF) else Color(0xFF94A3B8),
                                fontSize = 11.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF0F172A))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("التطبيق / الاستهلاك", color = Color(0xFF64748B), fontSize = 11.sp, modifier = Modifier.weight(1.4f))
                    Text("التنزيل (DL)", color = Color(0xFF00E676), fontSize = 11.sp, modifier = Modifier.weight(0.9f))
                    Text("الرفع (UL)", color = Color(0xFF00E5FF), fontSize = 11.sp, modifier = Modifier.weight(0.9f))
                    Text("الحالة", color = Color(0xFFE2E8F0), fontSize = 11.sp)
                }
                HorizontalDivider(color = Color(0xFF1E293B))
            }
        },
        containerColor = Color(0xFF0B0F19)
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(vertical = 4.dp)
        ) {
            items(displayedApps, key = { it.packageName }) { app ->
                NetLimiterRow(
                    app = app,
                    maxSpeedReference = maxAppSpeed,
                    onEditLimits = { selectedAppForEdit = app },
                    onCycleRuleState = {
                        // التبديل بين: طبيعي (فارغ) -> سماح (✓) -> إيقاف/حظر (✕) -> طبيعي (فارغ)
                        app.ruleState = when (app.ruleState) {
                            RuleState.NONE -> RuleState.ALLOW
                            RuleState.ALLOW -> RuleState.BLOCK
                            RuleState.BLOCK -> RuleState.NONE
                        }
                        if (app.ruleState == RuleState.BLOCK) {
                            LocalVpnService.blockedPackages.add(app.packageName)
                        } else {
                            LocalVpnService.blockedPackages.remove(app.packageName)
                        }
                        LocalVpnService.instance?.restartVpnInterface()
                        TrafficEngine.setAppRule(
                            app.uid,
                            app.ruleState == RuleState.BLOCK,
                            app.downLimitBytes / 1024L,
                            app.upLimitBytes / 1024L
                        )
                        tick++
                    }
                )
                HorizontalDivider(color = Color(0xFF161F33), thickness = 0.7.dp)
            }
        }
    }

    selectedAppForEdit?.let { targetApp ->
        SpeedLimitDialog(
            app = targetApp,
            onDismiss = { selectedAppForEdit = null },
            onSave = { downBytes, upBytes ->
                targetApp.downLimitBytes = downBytes
                targetApp.upLimitBytes = upBytes
                if ((downBytes > 0 || upBytes > 0) && targetApp.ruleState == RuleState.NONE) {
                    targetApp.ruleState = RuleState.ALLOW
                }
                TrafficEngine.setAppRule(
                    targetApp.uid,
                    targetApp.ruleState == RuleState.BLOCK,
                    if (downBytes > 0) (downBytes / 1024L).coerceAtLeast(1L) else 0L,
                    if (upBytes > 0) (upBytes / 1024L).coerceAtLeast(1L) else 0L
                )
                tick++
                selectedAppForEdit = null
            }
        )
    }
}

@Composable
fun NetLimiterRow(
    app: AppRuleModel,
    maxSpeedReference: Long,
    onEditLimits: () -> Unit,
    onCycleRuleState: () -> Unit
) {
    val speedRatio = ((app.currentDownSpeed + app.currentUpSpeed).toFloat() / maxSpeedReference.toFloat()).coerceIn(0f, 1f)

    Box(modifier = Modifier.fillMaxWidth()) {
        if (speedRatio > 0.01f) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .fillMaxWidth(speedRatio)
                    .background(Color(0xFF00E5FF).copy(alpha = 0.08f))
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { onEditLimits() }
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1.4f)) {
                val bitmap = remember(app.packageName) { app.icon.toBitmap(72, 72).asImageBitmap() }
                Image(bitmap = bitmap, contentDescription = null, modifier = Modifier.size(34.dp).clip(RoundedCornerShape(6.dp)))
                Spacer(modifier = Modifier.width(8.dp))
                Column {
                    Text(
                        text = app.name,
                        color = when (app.ruleState) {
                            RuleState.BLOCK -> Color(0xFFFF5252)
                            RuleState.ALLOW -> Color(0xFF00E676)
                            RuleState.NONE -> Color.White
                        },
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "المجموع: ${formatSize(app.totalDownBytes + app.totalUpBytes)}",
                        color = Color(0xFF64748B),
                        fontSize = 10.sp,
                        fontFamily = FontFamily.Monospace
                    )
                }
            }

            Column(modifier = Modifier.weight(0.9f)) {
                Text(
                    text = formatRate(app.currentDownSpeed),
                    color = Color(0xFF00E676),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = if (app.downLimitBytes > 0) Color(0xFFFFAB00).copy(alpha = 0.2f) else Color(0xFF1E293B),
                    modifier = Modifier.padding(top = 2.dp)
                ) {
                    Text(
                        text = if (app.downLimitBytes > 0) "حد: ${formatRate(app.downLimitBytes)}" else "طبيعي",
                        color = if (app.downLimitBytes > 0) Color(0xFFFFAB00) else Color(0xFF94A3B8),
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }

            Column(modifier = Modifier.weight(0.9f)) {
                Text(
                    text = formatRate(app.currentUpSpeed),
                    color = Color(0xFF00E5FF),
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Bold
                )
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = if (app.upLimitBytes > 0) Color(0xFFFFAB00).copy(alpha = 0.2f) else Color(0xFF1E293B),
                    modifier = Modifier.padding(top = 2.dp)
                ) {
                    Text(
                        text = if (app.upLimitBytes > 0) "حد: ${formatRate(app.upLimitBytes)}" else "طبيعي",
                        color = if (app.upLimitBytes > 0) Color(0xFFFFAB00) else Color(0xFF94A3B8),
                        fontSize = 9.sp,
                        fontFamily = FontFamily.Monospace,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                    )
                }
            }

            // زر ثلاثي الحالات: فارغ (طبيعي) | صح أخضر (✓ سماح) | خطأ أحمر (✕ إيقاف)
            val (boxBg, borderColor, iconVector, iconTint) = when (app.ruleState) {
                RuleState.NONE -> Quad(Color(0xFF1E293B), Color(0xFF475569), null, Color.Transparent)
                RuleState.ALLOW -> Quad(Color(0xFF00C853).copy(alpha = 0.2f), Color(0xFF00E676), Icons.Default.Check, Color(0xFF00E676))
                RuleState.BLOCK -> Quad(Color(0xFFFF1744).copy(alpha = 0.2f), Color(0xFFFF1744), Icons.Default.Close, Color(0xFFFF5252))
            }

            Surface(
                shape = RoundedCornerShape(6.dp),
                color = boxBg,
                border = BorderStroke(1.5.dp, borderColor),
                modifier = Modifier
                    .size(30.dp)
                    .clickable { onCycleRuleState() }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (iconVector != null) {
                        Icon(
                            imageVector = iconVector,
                            contentDescription = null,
                            tint = iconTint,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

@Composable
fun SpeedLimitDialog(
    app: AppRuleModel,
    onDismiss: () -> Unit,
    onSave: (downBytes: Long, upBytes: Long) -> Unit
) {
    var downValue by remember {
        mutableStateOf(if (app.downLimitBytes > 0) (app.downLimitBytes / 1024L).toString() else "")
    }
    var downUnit by remember { mutableStateOf(SpeedUnit.KB) }

    var upValue by remember {
        mutableStateOf(if (app.upLimitBytes > 0) (app.upLimitBytes / 1024L).toString() else "")
    }
    var upUnit by remember { mutableStateOf(SpeedUnit.KB) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF131A2A),
        title = {
            Text("تحديد سرعة: ${app.name}", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("اترك الحقل فارغاً أو 0 لإلغاء التقييد (سرعة مفتوحة).", color = Color(0xFF94A3B8), fontSize = 12.sp)

                Text("الحد الأقصى للتنزيل (Download):", color = Color(0xFF00E676), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = downValue,
                        onValueChange = { downValue = it },
                        placeholder = { Text("مثال: 50") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    UnitSelector(selectedUnit = downUnit, onUnitSelected = { downUnit = it })
                }

                Text("الحد الأقصى للرفع (Upload):", color = Color(0xFF00E5FF), fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = upValue,
                        onValueChange = { upValue = it },
                        placeholder = { Text("مثال: 20") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    UnitSelector(selectedUnit = upUnit, onUnitSelected = { upUnit = it })
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val dNum = downValue.toDoubleOrNull() ?: 0.0
                    val uNum = upValue.toDoubleOrNull() ?: 0.0
                    val dBytes = (dNum * downUnit.multiplierToBytes).toLong().coerceAtLeast(0L)
                    val uBytes = (uNum * upUnit.multiplierToBytes).toLong().coerceAtLeast(0L)
                    onSave(dBytes, uBytes)
                },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF00E5FF), contentColor = Color.Black)
            ) {
                Text("تطبيق الحد", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("إلغاء", color = Color(0xFF94A3B8))
            }
        }
    )
}

@Composable
fun UnitSelector(selectedUnit: SpeedUnit, onUnitSelected: (SpeedUnit) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        SpeedUnit.entries.forEach { unit ->
            val active = selectedUnit == unit
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = if (active) Color(0xFF00E5FF) else Color(0xFF1E293B),
                modifier = Modifier.clickable { onUnitSelected(unit) }
            ) {
                Text(
                    text = unit.label,
                    color = if (active) Color.Black else Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp)
                )
            }
        }
    }
}

fun formatRate(bytesPerSec: Long): String {
    return when {
        bytesPerSec >= 1024L * 1024L -> String.format("%.2f MB/s", bytesPerSec / (1024.0 * 1024.0))
        bytesPerSec >= 1024L -> String.format("%.1f KB/s", bytesPerSec / 1024.0)
        else -> "$bytesPerSec B/s"
    }
}

fun formatSize(bytes: Long): String {
    return when {
        bytes >= 1024L * 1024L * 1024L -> String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
        bytes >= 1024L -> String.format("%.1f KB", bytes / 1024.0)
        else -> "$bytes B"
    }
}
