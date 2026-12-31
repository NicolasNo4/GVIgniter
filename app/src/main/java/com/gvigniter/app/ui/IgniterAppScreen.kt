package com.gvigniter.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gvigniter.app.core.IgnitionViewModel
import com.gvigniter.app.model.RegionCode
import com.gvigniter.app.shizuku.ShizukuStatus
import com.gvigniter.app.ui.components.FloatingBottomControlDock
import com.gvigniter.app.ui.components.HeroDashboard
import com.gvigniter.app.ui.components.IgniterBrandEmblem
import com.gvigniter.app.ui.components.RegionCardsGrid
import com.gvigniter.app.ui.components.RegionOptionsBottomSheet
import com.gvigniter.app.ui.components.SettingsBottomSheet
import com.gvigniter.app.ui.components.TerminalLogBottomSheet
import com.gvigniter.app.ui.theme.GVIgniterTheme
import com.gvigniter.app.ui.theme.LocalIgniterPalette
import com.gvigniter.app.ui.theme.resolveAmbientGlowColor

@Composable
fun IgniterAppScreen(viewModel: IgnitionViewModel) {
    val state by viewModel.uiState.collectAsState()

    var showLogDrawer by remember { mutableStateOf(false) }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var editingRegion by remember { mutableStateOf<RegionCode?>(null) }

    // Predictive Back handling when any overlay state is open
    BackHandler(enabled = showLogDrawer || showSettingsSheet || editingRegion != null) {
        when {
            editingRegion != null -> editingRegion = null
            showSettingsSheet -> showSettingsSheet = false
            showLogDrawer -> showLogDrawer = false
        }
    }

    GVIgniterTheme(themePreset = state.settings.themePreset) {
        val palette = LocalIgniterPalette.current
        val ambientGlow = resolveAmbientGlowColor(stage = state.stage, palette = palette)

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(palette.canvasTop, palette.canvasBottom)
                    )
                )
        ) {
            // Top Ambient Atmospheric Glow Canvas
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(ambientGlow, Color.Transparent),
                        center = Offset(size.width * 0.5f, size.height * 0.06f),
                        radius = size.width * 0.92f
                    ),
                    radius = size.width * 0.92f,
                    center = Offset(size.width * 0.5f, size.height * 0.06f)
                )
            }

            Scaffold(
                containerColor = Color.Transparent,
                topBar = {
                    TopMinimalBar(
                        shizukuStatus = state.shizukuStatus,
                        hasUpdateAvailable = state.updateInfo?.isUpdateAvailable == true,
                        onShizukuCapsuleClick = { viewModel.refreshShizukuAndRequestIfNeeded() },
                        onOpenSettings = { showSettingsSheet = true }
                    )
                },
                bottomBar = {
                    FloatingBottomControlDock(
                        latestLog = state.logs.lastOrNull(),
                        isRefreshingPool = state.isRefreshingPool,
                        onOpenLogDrawer = { showLogDrawer = true },
                        onRefreshPool = { viewModel.refreshNodePool() },
                        onForceResetGv = { viewModel.forceResetGoogleVpn() }
                    )
                }
            ) { innerPadding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .displayCutoutPadding()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    Spacer(modifier = Modifier.height(2.dp))

                    HeroDashboard(
                        stage = state.stage,
                        activeRegion = state.activeRegion,
                        ignitingRegion = state.ignitingRegion,
                        exitIpInfo = state.exitIpInfo,
                        lastSyncTimeText = state.lastSyncTimeText
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "全球精选前置出口",
                            color = palette.textPrimary,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "单击点火 · 长按配置/直连",
                            color = palette.textMuted,
                            fontSize = 11.5.sp
                        )
                    }

                    RegionCardsGrid(
                        regionCards = state.regionCards,
                        activeRegion = state.activeRegion,
                        ignitingRegion = state.ignitingRegion,
                        onCardClick = { region -> viewModel.onRegionCardClicked(region) },
                        onCardLongClick = { region -> editingRegion = region }
                    )

                    Spacer(modifier = Modifier.height(16.dp))
                }
            }

            if (showLogDrawer) {
                TerminalLogBottomSheet(
                    logs = state.logs,
                    onClearLogs = { viewModel.clearLogs() },
                    onDismiss = { showLogDrawer = false }
                )
            }

            if (showSettingsSheet) {
                SettingsBottomSheet(
                    settings = state.settings,
                    coreVersion = state.coreVersion,
                    isCheckingUpdate = state.isCheckingUpdate,
                    updateInfo = state.updateInfo,
                    updateCheckMessage = state.updateCheckMessage,
                    onCheckUpdate = { viewModel.checkForUpdates(silent = false) },
                    onSelectTheme = { preset -> viewModel.updateThemePreset(preset) },
                    onSaveSettings = { updated -> viewModel.updateSettings(updated) },
                    onDismiss = { showSettingsSheet = false }
                )
            }

            editingRegion?.let { region ->
                val cardState = state.regionCards[region]
                if (cardState != null) {
                    RegionOptionsBottomSheet(
                        cardState = cardState,
                        onToggleDirectMode = { enabled -> viewModel.toggleDirectOnlyMode(region, enabled) },
                        onSelectNode = { nodeId -> viewModel.selectCandidateNode(region, nodeId) },
                        onAddPrivateNode = { raw -> viewModel.addPrivateNodeToRegion(region, raw) },
                        onDeletePrivateNode = { raw -> viewModel.deletePrivateNode(region, raw) },
                        onDismiss = { editingRegion = null }
                    )
                }
            }
        }
    }
}

