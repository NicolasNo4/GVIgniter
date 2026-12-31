package com.gvigniter.app.core

import android.content.Context
import com.gvigniter.app.model.NodeProtocol
import com.gvigniter.app.model.ProxyNode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import libv2ray.CoreCallbackHandler
import libv2ray.CoreController
import libv2ray.Libv2ray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

object XrayEngine {

    private const val PROBE_URL = "https://www.google.com/generate_204"
    private val envInitialized = AtomicBoolean(false)
    private val engineMutex = Mutex()
    private val bootstrapMutex = Mutex()
    private var activeController: CoreController? = null
    private var bootstrapController: CoreController? = null

    fun ensureInitialized(context: Context) {
        if (envInitialized.compareAndSet(false, true)) {
            Libv2ray.initCoreEnv(context.filesDir.absolutePath, "")
        }
    }

    fun getCoreVersion(): String = runCatching { Libv2ray.checkVersionX() }.getOrDefault("Xray-core v26")

    fun isBootstrapRunning(): Boolean = runCatching { bootstrapController?.isRunning == true }.getOrDefault(false)

    /**
     * Performs a real QUIC/UDP TLS 1.3 (ALPN h3) handshake to a Hysteria2 server via
     * AndroidLibXrayLite's built-in `fetchQuicCertSha256`.
     * Simultaneously proves UDP/QUIC reachability AND extracts the peer certificate SHA-256
     * for Xray v26's `pinnedPeerCertSha256` (replacing removed `allowInsecure`).
     */
    suspend fun fetchQuicCertSha256(
        host: String,
        port: Int,
        serverName: String,
        timeoutMs: Long = 2200L
    ): String? = withContext(Dispatchers.IO) {
        withTimeoutOrNull(timeoutMs + 500L) {
            runCatching {
                val req = JSONObject().apply {
                    put("address", host)
                    put("port", port)
                    put("serverName", serverName.ifBlank { host })
                    put("timeoutMs", timeoutMs)
                }.toString()
                val resp = Libv2ray.fetchQuicCertSha256(req)
                val sha = JSONObject(resp).optString("sha256", "").trim().lowercase()
                if (sha.length == 64) sha else null
            }.getOrNull()
        }
    }

    /**
     * Resolves `pinnedPeerCertSha256` for Hysteria2 nodes over QUIC when not already pinned.
     * Returns null if a non-obfs Hy2 server fails the QUIC handshake (UDP unreachable/dead).
     */
    suspend fun prepareNodeForXray(
        node: ProxyNode,
        certTimeoutMs: Long = 2200L,
        failFastOnQuicError: Boolean = false
    ): ProxyNode? {
        if (node.protocol != NodeProtocol.HYSTERIA2) return node
        if (node.pinnedCertSha256.isNotBlank()) return node
        // Salamander obfuscated UDP cannot be probed by plain QUIC; pass directly to Xray.
        if (node.obfs.isNotBlank()) return node

        val sni = node.sni.ifBlank { node.host }
        val sha = fetchQuicCertSha256(node.host, node.port, sni, certTimeoutMs)
        if (sha == null) {
            return if (failFastOnQuicError) null else node
        }
        return node.copy(
            pinnedCertSha256 = sha,
            rawUri = XrayConfigBuilder.withPinnedCertSha256(node.rawUri, sha)
        )
    }

