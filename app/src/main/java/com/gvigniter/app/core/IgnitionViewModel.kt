package com.gvigniter.app.core

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gvigniter.app.BuildConfig
import com.gvigniter.app.data.NodeRepository
import com.gvigniter.app.model.AppSettings
import com.gvigniter.app.model.AppUpdateInfo
import com.gvigniter.app.model.ConnectionStage
import com.gvigniter.app.model.ExitIpInfo
import com.gvigniter.app.model.LogEntry
import com.gvigniter.app.model.LogLevel
import com.gvigniter.app.model.ProxyNode
import com.gvigniter.app.model.RegionCardState
import com.gvigniter.app.model.RegionCode
import com.gvigniter.app.model.ThemePreset
import com.gvigniter.app.shizuku.ShizukuController
import com.gvigniter.app.shizuku.ShizukuStatus
import com.gvigniter.app.vpn.PreHopVpnService
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

data class IgniterUiState(
    val shizukuStatus: ShizukuStatus = ShizukuStatus.NOT_RUNNING,
    val stage: ConnectionStage = ConnectionStage.IDLE,
    val activeRegion: RegionCode? = null,
    val ignitingRegion: RegionCode? = null,
    val exitIpInfo: ExitIpInfo? = null,
    val lastSyncTimeText: String = "尚未同步",
    val isRefreshingPool: Boolean = false,
    val coreVersion: String = "",
    val regionCards: Map<RegionCode, RegionCardState> = emptyMap(),
    val logs: List<LogEntry> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val isCheckingUpdate: Boolean = false,
    val updateInfo: AppUpdateInfo? = null,
    val updateCheckMessage: String? = null
)

class IgnitionViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val repository = NodeRepository(appContext)
    val shizukuController = ShizukuController(appContext)

    private val logIdGen = AtomicLong(1L)
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())

    private val _uiState = MutableStateFlow(createInitialState())
    val uiState: StateFlow<IgniterUiState> = _uiState.asStateFlow()

    // Emits VpnService.prepare Intent only when user activates Pure Pre-Hop Direct Mode
    private val _vpnPermissionRequest = MutableSharedFlow<Pair<Intent, RegionCode>>(extraBufferCapacity = 1)
    val vpnPermissionRequest: SharedFlow<Pair<Intent, RegionCode>> = _vpnPermissionRequest.asSharedFlow()

    private var ignitionJob: Job? = null
    private var refreshJob: Job? = null
    private var vpnSyncJob: Job? = null
    private var vpnNetworkCallback: ConnectivityManager.NetworkCallback? = null

    init {
        XrayEngine.ensureInitialized(appContext)
        shizukuController.registerListeners()

        val ver = XrayEngine.getCoreVersion()
        _uiState.update { it.copy(coreVersion = ver) }
        appendLog(LogLevel.INFO, "内核环境已初始化 · $ver")

        viewModelScope.launch {
            shizukuController.status.collect { st ->
                _uiState.update { it.copy(shizukuStatus = st) }
            }
        }

        // Real-time monitor for manual Direct TUN stop (e.g. notification action)
        viewModelScope.launch {
            PreHopVpnService.isRunning.collect { running ->
                if (!running && _uiState.value.stage == ConnectionStage.DIRECT_CONNECTED && ignitionJob?.isActive != true) {
                    _uiState.update {
                        it.copy(
                            stage = ConnectionStage.IDLE,
                            activeRegion = null,
                            ignitingRegion = null,
                            exitIpInfo = null
                        )
                    }
                    appendLog(LogLevel.INFO, "纯前置直连已断开，状态已同步为待机就绪")
                }
            }
        }

        // Real-time ConnectivityManager VPN listener: catches manual Google VPN toggle OFF/ON immediately!
        registerVpnNetworkMonitor()

        // Check if Google VPN is already active on launch & trigger automatic 6-region node sync
        viewModelScope.launch {
            checkExistingVpnStateOnLaunch()
            refreshNodePool()
        }
        // Lightweight silent update check against GitHub Releases
        viewModelScope.launch {
            delay(1800)
            checkForUpdates(silent = true)
        }
    }

    private fun registerVpnNetworkMonitor() {
        runCatching {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val req = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build()
            val cb = object : ConnectivityManager.NetworkCallback() {
                override fun onLost(network: Network) {
                    syncLiveVpnState(delayMs = 350L)
                }

                override fun onAvailable(network: Network) {
                    syncLiveVpnState(delayMs = 700L)
                }
            }
            cm.registerNetworkCallback(req, cb)
            vpnNetworkCallback = cb
        }
    }

    /**
     * Synchronizes UI connection status with actual system Google VPN / Direct TUN state.
     * Invoked automatically on Activity.onResume() and on ConnectivityManager VPN network lost/available events.
     */
    fun syncLiveVpnState(delayMs: Long = 0L) {
        if (ignitionJob?.isActive == true) return
        vpnSyncJob?.cancel()
        vpnSyncJob = viewModelScope.launch {
            if (delayMs > 0L) delay(delayMs)
            if (ignitionJob?.isActive == true) return@launch

            val currentStage = _uiState.value.stage
            val isDirectRunning = PreHopVpnService.isRunning.value
            val vpnAlive = hasActiveSystemVpn() ||
                (shizukuController.refreshStatus() == ShizukuStatus.READY && gvTunnelAlive())

            when {
                !vpnAlive && !isDirectRunning &&
                    (currentStage == ConnectionStage.GV_CONNECTED || currentStage == ConnectionStage.DIRECT_CONNECTED) -> {
                    _uiState.update {
                        it.copy(
                            stage = ConnectionStage.IDLE,
                            activeRegion = null,
                            ignitingRegion = null,
                            exitIpInfo = null
                        )
                    }
                    appendLog(LogLevel.INFO, "检测到 Google VPN 已手动关闭，状态已同步为待机就绪")
                }

                (vpnAlive || isDirectRunning) &&
                    (currentStage == ConnectionStage.IDLE || currentStage == ConnectionStage.ERROR) -> {
                    val info = repository.fetchExitIpInfo(useLocalPreHopProxy = false).getOrNull()
                    if (info != null && info.countryCode != "CN") {
                        val matchedRegion = RegionCode.fromCode(info.countryCode)
                        _uiState.update {
                            it.copy(
                                stage = if (isDirectRunning) ConnectionStage.DIRECT_CONNECTED else ConnectionStage.GV_CONNECTED,
                                activeRegion = matchedRegion,
                                ignitingRegion = null,
                                exitIpInfo = info
                            )
                        }
                        appendLog(
                            LogLevel.OK,
                            "检测到外部已开启海外隧道: ${info.countryCode} · ${info.city} (${info.ip})"
                        )
                    }
                }
            }
        }
    }

    private fun resolveHopBootstrap(
        candidate: ProxyNode,
        configuredBootstrap: ProxyNode?
    ): ProxyNode? {
        if (!candidate.viaBootstrap) return null
        if (candidate.bootstrapUri.isNotBlank()) {
            val parsed = XrayConfigBuilder.parseNodeUri(
                rawLine = candidate.bootstrapUri,
                fallbackRegion = RegionCode.US,
                isPrivate = true,
                sourceTag = "auto-bootstrap"
            )
            if (parsed != null) return parsed
        }
        return configuredBootstrap
    }

    private fun buildBootstrapFallbackNode(
        settings: AppSettings,
        latencyOverrideMs: Long? = null
    ): ProxyNode? {
        val parsed = repository.parseBootstrapNode(settings) ?: return null
        val effectiveMs = (latencyOverrideMs ?: repository.getLastBootstrapLatencyMs())
            .takeIf { it > 0L } ?: 250L
        return parsed.copy(viaBootstrap = false, latencyMs = effectiveMs)
    }

    private fun mergeBootstrapFallback(
        region: RegionCode,
        candidates: List<ProxyNode>,
        bootstrapFallback: ProxyNode?
    ): List<ProxyNode> {
        if (bootstrapFallback == null || bootstrapFallback.region != region) return candidates
        val sameEndpoint: (ProxyNode) -> Boolean = { n ->
            n.id == bootstrapFallback.id ||
                (n.protocol == bootstrapFallback.protocol &&
                    n.host.equals(bootstrapFallback.host, ignoreCase = true) &&
                    n.port == bootstrapFallback.port)
        }
        val existingAlive = candidates.firstOrNull { sameEndpoint(it) && it.isAlive }
        if (existingAlive != null) return candidates
        return listOf(bootstrapFallback) + candidates.filterNot(sameEndpoint)
    }

    private fun createInitialState(): IgniterUiState {
        val settings = repository.loadSettings()
        val bootFallback = buildBootstrapFallbackNode(settings)
        val cards = RegionCode.entries.associateWith { region ->
            val priv = repository.loadPrivateNodes(region)
            val cached = repository.loadCachedPoolNodes(region)
            val merged = mergeBootstrapFallback(
                region = region,
                candidates = (priv + cached).distinctBy { it.id },
                bootstrapFallback = bootFallback
            )
            RegionCardState(
                region = region,
                candidates = merged,
                selectedNodeId = repository.getSelectedNodeId(region),
                directOnlyMode = repository.isDirectOnlyMode(region),
                isRefreshing = false
            )
        }
        return IgniterUiState(
            settings = settings,
            regionCards = cards
        )
    }

    private suspend fun checkExistingVpnStateOnLaunch() {
        if (hasActiveSystemVpn()) {
            val info = repository.fetchExitIpInfo(useLocalPreHopProxy = false).getOrNull()
            if (info != null && info.countryCode != "CN") {
                val matchedRegion = RegionCode.fromCode(info.countryCode)
                val isDirectRunning = PreHopVpnService.isRunning.value
                _uiState.update {
                    it.copy(
                        stage = if (isDirectRunning) ConnectionStage.DIRECT_CONNECTED else ConnectionStage.GV_CONNECTED,
                        activeRegion = matchedRegion,
                        exitIpInfo = info
                    )
                }
                appendLog(
                    LogLevel.OK,
                    "检测到当前海外隧道活跃: ${info.countryCode} · ${info.city} (${info.ip})"
                )
            }
        }
    }

    fun refreshShizukuAndRequestIfNeeded() {
        val st = shizukuController.refreshStatus()
        if (BuildConfig.IS_ROOT_EDITION) {
            when (st) {
                ShizukuStatus.READY -> appendLog(LogLevel.OK, "Root (su uid=0) 权限正常，无需 Shizuku")
                ShizukuStatus.UNAUTHORIZED -> {
                    appendLog(LogLevel.WARN, "正在请求 Root 授权，请在 Magisk / KernelSU 弹窗中允许...")
                    shizukuController.requestPermissionIfNeeded()
                }
                ShizukuStatus.NOT_RUNNING -> appendLog(LogLevel.WARN, "Root 服务暂未就绪，请重试")
                ShizukuStatus.NOT_INSTALLED -> appendLog(LogLevel.ERR, "未检测到 su / Root 环境，请确认已刷入 Magisk / KernelSU / APatch")
            }
            return
        }
        when (st) {
            ShizukuStatus.READY -> appendLog(LogLevel.OK, "Shizuku UserService AIDL 权限正常")
            ShizukuStatus.UNAUTHORIZED -> {
                appendLog(LogLevel.WARN, "正在请求 Shizuku 授权...")
                shizukuController.requestPermissionIfNeeded()
            }
            ShizukuStatus.NOT_RUNNING -> appendLog(LogLevel.WARN, "Shizuku 服务未启动，请先在 Shizuku / Shizuku+ 中开启无线调试服务")
            ShizukuStatus.NOT_INSTALLED -> appendLog(LogLevel.ERR, "未检测到 Shizuku 或 Shizuku+ 应用")
        }
    }

    /**
     * Automatically fetches and probes live 6-region candidates (CF Worker + Custom Sub + 6-Country Live Pool + Private).
     */
    fun refreshNodePool() {
        if (refreshJob?.isActive == true) return
        refreshJob = viewModelScope.launch {
            val settings = _uiState.value.settings
            _uiState.update { state ->
                state.copy(
                    isRefreshingPool = true,
                    regionCards = state.regionCards.mapValues { (_, c) -> c.copy(isRefreshing = true) }
                )
            }
            val netTag = repository.detectNetworkProfile().displayName
            appendLog(LogLevel.INFO, "开始同步并测活 6 地区前置节点池 · $netTag...")

            // Step 0: If user configured a Bootstrap node (e.g. personal US HY2), start it on
            // internal port 127.0.0.1:10819 FIRST so 5G can pull GitHub Raw cleanly & unlock TW/SG/IN/JP!
            var activeBootstrap: ProxyNode? = null
            try {
                val parsedBootstrap = repository.parseBootstrapNode(settings)
                if (parsedBootstrap != null) {
                    appendLog(LogLevel.INFO, "正在激活内置加密加速引导通道...")
                    val (readyBoot, bootMs) = XrayEngine.measureNodeWithPrepared(parsedBootstrap, timeoutMs = 5000L)
                    if (bootMs > 0) {
                        val started = XrayEngine.startBootstrapProxy(readyBoot)
                        if (started.isSuccess) {
                            activeBootstrap = (started.getOrNull() ?: readyBoot).copy(
                                name = "内置高速引导节点",
                                latencyMs = bootMs,
                                viaBootstrap = false,
                                sourceTag = "bootstrap"
                            )
                            repository.saveLastBootstrapLatencyMs(bootMs)
                            // Immediately expose the live Bootstrap node on its home region card (e.g. US)
                            // as a guaranteed fallback even if the user taps another region mid-sync!
                            val bootCardNode = activeBootstrap
                            if (bootCardNode != null) {
                                _uiState.update { state ->
                                    val homeRegion = bootCardNode.region
                                    val oldCard = state.regionCards[homeRegion] ?: RegionCardState(homeRegion)
                                    val updatedList = mergeBootstrapFallback(
                                        region = homeRegion,
                                        candidates = oldCard.candidates,
                                        bootstrapFallback = bootCardNode
                                    )
                                    state.copy(
                                        regionCards = state.regionCards + (homeRegion to oldCard.copy(
                                            candidates = updatedList
                                        ))
                                    )
                                }
                            }
                            delay(200)
                            appendLog(
                                LogLevel.OK,
                                "⚡ 内置加密引导通道已生效 (${bootMs}ms)，经加速通道拉取并穿透测活 6 地区！"
                            )
                        } else {
                            appendLog(LogLevel.WARN, "内置引导通道本地启动失败，自动回退直连测活")
                        }
                    } else {
                        appendLog(LogLevel.WARN, "内置引导通道暂未响应，自动回退直连测活")
                    }
                }

                val useBootProxy = activeBootstrap != null && XrayEngine.isBootstrapRunning()
                val publicCandidates = repository.fetchPublicSixRegionCandidates(
                    customSubUrl = settings.customSubUrl,
                    useBootstrapProxy = useBootProxy
                )
                val pulledSummary = RegionCode.entries.joinToString(" ") { r ->
                    "${r.code}:${publicCandidates[r].orEmpty().size}"
                }
                appendLog(LogLevel.INFO, "已拉取公共候选源 ($pulledSummary)，开始并发测活...")
                val workerCandidates = repository.fetchWorkerNodes(settings, publicCandidates)
                val xraySemaphore = Semaphore(18)

                coroutineScope {
                    RegionCode.entries.map { region ->
                        async {
                            val priv = repository.loadPrivateNodes(region)
                            val prevAlive = repository.loadCachedPoolNodes(region).take(3)
                            val cfList = workerCandidates[region].orEmpty()
                            val pubList = publicCandidates[region].orEmpty()
                            val bootAsDirect = if (activeBootstrap != null && activeBootstrap.region == region) {
                                listOf(activeBootstrap.copy(viaBootstrap = false))
                            } else emptyList()
                            val combined = (bootAsDirect + priv + cfList + prevAlive + pubList)
                                .distinctBy { "${it.protocol}-${it.host.lowercase()}:${it.port}-${it.wsPath}" }

                            val probedRaw = repository.probeRegionCandidates(
                                candidates = combined,
                                xraySemaphore = xraySemaphore,
                                bootstrapNode = activeBootstrap
                            )
                            // Never let the already-verified Bootstrap node get dropped to dead (-1ms)
                            // due to concurrent 18-way re-probing load: always keep it alive as fallback!
                            val probed = mergeBootstrapFallback(
                                region = region,
                                candidates = probedRaw,
                                bootstrapFallback = activeBootstrap?.copy(viaBootstrap = false)
                            )
                            repository.saveCachedPoolNodes(region, probed.filter { it.isAlive })

                            _uiState.update { state ->
                                val oldCard = state.regionCards[region] ?: RegionCardState(region)
                                state.copy(
                                    regionCards = state.regionCards + (region to oldCard.copy(
                                        candidates = probed,
                                        isRefreshing = false
                                    ))
                                )
                            }
                            val aliveList = probed.filter { it.isAlive }
                            val aliveCnt = aliveList.size
                            val bestMs = aliveList.minOfOrNull { it.latencyMs }
                            if (aliveCnt > 0) {
                                val breakdown = aliveList.groupingBy { it.protocol.label }.eachCount()
                                    .entries.joinToString(" · ") { "${it.key} ${it.value}" }
                                val chainedCnt = aliveList.count { it.viaBootstrap }
                                val chainSuffix = if (chainedCnt > 0) " · ⚡引导 $chainedCnt" else ""
                                appendLog(LogLevel.OK, "[${region.code} ${region.cnName}] 测活完成: $aliveCnt 个可用 ($breakdown$chainSuffix · 最优 ${bestMs}ms)")
                            } else {
                                appendLog(LogLevel.WARN, "[${region.code} ${region.cnName}] 首轮直连未测得可用节点")
                            }
                        }
                    }.awaitAll()
                }

                // Zero-config Auto Self-Bootstrap:
                // When a user has NO personal Bootstrap node (e.g. China Telecom 5G default install),
                // if Round 1 punched out at least 1 alive direct node in ANY region while other regions
                // got 0 nodes, automatically promote the fastest alive direct node as a temporary
                // Bootstrap proxy to fetch fresh GitHub Raw pools & rescue all 0-node regions!
                if (activeBootstrap == null) {
                    val starvedRegions = RegionCode.entries.filter { r ->
                        (_uiState.value.regionCards[r]?.aliveCount ?: 0) == 0
                    }
                    val autoBootCandidate = _uiState.value.regionCards.values
                        .flatMap { it.candidates }
                        .filter { it.isAlive && !it.viaBootstrap && it.latencyMs <= 3800L && it.rawUri.isNotBlank() }
                        .minByOrNull { n ->
                            val protoRank = when {
                                n.protocol == com.gvigniter.app.model.NodeProtocol.HYSTERIA2 -> 0L
                                n.protocol == com.gvigniter.app.model.NodeProtocol.VLESS && n.reality -> 40L
                                n.protocol == com.gvigniter.app.model.NodeProtocol.TROJAN -> 80L
                                n.protocol == com.gvigniter.app.model.NodeProtocol.VMESS -> 100L
                                else -> 160L
                            }
                            n.latencyMs + protoRank
                        }

                    if (starvedRegions.isNotEmpty() && autoBootCandidate != null) {
                        val autoBootTagged = autoBootCandidate.copy(sourceTag = "auto-bootstrap")
                        appendLog(
                            LogLevel.INFO,
                            "⚡ 无个人引导且 ${starvedRegions.joinToString("/") { it.code }} 直连受阻，自动借用 [${autoBootTagged.region.code} · ${autoBootTagged.protocol.label} · ${autoBootTagged.latencyMs}ms] 启动二次穿透自举！"
                        )
                        val startedAuto = XrayEngine.startBootstrapProxy(autoBootTagged)
                        if (startedAuto.isSuccess) {
                            val liveAutoBoot = (startedAuto.getOrNull() ?: autoBootTagged).copy(
                                sourceTag = "auto-bootstrap",
                                viaBootstrap = false
                            )
                            delay(250)
                            _uiState.update { state ->
                                state.copy(
                                    regionCards = state.regionCards.mapValues { (r, c) ->
                                        if (r in starvedRegions) c.copy(isRefreshing = true) else c
                                    }
                                )
                            }
                            val rescuedPools = if (starvedRegions.any { publicCandidates[it].orEmpty().size < 20 }) {
                                repository.fetchPublicSixRegionCandidates(
                                    customSubUrl = settings.customSubUrl,
                                    useBootstrapProxy = true
                                )
                            } else {
                                publicCandidates
                            }
                            coroutineScope {
                                starvedRegions.map { region ->
                                    async {
                                        val existing = _uiState.value.regionCards[region]?.candidates.orEmpty()
                                        val freshPub = rescuedPools[region].orEmpty()
                                        val combined = (existing + freshPub)
                                            .distinctBy { "${it.protocol}-${it.host.lowercase()}:${it.port}-${it.wsPath}" }
                                        val probed = repository.probeRegionCandidates(
                                            candidates = combined,
                                            xraySemaphore = xraySemaphore,
                                            bootstrapNode = liveAutoBoot
                                        )
                                        _uiState.update { state ->
                                            val oldCard = state.regionCards[region] ?: RegionCardState(region)
                                            state.copy(
                                                regionCards = state.regionCards + (region to oldCard.copy(
                                                    candidates = probed,
                                                    isRefreshing = false
                                                ))
                                            )
                                        }
                                        val aliveList = probed.filter { it.isAlive }
                                        if (aliveList.isNotEmpty()) {
                                            val bestMs = aliveList.minOfOrNull { it.latencyMs }
                                            appendLog(
                                                LogLevel.OK,
                                                "[${region.code} ${region.cnName}] ⚡自动自举救活 ${aliveList.size} 个可用节点 (最优 ${bestMs}ms)"
                                            )
                                        } else {
                                            appendLog(
                                                LogLevel.WARN,
                                                "[${region.code} ${region.cnName}] 二次自举后仍无可用节点，建议在设置配置个人引导节点"
                                            )
                                        }
                                    }
                                }.awaitAll()
                            }
                        } else {
                            appendLog(LogLevel.WARN, "自动自举引导本地启动失败，维持首轮直连结果")
                        }
                    }
                }
            } finally {
                XrayEngine.stopBootstrapProxy()
            }

            val syncTime = timeFormat.format(Date())
            _uiState.update {
                it.copy(
                    isRefreshingPool = false,
                    lastSyncTimeText = syncTime
                )
            }
            appendLog(LogLevel.INFO, "6 地区节点池全量测活完毕 ($syncTime)")
        }
    }

    /**
     * Single-tap action on a Region Card:
     * Routes either to Google VPN Auto-Ignition (non-VpnService local proxy + Shizuku global proxy)
     * or Pure Pre-Hop Direct TUN Mode (PreHopVpnService) based on card's directOnlyMode.
     */
    fun onRegionCardClicked(region: RegionCode) {
        val card = _uiState.value.regionCards[region] ?: return
        if (card.directOnlyMode) {
            val prepareIntent = VpnService.prepare(appContext)
            if (prepareIntent != null) {
                appendLog(LogLevel.INFO, "首次启动纯前置直连模式，请授予系统 VPN 权限")
                _vpnPermissionRequest.tryEmit(prepareIntent to region)
                return
            }
            startDirectPreHopMode(region)
        } else {
            startGoogleVpnIgnition(region)
        }
    }

    fun onDirectVpnPermissionGranted(region: RegionCode) {
        startDirectPreHopMode(region)
    }

    private fun startDirectPreHopMode(region: RegionCode) {
        refreshJob?.cancel()
        _uiState.update { st ->
            st.copy(
                isRefreshingPool = false,
                regionCards = st.regionCards.mapValues { (_, c) -> c.copy(isRefreshing = false) }
            )
        }
        ignitionJob?.cancel()
        ignitionJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    stage = ConnectionStage.PROBING_PREHOP,
                    ignitingRegion = region
                )
            }
            appendLog(LogLevel.INFO, "准备开启 [${region.cnName} ${region.code}] 纯前置直连模式（不跳 Google VPN）...")

            val candidates = getOrderedCandidatesForIgnition(region)
            if (candidates.isEmpty()) {
                failIgnition("该地区暂无可用前置节点，请先刷新节点池或长按卡片添加节点")
                return@launch
            }

            // Ensure global proxy & Wildlife are clean so TUN takes cleanly
            if (shizukuController.refreshStatus() == ShizukuStatus.READY) {
                shizukuController.clearGlobalProxy()
                if (shizukuController.isWildlifeVpnConnected()) {
                    shizukuController.forceResetWildlife(returnToApp = true) { msg ->
                        appendLog(LogLevel.INFO, msg)
                    }
                }
            }

            val activeBootstrap = repository.parseBootstrapNode(_uiState.value.settings)
            val chosen = pickVerifiedNode(candidates, activeBootstrap) ?: run {
                failIgnition("[${region.cnName}] 候选节点握手超时，请刷新节点池重试")
                return@launch
            }
            val chosenHopBootstrap = resolveHopBootstrap(chosen, activeBootstrap)

            val intent = Intent(appContext, PreHopVpnService::class.java).apply {
                action = PreHopVpnService.ACTION_START
                putExtra(PreHopVpnService.EXTRA_NODE_URI, chosen.rawUri)
                if (chosenHopBootstrap != null) {
                    putExtra(PreHopVpnService.EXTRA_BOOTSTRAP_URI, chosenHopBootstrap.rawUri)
                }
                putExtra(PreHopVpnService.EXTRA_REGION_CODE, region.code)
            }
            ContextCompat.startForegroundService(appContext, intent)
            delay(1400)

            val rawExitInfo = repository.fetchExitIpInfo(useLocalPreHopProxy = true).getOrNull()
                ?: ExitIpInfo(
                    ip = if (chosen.sourceTag == "bootstrap") "加密专线" else chosen.host,
                    countryCode = region.code,
                    city = region.enName,
                    org = "Direct Pre-Hop Tunnel",
                    latencyMs = chosen.latencyMs.coerceAtLeast(1L)
                )
            val exitInfo = if (chosen.sourceTag == "bootstrap") {
                rawExitInfo.copy(ip = "内置加密专线")
            } else rawExitInfo

            _uiState.update {
                it.copy(
                    stage = ConnectionStage.DIRECT_CONNECTED,
                    activeRegion = region,
                    ignitingRegion = null,
                    exitIpInfo = exitInfo
                )
            }
            appendLog(
                LogLevel.OK,
                "纯前置直连已接管: ${exitInfo.countryCode} · ${exitInfo.city} (${exitInfo.ip}, ${exitInfo.latencyMs}ms)"
            )
        }
    }

    /**
     * Region-aware ignition (verified on Pixel 11 Pro XL / Android 17 API 37).
     *
     * Wildlife provisioning is `CONNECT phosphor-pa.googleapis.com:443` via okhttp/5.5.0 and
     * DOES honour Settings.Global.HTTP_PROXY (captured with a local listener; with no live
     * proxy it fails ERR_PROXY_CONNECTION_FAILED / errorState 3). The POP (vpnMetro, e.g. SIN2)
     * is chosen from the egress IP of that request, which is why a same-region pre-hop is required.
     *
     * If the current physical egress already matches the target region (home side-router), ignite
     * natively with zero proxy. Otherwise start the local Xray HTTP pre-hop, inject the global
     * proxy, then ignite: provisioning exits through the target region and Google hands down that
     * region IKEv2 profile. Clean up only after takeover is validated.
     */
    /**
     * Identifies commercial cloud / shared VPN ASNs whose overseas IP blocks are frequently
     * mapped to CN/HK or rejected with errorState=4 ("您当前所在的地点不支持 Google VPN")
     * by Google's GeoIP database (e.g. Alibaba Cloud JP AS45102, Tencent, Huawei, Datacamp).
     */
    private fun isGoogleGeoRiskyOrg(org: String): Boolean {
        if (org.isBlank()) return false
        val riskyKeywords = listOf(
            "Alibaba", "Aliyun", "AS45102",
            "Tencent", "AS132203",
            "Huawei", "AS136907",
            "UCloud", "AS135377",
            "Datacamp", "AS212238"
        )
        return riskyKeywords.any { org.contains(it, ignoreCase = true) }
    }

    /**
     * Lightweight read-only check for Google VPN posting its "VPN 不可用 / 不支持 Google VPN"
     * error notification during handshake, enabling fast node rotation instead of waiting 15s.
     */
    private suspend fun isWildlifeGeoRejected(): Boolean {
        val out = shizukuController.exec(
            "dumpsys notification --noredact 2>/dev/null | grep -E 'pkg=com.google.android.apps.privacy.wildlife|android.title=|android.text=' | grep -A 3 'pkg=com.google.android.apps.privacy.wildlife' | grep -E '不支持 Google VPN|VPN 不可用|isn.t available|not available' || true"
        ).getOrNull().orEmpty()
        return out.isNotBlank()
    }

    /** True only while the platform IKEv2 (ipsec*) tunnel actually owns the default network. */
    private suspend fun gvTunnelAlive(): Boolean =
        hasActiveSystemVpn() ||
            shizukuController.exec("ip -4 addr show 2>/dev/null | grep -E 'ipsec[0-9]+' || true")
                .getOrNull().orEmpty().contains("ipsec")

    /**
     * Region switch while Google VPN is still connected: tear the old POP down and WAIT for
     * confirmation before re-igniting. Wildlife provisions only once per session, and the old
     * IKEv2 profile keeps owning the VpnService slot / default network, so igniting another
     * region without this step either fails or silently stays on the previous region's POP.
     */
    private suspend fun tearDownExistingGvSession(target: RegionCode): Boolean {
        val st = _uiState.value
        val previous = st.activeRegion
        val hadSession = st.stage == ConnectionStage.GV_CONNECTED ||
            previous != null ||
            gvTunnelAlive() ||
            shizukuController.isWildlifeVpnConnected()
        if (!hadSession) return true

        val label = previous?.let { "${it.cnName} ${it.code}" } ?: "上一地区"
        appendLog(
            LogLevel.INFO,
            "检测到已有 Google VPN 会话 [$label]，切换至 [${target.cnName} ${target.code}] 前先关闭旧隧道..."
        )
        _uiState.update {
            it.copy(stage = ConnectionStage.DISCONNECTING_GV, ignitingRegion = target)
        }

        for (attempt in 1..2) {
            shizukuController.forceResetWildlife(returnToApp = true) { msg ->
                appendLog(LogLevel.INFO, msg)
            }
            // Confirm the ipsec* interface is gone AND the VPN transport is released.
            for (tick in 1..24) {          // 24 * 350ms = 8.4s per attempt
                delay(350)
                if (!gvTunnelAlive()) {
                    appendLog(LogLevel.OK, "旧 Google VPN 隧道已关闭，默认网络已回收")
                    _uiState.update {
                        it.copy(
                            stage = ConnectionStage.PROBING_PREHOP,
                            activeRegion = null,
                            exitIpInfo = null,
                            ignitingRegion = target
                        )
                    }
                    // Let the physical network re-validate before probing the egress IP.
                    for (i in 1..10) {
                        if (repository.fetchExitIpInfo(useLocalPreHopProxy = false).getOrNull() != null) break
                        delay(300)
                    }
                    appendLog(LogLevel.INFO, "开始 [${target.cnName} ${target.code}] 重新点火序列")
                    return true
                }
            }
            appendLog(LogLevel.WARN, "第 $attempt 次关闭尚未确认断开，重试关闭旧隧道...")
        }
        appendLog(LogLevel.ERR, "旧 Google VPN 隧道未能在 17 秒内断开，已中止本次点火，请先点『强力重置 GV』")
        return false
    }

    private fun startGoogleVpnIgnition(region: RegionCode) {
        refreshJob?.cancel()
        _uiState.update { st ->
            st.copy(
                isRefreshingPool = false,
                regionCards = st.regionCards.mapValues { (_, c) -> c.copy(isRefreshing = false) }
            )
        }
        ignitionJob?.cancel()
        ignitionJob = viewModelScope.launch {
            val shizukuSt = shizukuController.refreshStatus()
            if (shizukuSt != ShizukuStatus.READY) {
                if (shizukuSt == ShizukuStatus.UNAUTHORIZED) shizukuController.requestPermissionIfNeeded()
                val permName = if (BuildConfig.IS_ROOT_EDITION) "Root (su)" else "Shizuku"
                failIgnition("需要 $permName 权限以唤醒 Google VPN（当前: ${shizukuSt.label}）")
                return@launch
            }
            if (!shizukuController.isWildlifeInstalled()) {
                failIgnition("未检测到 Pixel 系统内置 VPN by Google (com.google.android.apps.privacy.wildlife)")
                return@launch
            }

            _uiState.update { it.copy(stage = ConnectionStage.PROBING_PREHOP, ignitingRegion = region) }
            appendLog(LogLevel.INFO, "=== 启动 [${region.cnName} ${region.code}] Google VPN 点火序列 ===")

            // 1. Release any local Direct PreHopVpnService slot & stale proxy state.
            if (PreHopVpnService.isRunning.value) {
                appContext.startService(Intent(appContext, PreHopVpnService::class.java).apply {
                    action = PreHopVpnService.ACTION_STOP
                })
                delay(700)
            }
            XrayEngine.stopBootstrapProxy()
            XrayEngine.stop()
            shizukuController.clearGlobalProxy()

            // 2. If GV is currently connected, SILENTLY close it first via QS Tile (< 1s, zero jump)
            //    so pre-hop node probing runs directly over physical Wi-Fi/5G without double-tunnel
            //    latency inflation (e.g. Wi-Fi -> US GV -> JP proxy turning 780ms into 7200ms!).
            if (!tearDownExistingGvSession(region)) {
                failIgnition("旧 Google VPN 隧道未断开，无法切换地区；请先点『强力重置 GV』后重试")
                return@launch
            }

            // 3. Check physical egress now that the old tunnel is closed.
            val sideExit = runCatching {
                repository.fetchExitIpInfo(useLocalPreHopProxy = false).getOrNull()
            }.getOrNull()
            val nativePath = sideExit?.countryCode == region.code
            appendLog(
                LogLevel.INFO,
                if (nativePath) "当前物理出口 ${sideExit?.countryCode} 已匹配 ${region.code}，立刻静默原生点火"
                else "当前物理出口 ${sideExit?.countryCode ?: "未知"} != ${region.code}，直连测通快速前置后立刻重启 GV"
            )

            var proxyInjected = false
            var gvConnected = false
            try {
                if (nativePath) {
                    _uiState.update { it.copy(stage = ConnectionStage.WAKING_GV) }
                    val igniteRes = shizukuController.igniteWildlifeFreshSession(
                        onLog = { msg -> appendLog(LogLevel.INFO, msg) }
                    )
                    if (igniteRes.isFailure) {
                        throw igniteRes.exceptionOrNull() ?: IllegalStateException("唤醒 Google VPN 失败")
                    }
                    appendLog(LogLevel.INFO, "等待 Google VPN 完成地区鉴权与 IKEv2/IPsec 建链（15s 超时）...")
                    for (tick in 1..20) {
                        delay(750)
                        if (gvTunnelAlive() || shizukuController.isWildlifeVpnConnected() || hasValidatedSystemVpn()) {
                            gvConnected = true
                            break
                        }
                    }
                } else {
                    val candidates = getOrderedCandidatesForIgnition(region)
                    if (candidates.isEmpty()) {
                        failIgnition("[${region.cnName}] 暂无该地区前置节点，请刷新节点池或长按添加私有节点")
                        return@launch
                    }
                    val activeBootstrap = repository.parseBootstrapNode(_uiState.value.settings)
                    val gvIneligibleCountries = setOf("CN", "HK", "MO", "RU", "BY", "IR", "KP", "CU", "SY")
                    val tries = candidates.take(9)
                    var triedIdx = 0
                    var gvAttempt = 0
                    val maxGvAttempts = 3

                    while (gvAttempt < maxGvAttempts && triedIdx < tries.size && !gvConnected) {
                        var chosenNode: ProxyNode? = null
                        var preHopExit: ExitIpInfo? = null
                        while (triedIdx < tries.size) {
                            val candidate = tries[triedIdx]
                            triedIdx++
                            val isHiddenBoot = candidate.sourceTag == "bootstrap"
                            val hopBootstrap = resolveHopBootstrap(candidate, activeBootstrap)
                            val protoTag = when {
                                isHiddenBoot -> "⚡内置加密"
                                hopBootstrap != null -> "⚡引导→${candidate.protocol.label}"
                                else -> candidate.protocol.label
                            }
                            val displayName = if (isHiddenBoot) "内置高速引导节点" else candidate.name
                            appendLog(LogLevel.INFO, "拉起本地前置通道 ($triedIdx/${tries.size}) [$protoTag]: $displayName")
                            if (XrayEngine.startLocalProxy(candidate, bootstrapNode = hopBootstrap).isFailure) {
                                appendLog(LogLevel.WARN, "节点启动失败，跳过")
                                continue
                            }
                            delay(250)
                            val probeExit = repository.fetchExitIpInfo(useLocalPreHopProxy = true).getOrNull()
                            val cc = probeExit?.countryCode.orEmpty()
                            when {
                                probeExit == null -> {
                                    appendLog(LogLevel.WARN, "节点 HTTPS 测通超时，切换下一候选...")
                                    XrayEngine.stop()
                                }
                                cc in gvIneligibleCountries -> {
                                    appendLog(LogLevel.WARN, "拦截不支持 GV 的归属地 (实测 $cc)，自动切换...")
                                    XrayEngine.stop()
                                }
                                cc != region.code && !candidate.isPrivate -> {
                                    appendLog(LogLevel.WARN, "严格拦截跨区伪装节点 (实测 $cc != 目标 ${region.code})，自动切换下一节点...")
                                    XrayEngine.stop()
                                }
                                isGoogleGeoRiskyOrg(probeExit.org) && !candidate.isPrivate && triedIdx < tries.size -> {
                                    appendLog(LogLevel.WARN, "跳过 Google 易判不可用的云商/共享 IP (${probeExit.ip} · ${probeExit.org})，切换下一纯净出口...")
                                    XrayEngine.stop()
                                }
                                probeExit.latencyMs > 4500L && triedIdx < tries.size -> {
                                    appendLog(LogLevel.WARN, "节点延迟过高 (${probeExit.latencyMs}ms)，优先寻找更快 ${region.code} 出口...")
                                    XrayEngine.stop()
                                }
                                !repository.verifyGoogleTlsViaLocalProxy() -> {
                                    val hostLabel = if (isHiddenBoot) "内置引导通道" else candidate.host
                                    appendLog(LogLevel.WARN, "拦截异常代理 ($hostLabel): phosphor-pa TLS 校验失败，切换下一节点...")
                                    XrayEngine.stop()
                                }
                                else -> {
                                    chosenNode = candidate
                                    preHopExit = probeExit
                                    break
                                }
                            }
                        }

                        if (chosenNode == null || preHopExit == null) {
                            XrayEngine.stop()
                            break
                        }

                        gvAttempt++
                        val chosenLabel = if (chosenNode.sourceTag == "bootstrap") "内置高速引导节点" else chosenNode.name
                        val ipLabel = if (chosenNode.sourceTag == "bootstrap") "加密专线" else preHopExit.ip
                        appendLog(
                            LogLevel.OK,
                            "前置通道已就绪 (第 $gvAttempt/$maxGvAttempts 次点火): $chosenLabel (${preHopExit.countryCode} · $ipLabel, ${preHopExit.latencyMs}ms)"
                        )

                        val proxyRes = shizukuController.applyGlobalProxyWithWatchdog(XrayConfigBuilder.LOCAL_HTTP_PORT)
                        if (proxyRes.isFailure) throw IllegalStateException("全局代理配置失败: ${proxyRes.exceptionOrNull()?.message}")
                        proxyInjected = true
                        appendLog(LogLevel.INFO, "已注入系统全局代理，立刻静默唤醒 Google VPN...")

                        _uiState.update { it.copy(stage = ConnectionStage.WAKING_GV) }
                        val geoRejectedBefore = isWildlifeGeoRejected()
                        val igniteRes = shizukuController.igniteWildlifeFreshSession(
                            onLog = { msg -> appendLog(LogLevel.INFO, msg) }
                        )
                        if (igniteRes.isFailure) {
                            appendLog(LogLevel.WARN, "本次唤醒失败: ${igniteRes.exceptionOrNull()?.message}")
                        } else {
                            appendLog(LogLevel.INFO, "等待 Google VPN 完成地区鉴权与 IKEv2/IPsec 建链（15s 超时）...")
                            // 15s per node: fast-fail if Wildlife immediately rejects the IP (errorState=4),
                            // otherwise rotate immediately after 15s.
                            for (tick in 1..20) {
                                delay(750)
                                if (gvTunnelAlive() || shizukuController.isWildlifeVpnConnected() || hasValidatedSystemVpn()) {
                                    gvConnected = true
                                    break
                                }
                                if ((tick == 6 || tick == 12) && !geoRejectedBefore && isWildlifeGeoRejected()) {
                                    appendLog(LogLevel.WARN, "检测到 Google VPN 拒收当前节点 IP (当前地点不支持)，提前中止等待并立即轮换下一纯净节点...")
                                    break
                                }
                                if (tick == 10) appendLog(LogLevel.INFO, "仍在等待 GV 接管... (7.5s / 15s)")
                            }
                        }

                        if (!gvConnected) {
                            shizukuController.clearGlobalProxy()
                            proxyInjected = false
                            XrayEngine.stop()
                            if (gvAttempt < maxGvAttempts && triedIdx < tries.size) {
                                appendLog(LogLevel.WARN, "15s 内未建链，立刻重新前置测通并轮换下一个 ${region.code} 节点 ($gvAttempt/$maxGvAttempts)...")
                                _uiState.update { it.copy(stage = ConnectionStage.PROBING_PREHOP) }
                            }
                        }
                    }
                }

                // 5. Clean up proxy & pre-hop only after takeover; keep Wildlife foreground until then.
                appendLog(LogLevel.INFO, "清理全局代理与本地前置通道...")
                if (proxyInjected) shizukuController.clearGlobalProxy()
                delay(300)
                XrayEngine.stop()
                if (_uiState.value.settings.autoReturnToApp) shizukuController.bringAppToFront()

                if (!gvConnected) {
                    failIgnition("Google VPN 轮换多节点后仍未接管：当前公开节点拥堵或被限流，请刷新节点池重试")
                    return@launch
                }

                // 6. Verify the real exit IP over the native Google VPN IPsec tunnel.
                for (i in 1..24) {
                    if (hasValidatedSystemVpn()) break
                    delay(500)
                }
                delay(600)
                var gvExit: com.gvigniter.app.model.ExitIpInfo? = null
                for (i in 1..3) {
                    gvExit = repository.fetchExitIpInfo(useLocalPreHopProxy = false).getOrNull()
                    if (gvExit != null && gvExit.countryCode != "CN") break
                    delay(1200)
                }
                val exitInfo = gvExit
                if (exitInfo == null || exitInfo.countryCode == "CN") {
                    failIgnition("Google VPN 出口校验异常 (${gvExit?.countryCode ?: "无响应"})，请强力重置后重试")
                    return@launch
                }

                _uiState.update {
                    it.copy(
                        stage = ConnectionStage.GV_CONNECTED,
                        activeRegion = region,
                        ignitingRegion = null,
                        exitIpInfo = exitInfo
                    )
                }
                appendLog(LogLevel.OK, "Google VPN 接管成功！真实出口: ${exitInfo.countryCode} · ${exitInfo.city} (${exitInfo.ip}, ${exitInfo.latencyMs}ms)")
                if (exitInfo.countryCode != region.code) {
                    appendLog(LogLevel.WARN, "GV 实际出口为 ${exitInfo.countryCode}，与所选 ${region.code} 不符：该地区前置节点可能未真正落地，或 Google 账号策略限制了该 POP")
                }
            } catch (e: Throwable) {
                if (proxyInjected) shizukuController.clearGlobalProxy()
                XrayEngine.stop()
                failIgnition("点火中止: ${e.message}")
            }
        }
    }

    fun forceResetGoogleVpn() {
        ignitionJob?.cancel()
        ignitionJob = viewModelScope.launch {
            appendLog(LogLevel.WARN, "执行强力重置: 停止前置引擎 + 清除全局代理 + 关闭 Google VPN...")
            if (PreHopVpnService.isRunning.value) {
                appContext.startService(Intent(appContext, PreHopVpnService::class.java).apply {
                    action = PreHopVpnService.ACTION_STOP
                })
            }
            XrayEngine.stop()

            if (shizukuController.refreshStatus() == ShizukuStatus.READY) {
                shizukuController.forceResetWildlife(
                    returnToApp = _uiState.value.settings.autoReturnToApp,
                    onLog = { msg -> appendLog(LogLevel.INFO, msg) }
                )
                for (tick in 1..16) {
                    if (!gvTunnelAlive()) break
                    delay(350)
                }
                if (gvTunnelAlive()) {
                    appendLog(LogLevel.WARN, "旧隧道仍未断开，建议再次重置后重试点火")
                }
            }

            _uiState.update {
                it.copy(
                    stage = ConnectionStage.IDLE,
                    activeRegion = null,
                    ignitingRegion = null,
                    exitIpInfo = null
                )
            }
            appendLog(LogLevel.OK, "Google VPN 与全局代理已彻底重置归零")
        }
    }

    private suspend fun getOrderedCandidatesForIgnition(region: RegionCode): List<ProxyNode> {
        var card = _uiState.value.regionCards[region] ?: return emptyList()
        val bootFallback = buildBootstrapFallbackNode(_uiState.value.settings)
        val mergedInitial = mergeBootstrapFallback(region, card.candidates, bootFallback)
        if (mergedInitial != card.candidates) {
            card = card.copy(candidates = mergedInitial)
            _uiState.update { st ->
                st.copy(regionCards = st.regionCards + (region to card))
            }
        }
        if (card.candidates.none { it.isAlive } && card.candidates.isNotEmpty()) {
            appendLog(LogLevel.INFO, "正在即时测速 [${region.cnName}] 候选节点...")
            val boot = repository.parseBootstrapNode(_uiState.value.settings)
            val activeBoot = if (boot != null) XrayEngine.startBootstrapProxy(boot).getOrNull() else null
            val probed = try {
                repository.probeRegionCandidates(card.candidates, Semaphore(8), bootstrapNode = activeBoot)
            } finally {
                XrayEngine.stopBootstrapProxy()
            }
            val finalProbed = mergeBootstrapFallback(region, probed, bootFallback)
            _uiState.update { st ->
                st.copy(regionCards = st.regionCards + (region to card.copy(candidates = finalProbed)))
            }
            card = _uiState.value.regionCards[region] ?: card
        }
        val selectedId = card.selectedNodeId
        val alive = card.candidates.filter { it.isAlive }.sortedBy { n ->
            val penalty = when (n.protocol) {
                com.gvigniter.app.model.NodeProtocol.HYSTERIA2 -> 0L
                com.gvigniter.app.model.NodeProtocol.VMESS -> 20L
                com.gvigniter.app.model.NodeProtocol.TROJAN -> 50L
                com.gvigniter.app.model.NodeProtocol.VLESS -> 70L
                else -> 400L
            }
            val hopPenalty = if (n.viaBootstrap) 140L else 0L
            n.latencyMs + penalty + hopPenalty
        }
        val selected = card.candidates.firstOrNull { it.id == selectedId }
        return buildList {
            if (selected != null) add(selected)
            addAll(alive.filter { it.id != selectedId })
            if (isEmpty()) addAll(card.candidates.take(3))
        }
    }

    private suspend fun pickVerifiedNode(candidates: List<ProxyNode>, bootstrapNode: ProxyNode? = null): ProxyNode? {
        for (node in candidates.take(4)) {
            if (node.isAlive) return node
            val hop = resolveHopBootstrap(node, bootstrapNode)
            val (prepared, ms) = XrayEngine.measureNodeWithPrepared(node, 4500L, bootstrapNode = hop)
            if (ms > 0) return prepared.copy(latencyMs = ms, bootstrapUri = node.bootstrapUri)
        }
        return candidates.firstOrNull()
    }

    private fun hasActiveSystemVpn(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val active = cm.activeNetwork ?: return false
        return cm.getNetworkCapabilities(active)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
    }

    private fun hasValidatedSystemVpn(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    fun toggleDirectOnlyMode(region: RegionCode, enabled: Boolean) {
        repository.setDirectOnlyMode(region, enabled)
        _uiState.update { st ->
            val card = st.regionCards[region] ?: return@update st
            st.copy(regionCards = st.regionCards + (region to card.copy(directOnlyMode = enabled)))
        }
        val modeText = if (enabled) "仅前置直连（不跳 GV）" else "点火跳转 Google VPN"
        appendLog(LogLevel.INFO, "[${region.cnName}] 模式已切换为: $modeText")
    }

    fun selectCandidateNode(region: RegionCode, nodeId: String?) {
        repository.setSelectedNodeId(region, nodeId)
        _uiState.update { st ->
            val card = st.regionCards[region] ?: return@update st
            st.copy(regionCards = st.regionCards + (region to card.copy(selectedNodeId = nodeId)))
        }
    }

    fun addPrivateNodeToRegion(region: RegionCode, rawInput: String): Boolean {
        val added = repository.addPrivateNode(region, rawInput) ?: run {
            appendLog(LogLevel.ERR, "节点格式无效或属于受过滤的内网/SS 地址")
            return false
        }
        viewModelScope.launch {
            val (prepared, ms) = XrayEngine.measureNodeWithPrepared(added, 5500L)
            val tested = prepared.copy(latencyMs = ms)
            _uiState.update { st ->
                val card = st.regionCards[region] ?: RegionCardState(region)
                val updated = listOf(tested) + card.candidates.filterNot { it.id == tested.id || it.rawUri == added.rawUri }
                st.copy(
                    regionCards = st.regionCards + (region to card.copy(
                        candidates = updated,
                        selectedNodeId = tested.id
                    ))
                )
            }
            repository.setSelectedNodeId(region, tested.id)
            if (ms > 0) {
                appendLog(LogLevel.OK, "已添加并测通 [${region.cnName}] 私有 ${tested.protocol.label} 节点: ${tested.name} (${ms}ms)")
            } else {
                appendLog(LogLevel.WARN, "已保存 [${region.cnName}] 私有 ${tested.protocol.label} 节点: ${tested.name}（当前测速未响应）")
            }
        }
        return true
    }

    fun deletePrivateNode(region: RegionCode, rawUri: String) {
        repository.removePrivateNode(region, rawUri)
        _uiState.update { st ->
            val card = st.regionCards[region] ?: return@update st
            st.copy(
                regionCards = st.regionCards + (region to card.copy(
                    candidates = card.candidates.filterNot { it.isPrivate && it.rawUri == rawUri }
                ))
            )
        }
        appendLog(LogLevel.INFO, "已移除 [${region.cnName}] 私有节点")
    }

    fun updateSettings(newSettings: AppSettings) {
        val old = _uiState.value.settings
        repository.saveSettings(newSettings)
        val newBootFallback = buildBootstrapFallbackNode(newSettings)
        _uiState.update { st ->
            val updatedCards = st.regionCards.mapValues { (region, card) ->
                val cleaned = card.candidates.filterNot { it.sourceTag == "bootstrap" }
                card.copy(candidates = mergeBootstrapFallback(region, cleaned, newBootFallback))
            }
            st.copy(settings = newSettings, regionCards = updatedCards)
        }
        if (old.bootstrapNodeUri != newSettings.bootstrapNodeUri ||
            old.bootstrapEnabled != newSettings.bootstrapEnabled ||
            old.workerDomain != newSettings.workerDomain ||
            old.customSubUrl != newSettings.customSubUrl
        ) {
            appendLog(LogLevel.INFO, "引导前置 / 节点源配置已更新，正在重新同步节点池...")
            refreshNodePool()
        }
    }

    fun updateThemePreset(preset: ThemePreset) {
        val updated = _uiState.value.settings.copy(themePreset = preset)
        repository.saveSettings(updated)
        _uiState.update { it.copy(settings = updated) }
    }

    fun checkForUpdates(silent: Boolean = false) {
        if (_uiState.value.isCheckingUpdate) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isCheckingUpdate = true,
                    updateCheckMessage = if (silent) it.updateCheckMessage else "正在检查 GitHub 最新版本..."
                )
            }
            val result = repository.checkAppUpdate(
                currentVersionName = BuildConfig.VERSION_NAME,
                isRootEdition = BuildConfig.IS_ROOT_EDITION
            )
            result.onSuccess { info ->
                val msg = if (info.isUpdateAvailable) {
                    "发现新版本 v${info.latestVersion}"
                } else {
                    "当前已是最新版本 (v${info.latestVersion})"
                }
                _uiState.update {
                    it.copy(
                        isCheckingUpdate = false,
                        updateInfo = info,
                        updateCheckMessage = msg
                    )
                }
                if (info.isUpdateAvailable) {
                    appendLog(LogLevel.OK, "发现新版本 v${info.latestVersion}，可在右上角设置中一键下载更新")
                } else if (!silent) {
                    appendLog(LogLevel.INFO, "检查更新完成：当前已是最新版本 v${BuildConfig.VERSION_NAME}")
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isCheckingUpdate = false,
                        updateCheckMessage = if (silent) it.updateCheckMessage else (err.message ?: "检查更新失败")
                    )
                }
                if (!silent) {
                    appendLog(LogLevel.WARN, "检查更新失败: ${err.message}")
                }
            }
        }
    }

    fun clearLogs() {
        _uiState.update { it.copy(logs = emptyList()) }
    }

    private fun failIgnition(reason: String) {
        appendLog(LogLevel.ERR, reason)
        _uiState.update {
            it.copy(
                stage = ConnectionStage.ERROR,
                ignitingRegion = null
            )
        }
    }

    fun appendLog(level: LogLevel, message: String) {
        val entry = LogEntry(
            id = logIdGen.getAndIncrement(),
            timestamp = timeFormat.format(Date()),
            level = level,
            message = message
        )
        _uiState.update { state ->
            state.copy(logs = (state.logs + entry).takeLast(180))
        }
    }

    override fun onCleared() {
        runCatching {
            vpnNetworkCallback?.let { cb ->
                val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
                cm.unregisterNetworkCallback(cb)
            }
        }
        vpnNetworkCallback = null
        shizukuController.unregisterListeners()
        super.onCleared()
    }
}