@Composable
private fun TopMinimalBar(
    shizukuStatus: ShizukuStatus,
    hasUpdateAvailable: Boolean,
    onShizukuCapsuleClick: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val palette = LocalIgniterPalette.current
    val infinite = rememberInfiniteTransition(label = "shizukuDot")
    val dotAlpha by infinite.animateFloat(
        initialValue = 0.45f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dotAlpha"
    )

    val statusColor = when (shizukuStatus) {
        ShizukuStatus.READY -> palette.emeraldConnected
        ShizukuStatus.UNAUTHORIZED -> palette.amberIgniting
        ShizukuStatus.NOT_RUNNING, ShizukuStatus.NOT_INSTALLED -> palette.coralError
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .displayCutoutPadding()
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Left: Custom Vector Brand Emblem + GV 点火器
        Row(verticalAlignment = Alignment.CenterVertically) {
            IgniterBrandEmblem(
                accentColor = palette.primaryAccent,
                secondaryColor = palette.emeraldConnected
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = "GV 点火器",
                color = palette.textPrimary,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.4.sp
            )
        }

        // Right: Frosted Shizuku Status Capsule (with breathing dot) + Settings Icon
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(palette.cardGlass)
                    .border(1.dp, palette.borderHighlightTop, RoundedCornerShape(50))
                    .clickable(onClick = onShizukuCapsuleClick)
                    .padding(horizontal = 11.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(7.5.dp)
                        .clip(CircleShape)
                        .background(statusColor.copy(alpha = dotAlpha))
                )
                Spacer(modifier = Modifier.width(7.dp))
                Text(
                    text = shizukuStatus.label,
                    color = palette.textPrimary.copy(alpha = 0.90f),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium
                )
            }

            Box {
                IconButton(
                    onClick = onOpenSettings,
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(palette.cardGlass)
                        .border(0.8.dp, palette.borderHighlightTop, CircleShape)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Tune,
                        contentDescription = "设置",
                        tint = palette.textPrimary,
                        modifier = Modifier.size(18.dp)
                    )
                }
                if (hasUpdateAvailable) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .size(9.dp)
                            .clip(CircleShape)
                            .background(palette.coralError)
                            .border(1.2.dp, palette.canvasTop, CircleShape)
                    )
                }
            }
        }
    }
}