    /**
     * Starts an app-internal Bootstrap proxy on 127.0.0.1:10818 (SOCKS5) & 127.0.0.1:10819 (HTTP)
     * without touching VpnService or system global proxy. Used during app launch / node pool sync
     * so domestic 5G can fetch GitHub raw lists and pre-screen TW/JP/SG/IN/TR nodes cleanly!
     */
    suspend fun startBootstrapProxy(bootstrapNode: ProxyNode): Result<ProxyNode> = bootstrapMutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                stopBootstrapInternal()
                val ready = prepareNodeForXray(bootstrapNode, certTimeoutMs = 2600L, failFastOnQuicError = false)
                    ?: bootstrapNode
                val configJson = XrayConfigBuilder.buildConfig(
                    node = ready,
                    enableLocalPorts = true,
                    enableTun = false,
                    bootstrapNode = null,
                    localSocksPort = XrayConfigBuilder.BOOTSTRAP_SOCKS_PORT,
                    localHttpPort = XrayConfigBuilder.BOOTSTRAP_HTTP_PORT
                )
                val controller = Libv2ray.newCoreController(object : CoreCallbackHandler {
                    override fun startup(): Long = 0L
                    override fun shutdown(): Long = 0L
                    override fun onEmitStatus(code: Long, msg: String?): Long = 0L
                })
                controller.startLoop(configJson, 0)
                bootstrapController = controller
                ready
            }
        }
    }

    suspend fun stopBootstrapProxy() = bootstrapMutex.withLock {
        withContext(Dispatchers.IO) {
            stopBootstrapInternal()
        }
    }

    private fun stopBootstrapInternal() {
        runCatching {
            bootstrapController?.let { ctrl ->
                if (ctrl.isRunning) ctrl.stopLoop()
            }
        }
        bootstrapController = null
    }

    /**
     * Prepares (if Hy2) and measures real TLS/HTTP round-trip latency of a candidate outbound node,
     * optionally chained through `bootstrapNode` via Xray native `dialerProxy`.
     * Returns Pair(preparedNode, delayMs). delayMs is -1L on timeout or failure.
     */
    suspend fun measureNodeWithPrepared(
        node: ProxyNode,
        timeoutMs: Long = 5500L,
        bootstrapNode: ProxyNode? = null
    ): Pair<ProxyNode, Long> = withContext(Dispatchers.IO) {
        val useChain = bootstrapNode != null &&
            !(bootstrapNode.host.equals(node.host, ignoreCase = true) && bootstrapNode.port == node.port)

        val prepared = if (useChain) {
            // Do not attempt direct UDP cert fetch for chained second-hop nodes on 5G
            node.copy(viaBootstrap = true)
        } else {
            prepareNodeForXray(
                node = node,
                certTimeoutMs = (timeoutMs / 2).coerceIn(1800L, 3000L),
                failFastOnQuicError = (node.protocol == NodeProtocol.HYSTERIA2 && node.obfs.isBlank() && node.pinnedCertSha256.isBlank())
            ) ?: return@withContext (node to -1L)
        }

        val readyBootstrap = if (useChain && bootstrapNode != null) {
            prepareNodeForXray(bootstrapNode, certTimeoutMs = 2400L, failFastOnQuicError = false) ?: bootstrapNode
        } else null

        val configJson = XrayConfigBuilder.buildConfig(
            node = prepared,
            enableLocalPorts = false,
            enableTun = false,
            bootstrapNode = readyBootstrap
        )
        val ms = withTimeoutOrNull(timeoutMs) {
            runCatching {
                val delay = Libv2ray.measureOutboundDelay(configJson, PROBE_URL)
                if (delay in 1..8500) delay else -1L
            }.getOrDefault(-1L)
        } ?: -1L
        prepared to ms
    }

    /**
     * Measures real TLS/HTTP round-trip latency of a candidate outbound node in milliseconds.
     * Returns -1L on timeout or failure.
     */
    suspend fun measureNodeDelay(
        node: ProxyNode,
        timeoutMs: Long = 5500L,
        bootstrapNode: ProxyNode? = null
    ): Long = measureNodeWithPrepared(node, timeoutMs, bootstrapNode).second

    /**
     * Starts Xray core ONLY on 127.0.0.1:10808 (SOCKS5) and 127.0.0.1:10809 (HTTP)
     * with tunFd = 0 (zero VpnService contention during Google VPN ignition!).
     * Supports single-hop or native Xray `dialerProxy` chaining via `bootstrapNode`.
     */
    suspend fun startLocalProxy(
        node: ProxyNode,
        bootstrapNode: ProxyNode? = null,
        onStatus: (String) -> Unit = {}
    ): Result<Unit> = engineMutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                stopBootstrapProxy()
                stopInternal()
                val useChain = bootstrapNode != null &&
                    !(bootstrapNode.host.equals(node.host, ignoreCase = true) && bootstrapNode.port == node.port)
                val readyBootstrap = if (useChain && bootstrapNode != null) {
                    prepareNodeForXray(bootstrapNode, certTimeoutMs = 2600L, failFastOnQuicError = false) ?: bootstrapNode
                } else null
                val readyNode = if (useChain) node else {
                    prepareNodeForXray(node, certTimeoutMs = 2600L, failFastOnQuicError = false) ?: node
                }
                val configJson = XrayConfigBuilder.buildConfig(
                    node = readyNode,
                    enableLocalPorts = true,
                    enableTun = false,
                    bootstrapNode = readyBootstrap
                )
                val controller = Libv2ray.newCoreController(object : CoreCallbackHandler {
                    override fun startup(): Long = 0L
                    override fun shutdown(): Long = 0L
                    override fun onEmitStatus(code: Long, msg: String?): Long {
                        if (!msg.isNullOrBlank()) onStatus(msg)
                        return 0L
                    }
                })
                controller.startLoop(configJson, 0)
                activeController = controller
            }
        }
    }

    /**
     * Starts Xray core in full TUN mode (plus local HTTP/SOCKS ports for exit IP inspection)
     * used exclusively by PreHopVpnService in Direct Pre-Hop mode.
     */
    suspend fun startTunProxy(
        node: ProxyNode,
        tunFd: Int,
        bootstrapNode: ProxyNode? = null,
        onStatus: (String) -> Unit = {}
    ): Result<Unit> = engineMutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                stopBootstrapProxy()
                stopInternal()
                val useChain = bootstrapNode != null &&
                    !(bootstrapNode.host.equals(node.host, ignoreCase = true) && bootstrapNode.port == node.port)
                val readyBootstrap = if (useChain && bootstrapNode != null) {
                    prepareNodeForXray(bootstrapNode, certTimeoutMs = 2600L, failFastOnQuicError = false) ?: bootstrapNode
                } else null
                val readyNode = if (useChain) node else {
                    prepareNodeForXray(node, certTimeoutMs = 2600L, failFastOnQuicError = false) ?: node
                }
                val configJson = XrayConfigBuilder.buildConfig(
                    node = readyNode,
                    enableLocalPorts = true,
                    enableTun = true,
                    bootstrapNode = readyBootstrap
                )
                val controller = Libv2ray.newCoreController(object : CoreCallbackHandler {
                    override fun startup(): Long = 0L
                    override fun shutdown(): Long = 0L
                    override fun onEmitStatus(code: Long, msg: String?): Long {
                        if (!msg.isNullOrBlank()) onStatus(msg)
                        return 0L
                    }
                })
                controller.startLoop(configJson, tunFd)
                activeController = controller
            }
        }
    }

    suspend fun stop() = engineMutex.withLock {
        withContext(Dispatchers.IO) {
            stopInternal()
        }
    }

    private fun stopInternal() {
        runCatching {
            activeController?.let { ctrl ->
                if (ctrl.isRunning) {
                    ctrl.stopLoop()
                }
            }
        }
        activeController = null
    }
}
