package com.gvigniter.app.ui.components

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gvigniter.app.BuildConfig
import com.gvigniter.app.model.AppSettings
import com.gvigniter.app.model.AppUpdateInfo
import com.gvigniter.app.model.LogEntry
import com.gvigniter.app.model.LogLevel
import com.gvigniter.app.model.RegionCardState
import com.gvigniter.app.model.ThemePreset
import com.gvigniter.app.ui.theme.LocalIgniterPalette
import com.gvigniter.app.ui.theme.TabularMonoStyle

@Composable
fun FloatingBottomControlDock(
    latestLog: LogEntry?,
    isRefreshingPool: Boolean,
    onOpenLogDrawer: () -> Unit,
    onRefreshPool: () -> Unit,
    onForceResetGv: () -> Unit,
    modifier: Modifier = Modifier
) {
    val palette = LocalIgniterPalette.current
    val infinite = rememberInfiniteTransition(label = "refreshSpin")
    val spinAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1000, easing = LinearEasing)),
        label = "spinAngle"
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Compact Terminal Log Preview Bar (tap to expand developer terminal drawer)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(palette.terminalBarSurface)
                .border(1.dp, palette.borderHighlightTop, RoundedCornerShape(16.dp))
                .clickable(onClick = onOpenLogDrawer)
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Rounded.Terminal,
                contentDescription = null,
                tint = palette.primaryAccent,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            if (latestLog != null) {
                LogLevelBadge(level = latestLog.level)
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = latestLog.message,
                    style = TabularMonoStyle,
                    color = palette.textSecondary,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            } else {
                Text(
                    text = "点火日志终端就绪 · 点击展开完整诊断输出",
                    style = TabularMonoStyle,
                    color = palette.textMuted,
                    fontSize = 11.5.sp,
                    modifier = Modifier.weight(1f)
                )
            }
            Spacer(modifier = Modifier.width(6.dp))
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowUp,
                contentDescription = "展开点火日志",
                tint = palette.textMuted,
                modifier = Modifier.size(18.dp)
            )
        }

        // Dual-Capsule Floating Control Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Secondary Frosted Capsule: 刷新节点池
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
                    .clip(RoundedCornerShape(50))
                    .background(palette.cardGlassSelected)
                    .border(
                        1.dp,
                        Brush.linearGradient(listOf(palette.borderHighlightTop, palette.borderHighlightBottom)),
                        RoundedCornerShape(50)
                    )
                    .clickable(enabled = !isRefreshingPool, onClick = onRefreshPool)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.Refresh,
                    contentDescription = null,
                    tint = palette.textPrimary,
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer {
                            rotationZ = if (isRefreshingPool) spinAngle else 0f
                        }
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isRefreshingPool) "测活中..." else "刷新节点池",
                    color = palette.textPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }

            // Primary Specular Highlight Capsule: 强力重置 GV
            Row(
                modifier = Modifier
                    .weight(1.08f)
                    .height(50.dp)
                    .clip(RoundedCornerShape(50))
                    .background(
                        Brush.horizontalGradient(
                            listOf(
                                palette.primaryAccent,
                                palette.secondaryAccent.copy(alpha = 0.88f)
                            )
                        )
                    )
                    .border(1.dp, Color(0x45FFFFFF), RoundedCornerShape(50))
                    .clickable(onClick = onForceResetGv)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Rounded.PowerSettingsNew,
                    contentDescription = null,
                    tint = palette.onPrimaryAccent,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "强力重置 GV",
                    color = palette.onPrimaryAccent,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
fun LogLevelBadge(level: LogLevel) {
    val palette = LocalIgniterPalette.current
    val (bg, fg) = when (level) {
        LogLevel.INFO -> palette.textSecondary.copy(alpha = 0.16f) to palette.textSecondary
        LogLevel.OK -> palette.emeraldConnected.copy(alpha = 0.16f) to palette.emeraldConnected
        LogLevel.WARN -> palette.amberIgniting.copy(alpha = 0.16f) to palette.amberIgniting
        LogLevel.ERR -> palette.coralError.copy(alpha = 0.16f) to palette.coralError
    }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(bg)
            .padding(horizontal = 5.dp, vertical = 1.5.dp)
    ) {
        Text(
            text = level.badge,
            style = TabularMonoStyle,
            color = fg,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

/**
 * Developer Terminal Log Drawer (ModalBottomSheet -> full Predictive Back support).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TerminalLogBottomSheet(
    logs: List<LogEntry>,
    onClearLogs: () -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalIgniterPalette.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val listState = rememberLazyListState()

    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) {
            listState.animateScrollToItem(logs.lastIndex)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.sheetSurface,
        scrimColor = palette.sheetScrim
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Terminal,
                        contentDescription = null,
                        tint = palette.primaryAccent,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "点火诊断终端",
                        color = palette.textPrimary,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = {
                            val text = logs.joinToString("\n") { "[${it.timestamp}] [${it.level.badge}] ${it.message}" }
                            copyToClipboard(context, "GV Igniter Logs", text)
                            Toast.makeText(context, "已复制全部点火日志", Toast.LENGTH_SHORT).show()
                        }
                    ) {
                        Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("复制", fontSize = 13.sp)
                    }
                    TextButton(onClick = onClearLogs) {
                        Icon(Icons.Rounded.DeleteOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("清空", fontSize = 13.sp, color = palette.coralError)
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(360.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(palette.terminalSurface)
                    .border(1.dp, palette.subtleOutline, RoundedCornerShape(16.dp))
                    .padding(12.dp)
            ) {
                if (logs.isEmpty()) {
                    Text(
                        text = "$ 等待点火指令...",
                        style = TabularMonoStyle,
                        color = palette.textMuted,
                        fontSize = 12.sp
                    )
                } else {
                    LazyColumn(
                        state = listState,
                        verticalArrangement = Arrangement.spacedBy(7.dp)
                    ) {
                        items(logs, key = { it.id }) { item ->
                            Row(
                                verticalAlignment = Alignment.Top,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = item.timestamp,
                                    style = TabularMonoStyle,
                                    color = palette.textMuted,
                                    fontSize = 11.sp
                                )
                                Spacer(modifier = Modifier.width(7.dp))
                                LogLevelBadge(level = item.level)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = item.message,
                                    style = TabularMonoStyle,
                                    color = palette.textPrimary.copy(alpha = 0.92f),
                                    fontSize = 11.8.sp,
                                    lineHeight = 16.5.sp
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}

/**
 * Long-press Region Configuration ModalBottomSheet:
 * - Toggle Direct Pre-Hop Mode (No GV)
 * - Add private personal node
 * - View & single-select candidate nodes
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RegionOptionsBottomSheet(
    cardState: RegionCardState,
    onToggleDirectMode: (Boolean) -> Unit,
    onSelectNode: (String?) -> Unit,
    onAddPrivateNode: (String) -> Boolean,
    onDeletePrivateNode: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalIgniterPalette.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var privateInput by remember { mutableStateOf("") }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.sheetSurface,
        scrimColor = palette.sheetScrim
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            // Header
            Row(verticalAlignment = Alignment.CenterVertically) {
                RegionVectorFlag(region = cardState.region, sizeDp = 34.dp)
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = "${cardState.region.cnName} (${cardState.region.code}) · 地区高级控制",
                        color = palette.textPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "配置直连策略、添加私有节点或手动锁定出口候选",
                        color = palette.textSecondary,
                        fontSize = 12.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 1. Direct Pre-Hop Mode Toggle
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(palette.cardGlass)
                    .border(1.dp, palette.borderHighlightTop, RoundedCornerShape(18.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        text = "仅用前置直连（不跳 Google VPN）",
                        color = palette.textPrimary,
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "启用 Xray v26 系统级 TUN 直连，兼容账号归属地拒绝 Google VPN 接管印度/土耳其的场景",
                        color = palette.textSecondary,
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp
                    )
                }
                Switch(
                    checked = cardState.directOnlyMode,
                    onCheckedChange = onToggleDirectMode,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = palette.onPrimaryAccent,
                        checkedTrackColor = palette.glacierCyan
                    )
                )
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 2. Add Personal Private Node
            Text(
                text = "添加个人私有节点",
                color = palette.textSecondary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = privateInput,
                    onValueChange = { privateInput = it },
                    placeholder = {
                        Text(
                            "粘贴 hy2:// vless:// trojan:// 或 vmess://",
                            fontSize = 12.sp,
                            color = palette.textMuted
                        )
                    },
                    singleLine = true,
                    trailingIcon = {
                        IconButton(onClick = {
                            val clip = readClipboard(context)
                            if (clip.isNotBlank()) privateInput = clip
                        }) {
                            Icon(
                                Icons.Rounded.ContentPaste,
                                contentDescription = "粘贴",
                                tint = palette.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    },
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = palette.primaryAccent,
                        unfocusedBorderColor = palette.subtleOutline,
                        focusedTextColor = palette.textPrimary,
                        unfocusedTextColor = palette.textPrimary
                    ),
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.weight(1f)
                )

                Button(
                    onClick = {
                        if (privateInput.isNotBlank()) {
                            val ok = onAddPrivateNode(privateInput)
                            if (ok) {
                                privateInput = ""
                                Toast.makeText(context, "节点已加入并开始测速", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, "格式无效或属于受过滤地址", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.primaryAccent,
                        contentColor = palette.onPrimaryAccent
                    ),
                    modifier = Modifier.height(54.dp)
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(2.dp))
                    Text("添加", fontWeight = FontWeight.Bold)
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // 3. Candidate Nodes Single-Choice List
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "候选出口节点 (${cardState.candidates.size})",
                    color = palette.textSecondary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
                if (cardState.selectedNodeId != null) {
                    TextButton(onClick = { onSelectNode(null) }) {
                        Text("恢复自动择优", fontSize = 12.sp, color = palette.primaryAccent)
                    }
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 120.dp, max = 270.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (cardState.candidates.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 24.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "当前池中暂无节点，请刷新节点池或在上方添加私有节点",
                                color = palette.textMuted,
                                fontSize = 12.5.sp
                            )
                        }
                    }
                } else {
                    items(cardState.candidates, key = { it.id }) { node ->
                        val selected = cardState.activeNode?.id == node.id
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(if (selected) palette.cardGlassSelected else palette.cardGlass)
                                .border(
                                    0.9.dp,
                                    if (selected) palette.primaryAccent.copy(alpha = 0.6f) else palette.subtleOutline,
                                    RoundedCornerShape(14.dp)
                                )
                                .clickable { onSelectNode(node.id) }
                                .padding(horizontal = 10.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = { onSelectNode(node.id) },
                                colors = RadioButtonDefaults.colors(selectedColor = palette.primaryAccent)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    val tagText = when {
                                        node.sourceTag == "bootstrap" -> "⚡引导本机"
                                        node.isPrivate -> "私有"
                                        node.sourceTag == "cf-worker" -> "CF-WORKER"
                                        node.viaBootstrap -> "⚡引导·${node.protocol.label}"
                                        else -> node.protocol.label
                                    }
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(palette.primaryAccent.copy(alpha = 0.16f))
                                            .padding(horizontal = 5.dp, vertical = 1.dp)
                                    ) {
                                        Text(
                                            text = tagText,
                                            color = palette.primaryAccent,
                                            fontSize = 9.5.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Text(
                                        text = node.name,
                                        color = palette.textPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = "${node.host}:${node.port}",
                                    style = TabularMonoStyle,
                                    color = palette.textMuted,
                                    fontSize = 11.sp
                                )
                            }

                            Text(
                                text = if (node.isAlive) "${node.latencyMs}ms" else "超时",
                                style = TabularMonoStyle,
                                color = if (node.isAlive) palette.emeraldConnected else palette.textMuted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 6.dp)
                            )

                            if (node.isPrivate) {
                                IconButton(
                                    onClick = { onDeletePrivateNode(node.rawUri) },
                                    modifier = Modifier.size(30.dp)
                                ) {
                                    Icon(
                                        Icons.Rounded.DeleteOutline,
                                        contentDescription = "删除",
                                        tint = palette.coralError,
                                        modifier = Modifier.size(17.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}

/**
 * Settings & Bespoke Theme Switcher ModalBottomSheet.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsBottomSheet(
    settings: AppSettings,
    coreVersion: String,
    isCheckingUpdate: Boolean,
    updateInfo: AppUpdateInfo?,
    updateCheckMessage: String?,
    onCheckUpdate: () -> Unit,
    onSelectTheme: (ThemePreset) -> Unit,
    onSaveSettings: (AppSettings) -> Unit,
    onDismiss: () -> Unit
) {
    val palette = LocalIgniterPalette.current
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var bootstrapNodeUri by remember(settings.bootstrapNodeUri) { mutableStateOf(settings.bootstrapNodeUri) }
    var bootstrapEnabled by remember(settings.bootstrapEnabled) { mutableStateOf(settings.bootstrapEnabled) }
    var workerDomain by remember(settings.workerDomain) { mutableStateOf(settings.workerDomain) }
    var workerUuid by remember(settings.workerUuid) { mutableStateOf(settings.workerUuid) }
    var customSubUrl by remember(settings.customSubUrl) { mutableStateOf(settings.customSubUrl) }
    var autoReturn by remember(settings.autoReturnToApp) { mutableStateOf(settings.autoReturnToApp) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = palette.sheetSurface,
        scrimColor = palette.sheetScrim
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            Text(
                text = "高定视觉与云端节点源设置",
                color = palette.textPrimary,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold
            )

            Spacer(modifier = Modifier.height(16.dp))

            // 0. Startup Bootstrap Accelerator Node (solves 5G TW/SG/IN/JP discovery!)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(palette.cardGlassSelected)
                    .border(1.dp, palette.primaryAccent.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "⚡ 启动引导前置节点（5G 破壁搜源）",
                        color = palette.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "打开 App 自动先启用此节点拉取并测活 6 地区（台湾/新加坡/印度/日本），点火时自动走双跳秒连",
                        color = palette.textSecondary,
                        fontSize = 11.sp
                    )
                }
                Switch(
                    checked = bootstrapEnabled,
                    onCheckedChange = { bootstrapEnabled = it },
                    colors = SwitchDefaults.colors(checkedTrackColor = palette.primaryAccent)
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = bootstrapNodeUri,
                onValueChange = { bootstrapNodeUri = it },
                label = { Text("个人引导节点（推荐美国 hy2:// 或 vmess://）") },
                placeholder = { Text("hy2://密码@域名:端口?sni=...", fontSize = 12.sp) },
                singleLine = true,
                trailingIcon = {
                    IconButton(onClick = {
                        val clip = readClipboard(context)
                        if (clip.isNotBlank()) bootstrapNodeUri = clip
                    }) {
                        Icon(
                            Icons.Rounded.ContentPaste,
                            contentDescription = "粘贴",
                            tint = palette.primaryAccent,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(16.dp))

            // 1. 3 Bespoke Theme Presets
            Text(
                text = "高定主题配色",
                color = palette.textSecondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(8.dp))

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ThemePreset.entries.forEach { preset ->
                    val active = settings.themePreset == preset
                    val swatch = when (preset) {
                        ThemePreset.OBSIDIAN_TITANIUM -> Color(0xFF38BDF8)
                        ThemePreset.PORCELAIN_FROST -> Color(0xFF0284C7)
                        ThemePreset.NOIR_GOLD -> Color(0xFFE5C158)
                        ThemePreset.MATERIAL_YOU -> Color(0xFF10B981)
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (active) palette.cardGlassSelected else palette.cardGlass)
                            .border(
                                1.dp,
                                if (active) swatch.copy(alpha = 0.75f) else palette.subtleOutline,
                                RoundedCornerShape(16.dp)
                            )
                            .clickable { onSelectTheme(preset) }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(18.dp)
                                .clip(CircleShape)
                                .background(swatch)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = preset.title,
                                color = palette.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = preset.subtitle,
                                color = palette.textSecondary,
                                fontSize = 11.5.sp
                            )
                        }
                        RadioButton(
                            selected = active,
                            onClick = { onSelectTheme(preset) },
                            colors = RadioButtonDefaults.colors(selectedColor = swatch)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))

            // 2. Custom Subscription / Optional Private Relay Feed
            Text(
                text = "节点订阅源与私有扩展（推荐自备订阅或长按卡片添加节点）",
                color = palette.textSecondary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "已默认移除 Cloudflare Worker 中转（易触发滥用封禁），改为直连多 CDN 实时节点池 + 本地 Xray 测活。",
                color = palette.textMuted,
                fontSize = 11.sp
            )
            Spacer(modifier = Modifier.height(8.dp))

            OutlinedTextField(
                value = customSubUrl,
                onValueChange = { customSubUrl = it },
                label = { Text("自定义订阅链接 URL（推荐，支持 V2Ray Base64）") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = workerDomain,
                onValueChange = { workerDomain = it },
                label = { Text("可选：自定义静态节点 Feed 域名（留空禁用）") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = workerUuid,
                onValueChange = { workerUuid = it },
                label = { Text("可选：Feed UUID 参数") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(14.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(palette.cardGlass)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "唤醒 Google VPN 后自动切回本应用",
                        color = palette.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "经由 Shizuku shell 合规切回前台，兼容 Android 15–18 BAL 限制",
                        color = palette.textSecondary,
                        fontSize = 11.sp
                    )
                }
                Switch(
                    checked = autoReturn,
                    onCheckedChange = { autoReturn = it },
                    colors = SwitchDefaults.colors(checkedTrackColor = palette.primaryAccent)
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Version & In-App Update Card
            val editionLabel = if (BuildConfig.IS_ROOT_EDITION) "Root 版" else "Shizuku 免 Root 版"
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (updateInfo?.isUpdateAvailable == true) palette.cardGlassSelected else palette.cardGlass)
                    .border(
                        1.dp,
                        if (updateInfo?.isUpdateAvailable == true) palette.primaryAccent.copy(alpha = 0.55f) else palette.subtleOutline,
                        RoundedCornerShape(16.dp)
                    )
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SystemUpdate,
                                contentDescription = null,
                                tint = palette.primaryAccent,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "版本与检查更新",
                                color = palette.textPrimary,
                                fontSize = 13.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "当前 v${BuildConfig.VERSION_NAME} · $editionLabel",
                            style = TabularMonoStyle,
                            color = palette.textSecondary,
                            fontSize = 11.5.sp
                        )
                    }
                    Button(
                        onClick = onCheckUpdate,
                        enabled = !isCheckingUpdate,
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = palette.primaryAccent.copy(alpha = 0.16f),
                            contentColor = palette.primaryAccent
                        )
                    ) {
                        if (isCheckingUpdate) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(14.dp),
                                strokeWidth = 2.dp,
                                color = palette.primaryAccent
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("检查中", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        } else {
                            Text("检查更新", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }

                if (!updateCheckMessage.isNullOrBlank()) {
                    Text(
                        text = updateCheckMessage,
                        color = when {
                            updateInfo?.isUpdateAvailable == true -> palette.primaryAccent
                            updateCheckMessage.contains("最新") -> palette.emeraldConnected
                            else -> palette.textSecondary
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }

                if (updateInfo != null && updateInfo.isUpdateAvailable) {
                    if (updateInfo.releaseNotes.isNotBlank()) {
                        Text(
                            text = updateInfo.releaseNotes
                                .replace(Regex("[#*`>]"), "")
                                .lines()
                                .map { it.trim() }
                                .filter { it.isNotBlank() }
                                .take(4)
                                .joinToString("\n"),
                            color = palette.textSecondary,
                            fontSize = 11.sp,
                            lineHeight = 16.sp,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(updateInfo.mirrorDownloadUrl)))
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.primaryAccent,
                                contentColor = palette.onPrimaryAccent
                            ),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(15.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("国内加速下载", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        TextButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(updateInfo.downloadUrl)))
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = "GitHub 原链下载",
                                color = palette.primaryAccent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // Android 16/17+ Notification & Restricted Settings quick entry
            TextButton(
                onClick = {
                    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.fromParts("package", context.packageName, null)
                    }
                    context.startActivity(intent)
                }
            ) {
                Text(
                    text = "打开系统应用详情（检查通知权限 / Android 16–18 受限设置）",
                    color = palette.primaryAccent,
                    fontSize = 12.5.sp
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Button(
                onClick = {
                    onSaveSettings(
                        settings.copy(
                            bootstrapNodeUri = bootstrapNodeUri.trim(),
                            bootstrapEnabled = bootstrapEnabled,
                            workerDomain = workerDomain.trim(),
                            workerUuid = workerUuid.trim(),
                            customSubUrl = customSubUrl.trim(),
                            autoReturnToApp = autoReturn
                        )
                    )
                    onDismiss()
                },
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.primaryAccent,
                    contentColor = palette.onPrimaryAccent
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
            ) {
                Text("保存并应用", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            }

            Spacer(modifier = Modifier.height(14.dp))

            Text(
                text = "GV 点火器 v${BuildConfig.VERSION_NAME} · 16 KB Page Aligned · $coreVersion · API ${android.os.Build.VERSION.SDK_INT}",
                style = TabularMonoStyle,
                color = palette.textMuted,
                fontSize = 10.5.sp
            )
            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

private fun readClipboard(context: Context): String {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    return cm.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
}
