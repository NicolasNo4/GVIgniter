package com.gvigniter.app.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.telephony.TelephonyManager
import android.util.Base64
import com.gvigniter.app.BuildConfig
import com.gvigniter.app.core.XrayConfigBuilder
import com.gvigniter.app.core.XrayEngine
import com.gvigniter.app.model.AppSettings
import com.gvigniter.app.model.AppUpdateInfo
import com.gvigniter.app.model.ExitIpInfo
import com.gvigniter.app.model.NodeProtocol
import com.gvigniter.app.model.ProxyNode
import com.gvigniter.app.model.RegionCode
import com.gvigniter.app.model.ThemePreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class NodeRepository(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = context.getSharedPreferences("gv_igniter_prefs_v3", Context.MODE_PRIVATE)

    @Volatile
    private var preferredCdnHost: String? = null

    private val directHttpClient = OkHttpClient.Builder()
        .connectTimeout(4500, TimeUnit.MILLISECONDS)
        .readTimeout(9000, TimeUnit.MILLISECONDS)
        .proxy(Proxy.NO_PROXY)
        .dns(Ipv4FirstDns)
        .build()

    private val bootstrapHttpClient = OkHttpClient.Builder()
        .connectTimeout(5000, TimeUnit.MILLISECONDS)
        .readTimeout(10000, TimeUnit.MILLISECONDS)
        .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", XrayConfigBuilder.BOOTSTRAP_HTTP_PORT)))
        .build()

    enum class CarrierProfile(
        val displayName: String,
        val tcpTimeoutMs: Int,
        val quicTimeoutMs: Long,
        val xrayTimeoutMs: Long,
        val hy2PoolCap: Int,
        val vlessPoolCap: Int,
        val wave1Hy2: Int,
        val wave1Vless: Int,
        val wave2Rescue: Int,
        val cdnOrder: List<String>
    ) {
        CHINA_MOBILE(
            displayName = "中国移动 5G/4G（HY2+REALITY 深挖模式）",
            tcpTimeoutMs = 2300,
            quicTimeoutMs = 2500L,
            xrayTimeoutMs = 8200L,
            hy2PoolCap = 48,
            vlessPoolCap = 96,
            wave1Hy2 = 14,
            wave1Vless = 16,
            wave2Rescue = 28,
            cdnOrder = listOf(
                "https://testingcf.jsdelivr.net/gh",
                "https://gcore.jsdelivr.net/gh",
                "https://fastly.jsdelivr.net/gh",
                "https://cdn.jsdelivr.net/gh",
                "https://cdn.jsdmirror.com/gh"
            )
        ),
        CHINA_UNICOM(
            displayName = "中国联通 5G/4G（AS4837 HY2+REALITY 调优）",
            tcpTimeoutMs = 2100,
            quicTimeoutMs = 2400L,
            xrayTimeoutMs = 7800L,
            hy2PoolCap = 48,
            vlessPoolCap = 90,
            wave1Hy2 = 14,
            wave1Vless = 16,
            wave2Rescue = 28,
            cdnOrder = listOf(
                "https://fastly.jsdelivr.net/gh",
                "https://testingcf.jsdelivr.net/gh",
                "https://gcore.jsdelivr.net/gh",
                "https://cdn.jsdelivr.net/gh",
                "https://cdn.jsdmirror.com/gh"
            )
        ),
        CHINA_TELECOM(
            displayName = "中国电信 5G/4G（163 抗阻断自举模式）",
            tcpTimeoutMs = 2600,
            quicTimeoutMs = 2800L,
            xrayTimeoutMs = 9000L,
            hy2PoolCap = 48,
            vlessPoolCap = 96,
            wave1Hy2 = 14,
            wave1Vless = 16,
            wave2Rescue = 30,
            cdnOrder = listOf(
                "https://testingcf.jsdelivr.net/gh",
                "https://gcore.jsdelivr.net/gh",
                "https://fastly.jsdelivr.net/gh",
                "https://cdn.jsdelivr.net/gh",
                "https://cdn.jsdmirror.com/gh"
            )
        ),
        CELLULAR_OTHER(
            displayName = "移动数据 5G/4G（HY2+REALITY 优先模式）",
            tcpTimeoutMs = 2300,
            quicTimeoutMs = 2500L,
            xrayTimeoutMs = 8200L,
            hy2PoolCap = 48,
            vlessPoolCap = 90,
            wave1Hy2 = 14,
            wave1Vless = 16,
            wave2Rescue = 28,
            cdnOrder = listOf(
                "https://testingcf.jsdelivr.net/gh",
                "https://gcore.jsdelivr.net/gh",
                "https://fastly.jsdelivr.net/gh",
                "https://cdn.jsdelivr.net/gh",
                "https://cdn.jsdmirror.com/gh"
            )
        ),
        WIFI(
            displayName = "Wi-Fi 网络（HY2+VLESS 极速双波次）",
            tcpTimeoutMs = 1500,
            quicTimeoutMs = 2000L,
            xrayTimeoutMs = 5500L,
            hy2PoolCap = 48,
            vlessPoolCap = 72,
            wave1Hy2 = 12,
            wave1Vless = 14,
            wave2Rescue = 24,
            cdnOrder = listOf(
                "https://testingcf.jsdelivr.net/gh",
                "https://fastly.jsdelivr.net/gh",
                "https://gcore.jsdelivr.net/gh",
                "https://cdn.jsdelivr.net/gh",
                "https://cdn.jsdmirror.com/gh"
            )
        )
    }

    fun detectNetworkProfile(): CarrierProfile {
        if (!isCellularNetwork()) return CarrierProfile.WIFI
        val op = runCatching {
            val tm = appContext.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            tm?.networkOperator.orEmpty().trim()
        }.getOrDefault("")
        return when (op) {
            "46000", "46002", "46004", "46007", "46008" -> CarrierProfile.CHINA_MOBILE
            "46001", "46006", "46009" -> CarrierProfile.CHINA_UNICOM
            "46003", "46005", "46011" -> CarrierProfile.CHINA_TELECOM
            else -> CarrierProfile.CELLULAR_OTHER
        }
    }

    fun isCellularNetwork(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun orderedCdnHosts(): List<String> {
        val base = detectNetworkProfile().cdnOrder
        val pref = preferredCdnHost
        return if (pref != null && pref in base) {
            listOf(pref) + base.filterNot { it == pref }
        } else {
            base
        }
    }

    private fun httpGetCdnText(repoSubPath: String, useBootstrapProxy: Boolean = false): String? {
        // When the user's Bootstrap node (e.g. personal US HY2) is active on 127.0.0.1:10819,
        // pull FRESH raw.githubusercontent.com directly through it (zero 5G CDN blocks/lag)!
        if (useBootstrapProxy && XrayEngine.isBootstrapRunning()) {
            val atIdx = repoSubPath.indexOf('@')
            if (atIdx > 0) {
                val rawPath = repoSubPath.substring(0, atIdx) + "/" + repoSubPath.substring(atIdx + 1)
                val (code, body) = httpGetCodeAndText(
                    url = "https://raw.githubusercontent.com/$rawPath",
                    client = bootstrapHttpClient
                )
                if (code == 404) return null
                if (!body.isNullOrBlank() && !body.startsWith("404:") && !body.startsWith("<!DOCTYPE")) {
                    return body
                }
            }
        }

        // Fallback: Try fast jsDelivr mirrors first (fast-fail on HTTP 404), then gh-proxy.com
        for (cdn in orderedCdnHosts().take(4)) {
            val (code, body) = httpGetCodeAndText("$cdn/$repoSubPath")
            if (code == 404) return null
            if (!body.isNullOrBlank() && !body.startsWith("Couldn't find") && !body.startsWith("Package size exceeded")) {
                preferredCdnHost = cdn
                return body
            }
        }
        // Domestic 5G fallback: gh-proxy.com
        val atIdx = repoSubPath.indexOf('@')
        if (atIdx > 0) {
            val rawPath = repoSubPath.substring(0, atIdx) + "/" + repoSubPath.substring(atIdx + 1)
            val (_, body) = httpGetCodeAndText("https://gh-proxy.com/https://raw.githubusercontent.com/$rawPath")
            if (!body.isNullOrBlank() && !body.startsWith("404") && !body.startsWith("<!DOCTYPE")) return body
        }
        return null
    }

    private object Ipv4FirstDns : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val all = Dns.SYSTEM.lookup(hostname)
            return all.sortedBy { if (it is Inet4Address) 0 else 1 }
        }
    }

    companion object {
        // Multi-CDN mirrors tuned for China Unicom (AS4837) & domestic 5G/4G without pre-existing VPN
        private val JSDELIVR_HOSTS = listOf(
            "https://cdn.jsdmirror.com/gh",
            "https://fastly.jsdelivr.net/gh",
            "https://testingcf.jsdelivr.net/gh",
            "https://gcore.jsdelivr.net/gh",
            "https://jsd.onmicrosoft.cn/gh",
            "https://cdn.jsdelivr.net/gh"
        )
        private const val VERIFIED_BY_COUNTRY_FAST = "Au1rxx/free-vpn-subscriptions@main/output/by-country"
        private const val VERIFIED_COUNTRY_VLESS_REPO = "Au1rxx/free-vpn-subscriptions@main/output/country"
        private const val SOLISPIRIT_COUNTRIES_REPO = "SoliSpirit/v2ray-configs@main/Countries"
        // Daily curated Hysteria2 / VLESS REALITY / WS+TLS feeds (zero plain SOCKS5/HTTP!)
        private const val CHINA_CURATED_MATIN_HY2 = "MatinGhanbari/v2ray-configs@main/subscriptions/filtered/subs/hysteria2.txt"
        private const val CHINA_CURATED_RIPAO = "ripaojiedian/freenode@main/sub"
        private const val CHINA_CURATED_PAWDROID = "Pawdroid/Free-servers@main/sub"
        private const val CHINA_CURATED_NOMOREWALLS = "peasoft/NoMoreWalls@master/list_raw.txt"
        private const val CHINA_CURATED_MATIN = "MatinGhanbari/v2ray-configs@main/subscriptions/v2ray/super-sub.txt"
        private const val VLESS_SUB_REPO = "barry-far/V2ray-Config@main/Sub1.txt"
        private const val VLESS_SUB_REPO_2 = "barry-far/V2ray-Config@main/Sub2.txt"
        private const val AGGREGATOR_SUB_REPO = "mahdibland/V2RayAggregator@master/sub/sub_merge.txt"
        private const val OPENPROXYLIST_V2RAY_REPO = "roosterkid/openproxylist@main/V2RAY_RAW.txt"

        private val SOLISPIRIT_COUNTRY_FILES: Map<RegionCode, String> = mapOf(
            RegionCode.JP to "Japan.txt",
            RegionCode.TW to "Taiwan.txt",
            RegionCode.SG to "Singapore.txt",
            RegionCode.US to "United_States.txt",
            RegionCode.IN to "India.txt",
            RegionCode.TR to "T%C3%BCrkiye.txt"
        )

        // Cloudflare Worker proxy/VLESS relays are flagged as network abuse by CF Trust & Safety
        // (error 1101 / suspension). Default to empty so the app stays 100% independent of CF Workers
        // and relies on direct multi-CDN 6-region live pools + user's optional subscription / private nodes.
        const val GITHUB_REPO = "NicolasNo4/GVIgniter"
        const val DEFAULT_WORKER_DOMAIN = ""
        const val DEFAULT_BOOTSTRAP_NODE_URI = ""
        private val BOOTSTRAP_XOR_KEY = byteArrayOf(
            0x5A, 0x3C, 0x71, 0x2F, 0x4E, 0x6B, 0x19, 0x7D,
            0x24, 0x63, 0x47, 0x1E, 0x55, 0x39, 0x68, 0x2B
        )
        private val FLAGGED_WORKER_DOMAINS: Set<String> = emptySet()

        fun decodeBuiltinBootstrapUri(): String {
            val blob = BuildConfig.BUILTIN_BOOTSTRAP_BLOB.trim()
            if (blob.isBlank()) return DEFAULT_BOOTSTRAP_NODE_URI
            return runCatching {
                val enc = Base64.decode(blob, Base64.DEFAULT)
                val out = ByteArray(enc.size)
                for (i in enc.indices) {
                    out[i] = (enc[i].toInt() xor BOOTSTRAP_XOR_KEY[i % BOOTSTRAP_XOR_KEY.size].toInt()).toByte()
                }
                String(out, Charsets.UTF_8).trim()
            }.getOrDefault(DEFAULT_BOOTSTRAP_NODE_URI)
        }

        // No hardcoded bridge or ephemeral public IPs.
        private val BUILTIN_FALLBACK_URIS: Map<RegionCode, List<String>> = emptyMap()

        // Regional Cloudflare Reverse-Proxy entries for user's Cloudflare Worker VLESS relay
        private val CF_REGIONAL_ENTRIES: Map<RegionCode, List<String>> = mapOf(
            RegionCode.JP to listOf("ProxyIP.JP.CMLiussss.net", "proxyip.jp.fxxk.dedyn.io"),
            RegionCode.TW to listOf("ProxyIP.TW.CMLiussss.net"),
            RegionCode.SG to listOf("ProxyIP.SG.CMLiussss.net"),
            RegionCode.US to listOf("ProxyIP.US.CMLiussss.net", "proxyip.us.fxxk.dedyn.io"),
            RegionCode.IN to listOf("ProxyIP.IN.CMLiussss.net"),
            RegionCode.TR to listOf("www.visa.com.tr")
        )
    }

    fun loadSettings(): AppSettings {
        val presetName = prefs.getString("theme_preset", ThemePreset.OBSIDIAN_TITANIUM.name)
        val preset = runCatching { ThemePreset.valueOf(presetName!!) }
            .getOrDefault(ThemePreset.OBSIDIAN_TITANIUM)
        val savedWorker = prefs.getString("worker_domain", DEFAULT_WORKER_DOMAIN).orEmpty().trim()
        val sanitizedWorker = if (FLAGGED_WORKER_DOMAINS.any { savedWorker.contains(it, ignoreCase = true) }) {
            prefs.edit().putString("worker_domain", "").apply()
            ""
        } else {
            savedWorker
        }
        val savedBoot = prefs.getString("bootstrap_node_uri", null)?.trim()
        val effectiveBoot = if (savedBoot.isNullOrBlank()) decodeBuiltinBootstrapUri() else savedBoot
        return AppSettings(
            themePreset = preset,
            bootstrapNodeUri = effectiveBoot,
            bootstrapEnabled = true,
            workerDomain = sanitizedWorker,
            workerUuid = prefs.getString("worker_uuid", "9f8b7c6d-5e4a-4f3b-8c2d-1a0e9b8c7d6e").orEmpty(),
            customSubUrl = prefs.getString("custom_sub_url", "").orEmpty(),
            autoReturnToApp = prefs.getBoolean("auto_return_app", true)
        )
    }

    fun saveSettings(settings: AppSettings) {
        val oldBootUri = prefs.getString("bootstrap_node_uri", "").orEmpty().trim()
        val newBootUri = settings.bootstrapNodeUri.trim()
        val editor = prefs.edit()
            .putString("theme_preset", settings.themePreset.name)
            .putString("bootstrap_node_uri", newBootUri)
            .putBoolean("bootstrap_enabled", true)
            .putString("worker_domain", settings.workerDomain.trim())
            .putString("worker_uuid", settings.workerUuid.trim())
            .putString("custom_sub_url", settings.customSubUrl.trim())
            .putBoolean("auto_return_app", settings.autoReturnToApp)
        if (oldBootUri.isNotBlank() && newBootUri.isNotBlank() && oldBootUri != newBootUri) {
            editor.remove("last_bootstrap_latency_ms")
        }
        editor.apply()
    }

    fun getLastBootstrapLatencyMs(): Long =
        prefs.getLong("last_bootstrap_latency_ms", -1L)

    fun saveLastBootstrapLatencyMs(ms: Long) {
        if (ms > 0L) {
            prefs.edit().putLong("last_bootstrap_latency_ms", ms).apply()
        }
    }

    fun parseBootstrapNode(settings: AppSettings): ProxyNode? {
        val raw = settings.bootstrapNodeUri.trim().ifBlank { decodeBuiltinBootstrapUri() }
        if (raw.isBlank()) return null
        val detected = XrayConfigBuilder.detectRegionFromText(raw) ?: RegionCode.US
        return XrayConfigBuilder.parseNodeUri(
            rawLine = raw,
            fallbackRegion = detected,
            isPrivate = true,
            sourceTag = "bootstrap"
        )?.copy(name = "内置高速引导节点")
    }

    fun isDirectOnlyMode(region: RegionCode): Boolean =
        prefs.getBoolean("direct_only_${region.code}", region.defaultDirectOnly)

    fun setDirectOnlyMode(region: RegionCode, enabled: Boolean) {
        prefs.edit().putBoolean("direct_only_${region.code}", enabled).apply()
    }

    fun getSelectedNodeId(region: RegionCode): String? =
        prefs.getString("selected_node_${region.code}", null)

    fun setSelectedNodeId(region: RegionCode, nodeId: String?) {
        prefs.edit().putString("selected_node_${region.code}", nodeId).apply()
    }

    fun loadPrivateNodes(region: RegionCode): List<ProxyNode> {
        val raw = prefs.getString("private_uris_${region.code}", "").orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.lines()
            .mapNotNull { XrayConfigBuilder.parseNodeUri(it, fallbackRegion = region, isPrivate = true, sourceTag = "private") }
    }

    fun addPrivateNode(region: RegionCode, uriLine: String): ProxyNode? {
        val parsed = XrayConfigBuilder.parseNodeUri(
            uriLine.trim(),
            fallbackRegion = region,
            isPrivate = true,
            sourceTag = "private"
        ) ?: return null
        val existing = prefs.getString("private_uris_${region.code}", "").orEmpty()
            .lines()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toMutableList()
        if (!existing.contains(parsed.rawUri)) {
            existing.add(0, parsed.rawUri)
            prefs.edit().putString("private_uris_${region.code}", existing.joinToString("\n")).apply()
        }
        return parsed
    }

    fun removePrivateNode(region: RegionCode, rawUri: String) {
        val updated = prefs.getString("private_uris_${region.code}", "").orEmpty()
            .lines()
            .map { it.trim() }
            .filter { it.isNotBlank() && it != rawUri.trim() }
        prefs.edit().putString("private_uris_${region.code}", updated.joinToString("\n")).apply()
    }

    fun saveCachedPoolNodes(region: RegionCode, nodes: List<ProxyNode>) {
        // Persist direct nodes (and user-bootstrap nodes without ephemeral auto-bootstrap URI);
        // ephemeral auto-bootstrap nodes are kept live in memory for the session and refreshed on next launch.
        val uris = nodes.filter { n ->
            !n.isPrivate && n.rawUri.isNotBlank() && (!n.viaBootstrap || n.bootstrapUri.isBlank())
        }
            .take(12)
            .joinToString("\n") { "${it.latencyMs}|${if (it.viaBootstrap) "P" else "D"}|${it.rawUri}" }
        prefs.edit().putString("cached_pool_${region.code}", uris).apply()
    }

    fun loadCachedPoolNodes(region: RegionCode): List<ProxyNode> {
        val builtin = BUILTIN_FALLBACK_URIS[region].orEmpty().mapNotNull { uri ->
            XrayConfigBuilder.parseNodeUri(uri, fallbackRegion = region, isPrivate = true, sourceTag = "builtin")
        }
        val raw = prefs.getString("cached_pool_${region.code}", "").orEmpty()
        if (raw.isBlank()) return builtin
        return (builtin + raw.lines().mapNotNull { entry ->
            val parts = entry.split('|', limit = 3)
            if (parts.size < 2) return@mapNotNull null
            // Skip any legacy bridge-tagged cache entries cleanly
            if (parts.size == 3 && parts[1] == "B") return@mapNotNull null
            val ms = parts[0].toLongOrNull() ?: -1L
            val viaBoot = (parts.size == 3 && parts[1] == "P")
            val uri = if (parts.size == 3) parts[2] else parts[1]
            XrayConfigBuilder.parseNodeUri(uri, fallbackRegion = region, isPrivate = false, sourceTag = "cache")
                ?.copy(latencyMs = ms, viaBootstrap = viaBoot)
        }).distinctBy { it.id }
    }

    /**
     * Builds dynamic Cloudflare Worker 6-region VLESS-WS-TLS nodes when workerDomain is configured,
     * including direct regional CF reverse-proxy entries and dynamic upstream chaining.
     */
    suspend fun fetchWorkerNodes(
        settings: AppSettings,
        liveUpstreamMap: Map<RegionCode, List<ProxyNode>>
    ): Map<RegionCode, List<ProxyNode>> = withContext(Dispatchers.IO) {
        val cleanHost = settings.workerDomain.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .trimEnd('/')
        if (cleanHost.isBlank()) return@withContext emptyMap()
        val uuid = settings.workerUuid.trim().ifBlank { "9f8b7c6d-5e4a-4f3b-8c2d-1a0e9b8c7d6e" }

        val result = mutableMapOf<RegionCode, MutableList<ProxyNode>>()
        RegionCode.entries.forEach { result[it] = mutableListOf() }

        // 0. Health-gate: a suspended / flagged Worker (e.g. Cloudflare error 1101) must NOT
        // produce dozens of guaranteed-dead CF relay nodes that would waste the whole probe budget.
        val health = runCatching { httpGetText("https://$cleanHost/health") }.getOrNull()
        if (health.isNullOrBlank() || !health.contains("\"ok\"") || !health.contains("true")) {
            return@withContext emptyMap()
        }
        // A feed-only Worker has no WebSocket relay, so synthesizing regional ProxyIP /
        // upstream-chained VLESS URIs would only create dead high-priority candidates.
        val feedOnly = health.contains("node-feed-only")

        // 1. Try querying Worker's /api/v1/nodes JSON endpoint first
        runCatching {
            val apiUrl = "https://$cleanHost/api/v1/nodes?host=$cleanHost&uuid=$uuid"
            val body = httpGetText(apiUrl)
            if (!body.isNullOrBlank()) {
                val json = JSONObject(body)
                val arr: JSONArray = json.optJSONArray("regions") ?: JSONArray()
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val rc = RegionCode.fromCode(obj.optString("region")) ?: continue
                    val uri = obj.optString("uri")
                    XrayConfigBuilder.parseNodeUri(uri, fallbackRegion = rc, sourceTag = "cf-worker")
                        ?.let { result[rc]?.add(it) }
                }
            }
        }

        // 2. Relay-mode only: ensure every region has regional CF reverse-proxy entries +
        // upstream-chained Worker entries. Skipped for the compliance-safe node-feed-only mode.
        if (!feedOnly) for (region in RegionCode.entries) {
            val list = result.getOrPut(region) { mutableListOf() }
            CF_REGIONAL_ENTRIES[region].orEmpty().forEach { entryHost ->
                val pathEnc = URLEncoder.encode("/?ed=2048&region=${region.code}", "UTF-8")
                val uri = "vless://$uuid@$entryHost:443?encryption=none&security=tls&sni=$cleanHost&type=ws&host=$cleanHost&path=$pathEnc#CF-${region.code} ($entryHost)"
                XrayConfigBuilder.parseNodeUri(uri, fallbackRegion = region, sourceTag = "cf-worker")
                    ?.let { node -> if (list.none { it.id == node.id }) list.add(node) }
            }

            // Chain top regional SOCKS5/HTTP upstream through Worker TLS WebSocket for strict regional exit (esp. TW/IN/TR)
            liveUpstreamMap[region].orEmpty().take(2).forEach { upstream ->
                val paramKey = if (upstream.protocol == NodeProtocol.SOCKS5) "socks5" else "http"
                val rawPath = "/?ed=2048&$paramKey=${upstream.host}:${upstream.port}"
                val pathEnc = URLEncoder.encode(rawPath, "UTF-8")
                val uri = "vless://$uuid@ProxyIP.SG.CMLiussss.net:443?encryption=none&security=tls&sni=$cleanHost&type=ws&host=$cleanHost&path=$pathEnc#CF-${region.code} Relay (${upstream.host})"
                XrayConfigBuilder.parseNodeUri(uri, fallbackRegion = region, sourceTag = "cf-worker")
                    ?.let { node -> if (list.none { it.rawUri == node.rawUri }) list.add(node) }
            }
        }

        result
    }

    /**
     * Fetches live 6-country encrypted candidate pools (Hysteria2 + VMess + Trojan + VLESS)
     * concurrently. When `useBootstrapProxy = true`, fetches directly from GitHub Raw over
     * the user's active Bootstrap proxy (127.0.0.1:10819) for 100% reliability on 5G.
     */
    suspend fun fetchPublicSixRegionCandidates(
        customSubUrl: String,
        useBootstrapProxy: Boolean = false
    ): Map<RegionCode, List<ProxyNode>> =
        withContext(Dispatchers.IO) {
            coroutineScope {
                val perCountryDeferred = RegionCode.entries.map { region ->
                    async {
                        region to fetchCountryPool(region, useBootstrapProxy)
                    }
                }
                val vlessSubDeferred = async { fetchMultiRegionSub(customSubUrl, useBootstrapProxy) }

                val map = mutableMapOf<RegionCode, MutableList<ProxyNode>>()
                RegionCode.entries.forEach { map[it] = mutableListOf() }

                // Put per-country geo-verified Hy2 + VMess + VLESS shards first
                perCountryDeferred.awaitAll().forEach { (region, nodes) ->
                    map[region]?.addAll(nodes)
                }

                // Append multi-region Hy2/VMess/Trojan/VLESS subscription nodes
                vlessSubDeferred.await().forEach { node ->
                    map[node.region]?.add(node)
                }

                BUILTIN_FALLBACK_URIS.forEach { (region, uris) ->
                    uris.forEach { uri ->
                        XrayConfigBuilder.parseNodeUri(
                            rawLine = uri,
                            fallbackRegion = region,
                            isPrivate = true,
                            sourceTag = "builtin"
                        )?.let { node ->
                            map[region]?.add(0, node)
                        }
                    }
                }

                map.mapValues { (_, list) ->
                    list.filter { it.protocol != NodeProtocol.SOCKS5 && it.protocol != NodeProtocol.HTTP }
                        .distinctBy { "${it.protocol}-${it.host.lowercase()}:${it.port}" }
                }
            }
        }

    /**
     * Returns `/24` subnet prefix for IPv4 addresses (e.g. "82.47.148") or lowercase host for domains,
     * preventing a single proxy farm (like 5 clones on 82.47.148.x / xmfhlpy.com) from flooding a region!
     */
    private fun subnetBucket(host: String): String {
        val h = host.trim().lowercase()
        val parts = h.split('.')
        return if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) {
            "${parts[0]}.${parts[1]}.${parts[2]}"
        } else h
    }

    /**
     * Enforces network diversity: at most 1 node per (protocol + /24 subnet) and at most 2 nodes
     * sharing the same SNI domain so one blocked ASN/farm can never crowd out clean Oracle/Alibaba/etc. nodes.
     */
    private fun enforceDiversity(nodes: List<ProxyNode>, maxPerSni: Int = 2): List<ProxyNode> {
        val seenSubnet = HashSet<String>()
        val sniCounts = HashMap<String, Int>()
        val out = ArrayList<ProxyNode>(nodes.size)
        for (n in nodes) {
            if (n.isPrivate || n.sourceTag == "bootstrap") {
                out.add(n)
                continue
            }
            val subKey = "${n.protocol}-${subnetBucket(n.host)}"
            if (!seenSubnet.add(subKey)) continue
            val sniKey = n.sni.trim().lowercase()
            if (sniKey.isNotBlank() && sniKey.contains('.') && !sniKey.all { it.isDigit() || it == '.' }) {
                val cnt = sniCounts.getOrDefault(sniKey, 0)
                if (cnt >= maxPerSni) continue
                sniCounts[sniKey] = cnt + 1
            }
            out.add(n)
        }
        return out
    }

    // Bootstrap-chained order: HY2 first, then VMess / Trojan / VLESS.
    private fun protocolPriorityRank(n: ProxyNode): Int = when {
        n.protocol == NodeProtocol.HYSTERIA2 -> 0
        n.protocol == NodeProtocol.VMESS -> 1
        n.protocol == NodeProtocol.TROJAN -> 2
        n.protocol == NodeProtocol.VLESS && n.reality -> 3
        n.protocol == NodeProtocol.VLESS && n.tls -> 4
        n.protocol == NodeProtocol.VLESS -> 5
        else -> 9
    }

    // Direct domestic 5G (no bootstrap): strongly prefer anti-DPI protocols (HY2, VLESS REALITY,
    // Trojan TLS, VMess+TLS) over plain non-TLS port-80 VMess which China Telecom 163 immediately RSTs!
    private fun directChinaPriorityRank(n: ProxyNode): Int = when {
        n.protocol == NodeProtocol.HYSTERIA2 -> 0
        n.protocol == NodeProtocol.VLESS && n.reality -> 1
        n.protocol == NodeProtocol.TROJAN -> 2
        n.protocol == NodeProtocol.VMESS && n.tls -> 3
        n.protocol == NodeProtocol.VLESS && n.tls -> 4
        n.protocol == NodeProtocol.VMESS -> 6
        n.protocol == NodeProtocol.VLESS -> 7
        else -> 9
    }

    private fun fetchCountryPool(region: RegionCode, useBootstrapProxy: Boolean): List<ProxyNode> {
        val out = mutableListOf<ProxyNode>()

        // Tier A0: Au1rxx geo-verified per-country shards (HY2 + VMess + Trojan + VLESS)
        val au1rxxPaths = listOf(
            "$VERIFIED_BY_COUNTRY_FAST/v2ray-base64-${region.code}.txt",
            "$VERIFIED_COUNTRY_VLESS_REPO/${region.code}/v2ray-base64-0001.txt"
        )
        for (subPath in au1rxxPaths) {
            val raw = httpGetCdnText(subPath, useBootstrapProxy)
            if (!raw.isNullOrBlank()) {
                val decoded = decodeSubscriptionBody(raw)
                val vNodes = decoded.lineSequence()
                    .mapNotNull { line ->
                        XrayConfigBuilder.parseNodeUri(
                            rawLine = line,
                            fallbackRegion = region,
                            isPrivate = false,
                            sourceTag = "verified-vless"
                        )
                    }
                    .filterNot { n ->
                        n.sni.lowercase().endsWith(".workers.dev") ||
                            n.wsHost.lowercase().endsWith(".workers.dev")
                    }
                    .distinctBy { "${it.protocol}-${it.host.lowercase()}:${it.port}" }
                    .sortedBy { protocolPriorityRank(it) }
                    .take(100)
                    .toList()
                if (vNodes.isNotEmpty()) {
                    out.addAll(vNodes)
                }
            }
        }

        // Tier A1: SoliSpirit dedicated per-country VMess / Trojan / VLESS shards
        SOLISPIRIT_COUNTRY_FILES[region]?.let { fileName ->
            val raw = httpGetCdnText("$SOLISPIRIT_COUNTRIES_REPO/$fileName", useBootstrapProxy)
            if (!raw.isNullOrBlank()) {
                val decoded = decodeSubscriptionBody(raw)
                val soliNodes = decoded.lineSequence()
                    .mapNotNull { line ->
                        XrayConfigBuilder.parseNodeUri(
                            rawLine = line,
                            fallbackRegion = region,
                            isPrivate = false,
                            sourceTag = "china-curated"
                        )
                    }
                    .filterNot { n ->
                        n.sni.lowercase().endsWith(".workers.dev") ||
                            n.wsHost.lowercase().endsWith(".workers.dev")
                    }
                    .distinctBy { "${it.protocol}-${it.host.lowercase()}:${it.port}" }
                    .sortedBy { protocolPriorityRank(it) }
                    .take(90)
                    .toList()
                out.addAll(soliNodes)
            }
        }

        return out
    }

    private suspend fun fetchMultiRegionSub(
        customSubUrl: String,
        useBootstrapProxy: Boolean
    ): List<ProxyNode> = coroutineScope {
        val jobs = buildList {
            if (customSubUrl.isNotBlank()) {
                add(async(Dispatchers.IO) {
                    val client = if (useBootstrapProxy && XrayEngine.isBootstrapRunning()) bootstrapHttpClient else directHttpClient
                    val raw = httpGetCodeAndText(customSubUrl.trim(), client).second ?: return@async emptyList()
                    decodeSubscriptionBody(raw).lineSequence()
                        .mapNotNull { XrayConfigBuilder.parseNodeUri(it, fallbackRegion = null, isPrivate = false, sourceTag = "china-curated") }
                        .toList()
                })
            }
            for (repoPath in listOf(
                CHINA_CURATED_MATIN_HY2,
                CHINA_CURATED_RIPAO,
                CHINA_CURATED_PAWDROID,
                CHINA_CURATED_NOMOREWALLS,
                CHINA_CURATED_MATIN
            )) {
                add(async(Dispatchers.IO) {
                    val raw = httpGetCdnText(repoPath, useBootstrapProxy) ?: return@async emptyList()
                    decodeSubscriptionBody(raw).lineSequence()
                        .mapNotNull { XrayConfigBuilder.parseNodeUri(it, fallbackRegion = null, isPrivate = false, sourceTag = "china-curated") }
                        .toList()
                })
            }
            for (repoPath in listOf(OPENPROXYLIST_V2RAY_REPO, VLESS_SUB_REPO, VLESS_SUB_REPO_2, AGGREGATOR_SUB_REPO)) {
                add(async(Dispatchers.IO) {
                    val raw = httpGetCdnText(repoPath, useBootstrapProxy) ?: return@async emptyList()
                    decodeSubscriptionBody(raw).lineSequence()
                        .mapNotNull { XrayConfigBuilder.parseNodeUri(it, fallbackRegion = null, isPrivate = false, sourceTag = "vless-sub") }
                        .toList()
                })
            }
        }
        jobs.awaitAll().flatten()
    }

    private fun decodeSubscriptionBody(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.contains("://")) return trimmed
        val compact = trimmed.replace(Regex("\\s+"), "")
        return runCatching {
            String(Base64.decode(compact, Base64.DEFAULT))
        }.recoverCatching {
            String(Base64.decode(compact, Base64.URL_SAFE or Base64.NO_PADDING))
        }.getOrDefault(trimmed)
    }

    /**
     * Two-stage concurrent probing for a region (100% encrypted HY2 + VMess + Trojan + VLESS, zero public SOCKS5/HTTP):
     * - When `bootstrapNode` is active (e.g. user's own US HY2 on 127.0.0.1:10819):
     *   - For the bootstrap node's own region (US): injects it as direct top priority.
     *   - For all other regions (TW/JP/SG/IN/TR): pre-screens TCP nodes (`VMess/Trojan/VLESS`)
     *     THROUGH the bootstrap proxy (`HTTP CONNECT` over US HY2!) so domestic 5G GFW/carrier blocks
     *     never drop valid TW/SG/IN/JP nodes, AND probes direct-QUIC HY2 nodes in parallel!
     *   - Real Xray probing uses native `dialerProxy: "bootstrap"` for bootstrap-screened nodes,
     *     guaranteeing 1:1 parity between probed latency and actual Google VPN ignition!
     */
    suspend fun probeRegionCandidates(
        candidates: List<ProxyNode>,
        xraySemaphore: Semaphore,
        bootstrapNode: ProxyNode? = null
    ): List<ProxyNode> = withContext(Dispatchers.IO) {
        if (candidates.isEmpty() && bootstrapNode == null) return@withContext emptyList()

        val profile = detectNetworkProfile()
        val tcpTimeoutMs = profile.tcpTimeoutMs
        val quicTimeoutMs = profile.quicTimeoutMs
        val xrayTimeoutMs = profile.xrayTimeoutMs
        val regionOfList = candidates.firstOrNull()?.region
        val useBootstrapChain = bootstrapNode != null &&
            regionOfList != null &&
            regionOfList != bootstrapNode.region

        val cleanCandidates = candidates.filter {
            it.isPrivate || (it.protocol != NodeProtocol.SOCKS5 && it.protocol != NodeProtocol.HTTP)
        }
        val priority = cleanCandidates.filter { it.isPrivate || it.sourceTag == "cf-worker" || it.sourceTag == "cache" }
        val nonPriority = cleanCandidates.filterNot { it.isPrivate || it.sourceTag == "cf-worker" || it.sourceTag == "cache" }

        // Split Hysteria2 (UDP/QUIC) and VMess/Trojan/VLESS (TCP) with strict /24 subnet & SNI diversity!
        // Always scan up to 36 direct HY2 candidates (takes ~3.5s at 16x concurrency) so clean
        // Oracle/Alibaba direct HY2 servers are NEVER crowded out by cloned VMess farms.
        val hy2Pool = enforceDiversity(
            nonPriority.filter { it.protocol == NodeProtocol.HYSTERIA2 },
            maxPerSni = 2
        ).take(if (useBootstrapChain) 36 else profile.hy2PoolCap)

        val tcpEncryptedPool = enforceDiversity(
            nonPriority.filter { it.protocol != NodeProtocol.HYSTERIA2 }
                .sortedWith(compareBy<ProxyNode> {
                    if (useBootstrapChain) protocolPriorityRank(it) else directChinaPriorityRank(it)
                }.thenBy { if (it.sourceTag == "china-curated") 0 else 1 }),
            maxPerSni = 2
        ).take(if (useBootstrapChain) 48 else profile.vlessPoolCap)

        val tcpSemaphore = Semaphore(if (useBootstrapChain) 14 else 28)
        val quicSemaphore = Semaphore(16)
        val bootstrapRunning = useBootstrapChain && XrayEngine.isBootstrapRunning()

        val (quicAliveHy2, tcpAliveNodes) = coroutineScope {
            val hy2Job = async {
                hy2Pool.map { node ->
                    async {
                        quicSemaphore.withPermit {
                            if (node.obfs.isNotBlank()) {
                                node
                            } else {
                                XrayEngine.prepareNodeForXray(
                                    node = node,
                                    certTimeoutMs = if (useBootstrapChain) 1800L else quicTimeoutMs,
                                    failFastOnQuicError = true
                                )
                            }
                        }
                    }
                }.awaitAll().filterNotNull()
            }
            val tcpJob = async {
                tcpEncryptedPool.map { node ->
                    async {
                        tcpSemaphore.withPermit {
                            if (bootstrapRunning) {
                                // Pre-screen THROUGH user's Bootstrap node (e.g. US HY2 -> TW/SG/IN/JP)!
                                if (quickBootstrapConnectPing(node.host, node.port, 2200)) {
                                    node.copy(viaBootstrap = true)
                                } else null
                            } else {
                                if (quickTcpPing(node.host, node.port, tcpTimeoutMs)) node else null
                            }
                        }
                    }
                }.awaitAll().filterNotNull()
            }
            hy2Job.await() to tcpJob.await()
        }

        // Dynamic Wave 1 quota: ALWAYS give direct HY2 generous slots (10) + diverse Bootstrap TCP (10)
        val w1Hy2Max = if (useBootstrapChain) 10 else profile.wave1Hy2
        val w1TcpMax = if (useBootstrapChain) 10 else profile.wave1Vless
        val totalWave1Budget = w1Hy2Max + w1TcpMax
        val hy2Take = minOf(quicAliveHy2.size, w1Hy2Max + (w1TcpMax - tcpAliveNodes.size).coerceAtLeast(0))
        val tcpTake = minOf(tcpAliveNodes.size, (totalWave1Budget - hy2Take).coerceAtLeast(0))

        val wave1 = (priority + quicAliveHy2.take(hy2Take) + tcpAliveNodes.take(tcpTake))
            .distinctBy { "${it.protocol}-${it.host.lowercase()}:${it.port}-${it.wsPath}" }
            .take(totalWave1Budget + priority.size.coerceAtMost(4))

        val isAutoBoot = bootstrapNode != null && bootstrapNode.sourceTag == "auto-bootstrap"
        val chainedXrayTimeout = if (isCellularNetwork()) 5800L else 4500L
        val measuredWave1 = coroutineScope {
            wave1.map { node ->
                async {
                    xraySemaphore.withPermit {
                        val chainHop = if (node.viaBootstrap && useBootstrapChain) bootstrapNode else null
                        val (prepared, ms) = XrayEngine.measureNodeWithPrepared(
                            node = node,
                            timeoutMs = if (chainHop != null) chainedXrayTimeout else xrayTimeoutMs,
                            bootstrapNode = chainHop
                        )
                        prepared.copy(
                            latencyMs = ms,
                            viaBootstrap = (chainHop != null),
                            bootstrapUri = if (chainHop != null && isAutoBoot) chainHop.rawUri else ""
                        )
                    }
                }
            }.awaitAll()
        }

        // Wave 2 Auto-Rescue: only dig deeper if Wave 1 found fewer than 2 alive nodes!
        val remainingHy2 = quicAliveHy2.drop(hy2Take)
        val remainingTcp = tcpAliveNodes.drop(tcpTake)
        val remainingPool = (remainingHy2 + remainingTcp)
        val wave2Cap = if (useBootstrapChain) 14 else profile.wave2Rescue
        val measured = if (measuredWave1.count { it.isAlive } < 2 && remainingPool.isNotEmpty()) {
            val wave2Candidates = remainingPool.take(wave2Cap)
            val measuredWave2 = coroutineScope {
                wave2Candidates.map { node ->
                    async {
                        xraySemaphore.withPermit {
                            val chainHop = if (node.viaBootstrap && useBootstrapChain) bootstrapNode else null
                            val (prepared, ms) = XrayEngine.measureNodeWithPrepared(
                                node = node,
                                timeoutMs = if (chainHop != null) chainedXrayTimeout else xrayTimeoutMs,
                                bootstrapNode = chainHop
                            )
                            prepared.copy(
                                latencyMs = ms,
                                viaBootstrap = (chainHop != null),
                                bootstrapUri = if (chainHop != null && isAutoBoot) chainHop.rawUri else ""
                            )
                        }
                    }
                }.awaitAll()
            }
            measuredWave1 + measuredWave2
        } else {
            measuredWave1
        }

        val measuredIds = measured.map { it.id }.toSet()
        val untouchedPrivate = priority.filter { it.id !in measuredIds }

        // Real-device tuned ranking: direct HY2/VMess strongly preferred over chained hops
        val aliveSorted = enforceDiversity(
            measured.filter { it.isAlive }.sortedWith(
                compareBy<ProxyNode> { n ->
                    val protoPenalty = when (n.protocol) {
                        NodeProtocol.HYSTERIA2 -> 0L
                        NodeProtocol.VMESS -> 20L
                        NodeProtocol.TROJAN -> 50L
                        NodeProtocol.VLESS -> 70L
                        else -> 400L
                    }
                    val hopPenalty = if (n.viaBootstrap) 140L else 0L
                    n.latencyMs + protoPenalty + hopPenalty
                }
            ),
            maxPerSni = 2
        )

        (aliveSorted +
            measured.filter { !it.isAlive && (it.isPrivate || it.sourceTag == "cf-worker") } +
            untouchedPrivate)
            .distinctBy { it.id }
    }

    /**
     * Ultra-fast TCP reachability probe routed THROUGH the local Bootstrap HTTP proxy
     * (127.0.0.1:10819 -> user's US HY2 -> target host:port). Bypasses domestic 5G GFW/DPI drops!
     */
    private fun quickBootstrapConnectPing(host: String, port: Int, timeoutMs: Int): Boolean {
        return try {
            Socket().use { socket ->
                socket.soTimeout = timeoutMs
                socket.connect(InetSocketAddress("127.0.0.1", XrayConfigBuilder.BOOTSTRAP_HTTP_PORT), 1000)
                val out = socket.getOutputStream()
                val req = "CONNECT $host:$port HTTP/1.1\r\nHost: $host:$port\r\n\r\n"
                out.write(req.toByteArray(Charsets.US_ASCII))
                out.flush()
                val buf = ByteArray(64)
                val n = socket.getInputStream().read(buf)
                if (n <= 0) return false
                val statusLine = String(buf, 0, n, Charsets.US_ASCII)
                statusLine.contains(" 200 ")
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun quickTcpPing(host: String, port: Int, timeoutMs: Int): Boolean {
        return try {
            // Prefer IPv4 on domestic 5G/4G where overseas IPv6 routes frequently blackhole
            val targetAddr = runCatching { Ipv4FirstDns.lookup(host).firstOrNull() }.getOrNull()
            val sockAddr = if (targetAddr != null) {
                InetSocketAddress(targetAddr, port)
            } else {
                InetSocketAddress(host, port)
            }
            Socket().use { socket ->
                socket.connect(sockAddr, timeoutMs)
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Queries real exit IP, geo country/city, and round-trip latency either through the local pre-hop
     * HTTP proxy (127.0.0.1:10809) or directly over the active system network (Google VPN tunnel).
     */
    suspend fun fetchExitIpInfo(useLocalPreHopProxy: Boolean): Result<ExitIpInfo> =
        withContext(Dispatchers.IO) {
            val client = if (useLocalPreHopProxy) {
                OkHttpClient.Builder()
                    .connectTimeout(8, TimeUnit.SECONDS)
                    .readTimeout(8, TimeUnit.SECONDS)
                    .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", XrayConfigBuilder.LOCAL_HTTP_PORT)))
                    .build()
            } else {
                OkHttpClient.Builder()
                    .connectTimeout(8, TimeUnit.SECONDS)
                    .readTimeout(8, TimeUnit.SECONDS)
                    .proxy(Proxy.NO_PROXY)
                    .build()
            }

            // Endpoint 1: ipinfo.io/json
            runCatching {
                val t0 = System.currentTimeMillis()
                val req = Request.Builder()
                    .url("https://ipinfo.io/json")
                    .header("User-Agent", "curl/8.7.1")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                    val json = JSONObject(resp.body?.string().orEmpty())
                    return@withContext Result.success(
                        ExitIpInfo(
                            ip = json.optString("ip", "未知"),
                            countryCode = json.optString("country", "XX").uppercase(),
                            city = json.optString("city", json.optString("region", "Overseas")),
                            org = json.optString("org", "Google LLC"),
                            latencyMs = elapsed
                        )
                    )
                }
            }

            // Endpoint 2 Fallback: ip-api.com (handles shared proxies rate-limited by ipinfo.io)
            runCatching {
                val t0 = System.currentTimeMillis()
                val req = Request.Builder()
                    .url("http://ip-api.com/json/?fields=status,countryCode,city,isp,query")
                    .header("User-Agent", "curl/8.7.1")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                    val json = JSONObject(resp.body?.string().orEmpty())
                    if (json.optString("status") != "success") error("ip-api status fail")
                    return@withContext Result.success(
                        ExitIpInfo(
                            ip = json.optString("query", "未知"),
                            countryCode = json.optString("countryCode", "XX").uppercase(),
                            city = json.optString("city", "Overseas"),
                            org = json.optString("isp", "Proxy Exit"),
                            latencyMs = elapsed
                        )
                    )
                }
            }

            // Endpoint 3 Fallback: Cloudflare cdn-cgi/trace
            runCatching {
                val t0 = System.currentTimeMillis()
                val req = Request.Builder()
                    .url("https://www.cloudflare.com/cdn-cgi/trace")
                    .header("User-Agent", "curl/8.7.1")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) error("HTTP ${resp.code}")
                    val elapsed = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                    val map = resp.body?.string().orEmpty().lines()
                        .mapNotNull { line ->
                            val idx = line.indexOf('=')
                            if (idx > 0) line.substring(0, idx) to line.substring(idx + 1) else null
                        }.toMap()
                    ExitIpInfo(
                        ip = map["ip"] ?: "未知",
                        countryCode = (map["loc"] ?: "XX").uppercase(),
                        city = map["colo"] ?: "Edge",
                        org = "Cloudflare Trace",
                        latencyMs = elapsed
                    )
                }
            }
        }

    /**
     * Strict TLS pre-flight check directly against Google VPN's provisioning host
     * (`https://phosphor-pa.googleapis.com/`) over the local HTTP proxy (127.0.0.1:10809).
     * Rejects proxies that pass `www.google.com` but perform SSL/MITM interception
     * (`CertPathValidatorException: Trust anchor not found`) on `googleapis.com`!
     */
    suspend fun verifyGoogleTlsViaLocalProxy(): Boolean = withContext(Dispatchers.IO) {
        val client = OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(4, TimeUnit.SECONDS)
            .proxy(Proxy(Proxy.Type.HTTP, InetSocketAddress("127.0.0.1", XrayConfigBuilder.LOCAL_HTTP_PORT)))
            .build()
        runCatching {
            val req = Request.Builder()
                .url("https://phosphor-pa.googleapis.com/")
                .header("User-Agent", "GVIgniter/3.0")
                .build()
            client.newCall(req).execute().use { resp ->
                // Any HTTP status (e.g. 404/401/403/200) proves the strict TLS cert chain for
                // phosphor-pa.googleapis.com verified cleanly without MITM interception.
                resp.code in 200..499
            }
        }.getOrDefault(false)
    }

    private fun httpGetCodeAndText(url: String, client: OkHttpClient = directHttpClient): Pair<Int, String?> {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "GVIgniter/3.0")
                .build()
            client.newCall(req).execute().use { resp ->
                resp.code to if (resp.isSuccessful) resp.body?.string() else null
            }
        }.getOrDefault(0 to null)
    }

    private fun httpGetText(url: String): String? = httpGetCodeAndText(url).second

    /**
     * Checks latest GitHub Release for NicolasNo4/GVIgniter.
     * Supports 3 resilient paths so it works reliably on both overseas Wi-Fi and domestic 5G:
     * 1) Active Bootstrap proxy -> GitHub Releases API
     * 2) Direct GitHub Releases API
     * 3) Fast domestic jsDelivr CDN fallback reading app/build.gradle.kts versionName
     */
    suspend fun checkAppUpdate(
        currentVersionName: String,
        isRootEdition: Boolean
    ): Result<AppUpdateInfo> = withContext(Dispatchers.IO) {
        val currentClean = normalizeSemver(currentVersionName)
        val flavorSuffix = if (isRootEdition) "root" else "shizuku"
        val apiUrl = "https://api.github.com/repos/$GITHUB_REPO/releases/latest"

        fun fetchApiJson(client: OkHttpClient): String? = runCatching {
            val req = Request.Builder()
                .url(apiUrl)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "GVIgniter/$currentClean")
                .build()
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            }
        }.getOrNull()

        val jsonText = (if (XrayEngine.isBootstrapRunning()) fetchApiJson(bootstrapHttpClient) else null)
            ?: fetchApiJson(directHttpClient)

        if (!jsonText.isNullOrBlank()) {
            val parsed = runCatching {
                val obj = JSONObject(jsonText)
                val tag = obj.optString("tag_name").trim()
                val latestClean = normalizeSemver(tag)
                if (latestClean.isBlank()) error("empty tag")
                val title = obj.optString("name").ifBlank { "GV 点火器 v$latestClean" }
                val body = obj.optString("body").trim()
                val htmlUrl = obj.optString("html_url")
                    .ifBlank { "https://github.com/$GITHUB_REPO/releases/tag/v$latestClean" }
                var matchedDownloadUrl = ""
                val assets = obj.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val a = assets.optJSONObject(i) ?: continue
                        val name = a.optString("name").lowercase()
                        if (name.endsWith(".apk") && name.contains(flavorSuffix)) {
                            matchedDownloadUrl = a.optString("browser_download_url")
                            break
                        }
                    }
                }
                if (matchedDownloadUrl.isBlank()) {
                    matchedDownloadUrl =
                        "https://github.com/$GITHUB_REPO/releases/download/v$latestClean/GVIgniter-v$latestClean-$flavorSuffix.apk"
                }
                AppUpdateInfo(
                    latestVersion = latestClean,
                    releaseTitle = title,
                    releaseNotes = body.take(600),
                    downloadUrl = matchedDownloadUrl,
                    mirrorDownloadUrl = "https://gh-proxy.com/$matchedDownloadUrl",
                    releasePageUrl = htmlUrl,
                    isUpdateAvailable = isNewerSemver(latestClean, currentClean)
                )
            }.getOrNull()
            if (parsed != null) return@withContext Result.success(parsed)
        }

        // Domestic 5G fallback via fast jsDelivr CDN / gh-proxy when api.github.com is throttled
        val gradleText = httpGetCdnText("$GITHUB_REPO@main/app/build.gradle.kts", useBootstrapProxy = false)
        if (!gradleText.isNullOrBlank()) {
            val match = Regex("""versionName\s*=\s*"([0-9]+\.[0-9]+\.[0-9]+)"""").find(gradleText)
            val latestClean = match?.groupValues?.getOrNull(1).orEmpty()
            if (latestClean.isNotBlank()) {
                val dlUrl =
                    "https://github.com/$GITHUB_REPO/releases/download/v$latestClean/GVIgniter-v$latestClean-$flavorSuffix.apk"
                return@withContext Result.success(
                    AppUpdateInfo(
                        latestVersion = latestClean,
                        releaseTitle = "GV 点火器 v$latestClean",
                        releaseNotes = "已通过国内高速镜像检测到最新正式版（点击下方按钮直接下载对应 ${if (isRootEdition) "Root" else "Shizuku"} 安装包）。",
                        downloadUrl = dlUrl,
                        mirrorDownloadUrl = "https://gh-proxy.com/$dlUrl",
                        releasePageUrl = "https://github.com/$GITHUB_REPO/releases/tag/v$latestClean",
                        isUpdateAvailable = isNewerSemver(latestClean, currentClean)
                    )
                )
            }
        }

        Result.failure(IllegalStateException("无法连接更新服务器，请检查网络或稍后重试"))
    }

    private fun normalizeSemver(raw: String): String {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V")
        return cleaned.substringBefore('-')
    }

    private fun isNewerSemver(latest: String, current: String): Boolean {
        val lParts = latest.split('.').map { it.toIntOrNull() ?: 0 }
        val cParts = current.split('.').map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(lParts.size, cParts.size)
        for (i in 0 until maxLen) {
            val l = lParts.getOrElse(i) { 0 }
            val c = cParts.getOrElse(i) { 0 }
            if (l != c) return l > c
        }
        return false
    }
}
