package com.gvigniter.app.model

import androidx.annotation.Keep

enum class RegionCode(
    val code: String,
    val cnName: String,
    val enName: String,
    val defaultDirectOnly: Boolean = false
) {
    JP("JP", "日本", "TOKYO"),
    TW("TW", "台湾", "TAIPEI"),
    SG("SG", "新加坡", "SINGAPORE"),
    US("US", "美国", "LOS ANGELES"),
    IN("IN", "印度", "MUMBAI", defaultDirectOnly = false),
    TR("TR", "土耳其", "ISTANBUL", defaultDirectOnly = false);

    companion object {
        fun fromCode(code: String): RegionCode? =
            entries.firstOrNull { it.code.equals(code.trim(), ignoreCase = true) }
    }
}

enum class NodeProtocol(val label: String) {
    HYSTERIA2("HY2"),
    VLESS("VLESS"),
    TROJAN("TROJAN"),
    VMESS("VMESS"),
    SOCKS5("SOCKS5"),
    HTTP("HTTP")
}

@Keep
data class ProxyNode(
    val id: String,
    val region: RegionCode,
    val name: String,
    val protocol: NodeProtocol,
    val host: String,
    val port: Int,
    val uuidOrUser: String = "",
    val password: String = "",
    val sni: String = "",
    val wsHost: String = "",
    val wsPath: String = "/",
    val transport: String = "tcp", // tcp, ws, grpc, hysteria
    val tls: Boolean = false,
    val reality: Boolean = false,
    val publicKey: String = "",
    val shortId: String = "",
    val spiderX: String = "",
    val flow: String = "",
    val fingerprint: String = "chrome",
    val obfs: String = "",
    val obfsPassword: String = "",
    val pinnedCertSha256: String = "",
    val allowInsecure: Boolean = false,
    val rawUri: String = "",
    val isPrivate: Boolean = false,
    val viaBootstrap: Boolean = false,
    val bootstrapUri: String = "",
    val sourceTag: String = "cloud",
    val latencyMs: Long = -1L
) {
    val isAlive: Boolean get() = latencyMs in 1..8500

    val signalBars: Int
        get() = when {
            latencyMs <= 0 -> 0
            latencyMs < 260 -> 3
            latencyMs < 650 -> 2
            else -> 1
        }
}

enum class ConnectionStage(val stepIndex: Int, val title: String, val subtitle: String) {
    IDLE(0, "待机就绪", "选择任意地区卡片一键点火 Google VPN"),
    PROBING_PREHOP(1, "前置测通中", "正在拉起本地安全代理并校验地区出口"),
    DISCONNECTING_GV(1, "断开旧隧道", "正在关闭上一地区 Google VPN 并回收默认网络"),
    WAKING_GV(2, "唤醒 Google VPN", "正在经前置通道完成地区鉴权握手"),
    GV_CONNECTED(3, "Google VPN 已接管", "前置通道已自动清理 · 原生 IPsec 隧道运行中"),
    DIRECT_CONNECTED(3, "纯前置直连运行中", "已启用系统级 TUN 隧道直连（不跳 GV）"),
    ERROR(0, "点火异常", "请展开底部终端日志查看详细诊断信息")
}

enum class ThemePreset(val title: String, val subtitle: String) {
    OBSIDIAN_TITANIUM("曜石钛蓝（深色）", "极深曜石画布 · 冰川青与电光蓝微光"),
    PORCELAIN_FROST("凝霜白瓷（浅色）", "柔和白瓷玻璃画布 · 钴蓝高定明净质感"),
    NOIR_GOLD("黑金奢华（深色）", "午夜玄黑画布 · 香槟流金高定金属质感"),
    MATERIAL_YOU("Pixel 动态取色", "随系统浅色/深色与壁纸动态取色引擎自动切换")
}

enum class LogLevel(val badge: String) {
    INFO("INFO"),
    OK("OK"),
    WARN("WARN"),
    ERR("ERR")
}

data class LogEntry(
    val id: Long,
    val timestamp: String,
    val level: LogLevel,
    val message: String
)

data class ExitIpInfo(
    val ip: String,
    val countryCode: String,
    val city: String,
    val org: String,
    val latencyMs: Long
)

data class RegionCardState(
    val region: RegionCode,
    val candidates: List<ProxyNode> = emptyList(),
    val selectedNodeId: String? = null,
    val directOnlyMode: Boolean = false,
    val isRefreshing: Boolean = false
) {
    val activeNode: ProxyNode?
        get() = candidates.firstOrNull { it.id == selectedNodeId && it.isAlive }
            ?: candidates.filter { it.isAlive }.minByOrNull { it.latencyMs }
            ?: candidates.firstOrNull { it.id == selectedNodeId }
            ?: candidates.firstOrNull()

    val aliveCount: Int
        get() = candidates.count { it.isAlive }

    val bestLatencyMs: Long
        get() = activeNode?.latencyMs ?: -1L
}

data class AppSettings(
    val themePreset: ThemePreset = ThemePreset.OBSIDIAN_TITANIUM,
    val bootstrapNodeUri: String = "",
    val bootstrapEnabled: Boolean = true,
    val workerDomain: String = "",
    val workerUuid: String = "9f8b7c6d-5e4a-4f3b-8c2d-1a0e9b8c7d6e",
    val customSubUrl: String = "",
    val autoReturnToApp: Boolean = true
)

data class AppUpdateInfo(
    val latestVersion: String,
    val releaseTitle: String,
    val releaseNotes: String,
    val downloadUrl: String,
    val mirrorDownloadUrl: String,
    val releasePageUrl: String,
    val isUpdateAvailable: Boolean
)
