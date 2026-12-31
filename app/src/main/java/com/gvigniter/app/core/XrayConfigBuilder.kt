package com.gvigniter.app.core

import android.net.Uri
import android.util.Base64
import com.gvigniter.app.model.NodeProtocol
import com.gvigniter.app.model.ProxyNode
import com.gvigniter.app.model.RegionCode
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.util.UUID

object XrayConfigBuilder {

    const val LOCAL_SOCKS_PORT = 10808
    const val LOCAL_HTTP_PORT = 10809
    const val BOOTSTRAP_SOCKS_PORT = 10818
    const val BOOTSTRAP_HTTP_PORT = 10819

    // Pitfall #2: Use direct domestic UDP/system bootstrap DNS (never "https://" DoH here,
    // which routes through Xray's proxy rule and deadlocks Libv2ray.measureOutboundDelay!).
    private val DOMESTIC_BOOTSTRAP_DNS = listOf(
        "localhost",
        "223.5.5.5",
        "119.29.29.29",
        "114.114.114.114"
    )

    /**
     * Builds Xray v26 JSON config.
     * - Strictly omits removed `tlsSettings.allowInsecure` (Xray v26 requirement).
     * - Uses domestic bootstrap DNS ["localhost", "223.5.5.5", "119.29.29.29"] (no 8.8.8.8 UDP 53 timeout).
     * - Supports pure local proxy mode (enableTun = false, zero VpnService conflict)
     *   and TUN direct mode (enableTun = true, DoH routed through proxy).
     */
    fun buildConfig(
        node: ProxyNode,
        enableLocalPorts: Boolean = true,
        enableTun: Boolean = false,
        bootstrapNode: ProxyNode? = null,
        localSocksPort: Int = LOCAL_SOCKS_PORT,
        localHttpPort: Int = LOCAL_HTTP_PORT
    ): String {
        val useChain = bootstrapNode != null &&
            !(bootstrapNode.host.equals(node.host, ignoreCase = true) && bootstrapNode.port == node.port)
        val root = JSONObject()

        // 1. Log
        root.put("log", JSONObject().apply {
            put("loglevel", "warning")
        })

        // 2. DNS (Pitfall #2 compliance)
        root.put("dns", JSONObject().apply {
            put("tag", "dns-module")
            val servers = JSONArray()
            if (enableTun) {
                servers.put("https://1.1.1.1/dns-query")
            }
            DOMESTIC_BOOTSTRAP_DNS.forEach { servers.put(it) }
            put("servers", servers)
            put("queryStrategy", "UseIPv4")
        })

        // 3. Inbounds
        val inbounds = JSONArray()
        if (enableLocalPorts) {
            inbounds.put(JSONObject().apply {
                put("tag", "socks-in")
                put("port", localSocksPort)
                put("listen", "127.0.0.1")
                put("protocol", "socks")
                put("settings", JSONObject().apply {
                    put("auth", "noauth")
                    put("udp", true)
                })
                put("sniffing", JSONObject().apply {
                    put("enabled", true)
                    put("destOverride", JSONArray().put("http").put("tls"))
                    put("routeOnly", true)
                })
            })
            inbounds.put(JSONObject().apply {
                put("tag", "http-in")
                put("port", localHttpPort)
                put("listen", "127.0.0.1")
                put("protocol", "http")
                put("settings", JSONObject().apply {
                    put("allowTransparent", false)
                })
                put("sniffing", JSONObject().apply {
                    put("enabled", true)
                    put("destOverride", JSONArray().put("http").put("tls"))
                    put("routeOnly", true)
                })
            })
        }
        if (enableTun) {
            inbounds.put(JSONObject().apply {
                put("tag", "tun-in")
                put("protocol", "tun")
                put("settings", JSONObject().apply {
                    put("name", "xray0")
                    // 1380 avoids PMTU fragmentation blackholes on China Unicom 5G/4G bearers
                    put("MTU", 1380)
                })
                put("sniffing", JSONObject().apply {
                    put("enabled", true)
                    put("destOverride", JSONArray().put("http").put("tls").put("quic"))
                    put("routeOnly", true)
                })
            })
        }
        root.put("inbounds", inbounds)

        // 4. Outbounds
        val outbounds = JSONArray()
        if (useChain && bootstrapNode != null) {
            outbounds.put(buildProxyOutbound(node, tag = "proxy", dialerProxyTag = "bootstrap"))
            outbounds.put(buildProxyOutbound(bootstrapNode, tag = "bootstrap", dialerProxyTag = null))
        } else {
            outbounds.put(buildProxyOutbound(node, tag = "proxy", dialerProxyTag = null))
        }
        outbounds.put(JSONObject().apply {
            put("tag", "direct")
            put("protocol", "freedom")
            put("settings", JSONObject())
            put("streamSettings", JSONObject().apply {
                put("sockopt", JSONObject().apply {
                    put("domainStrategy", "UseIPv4")
                })
            })
        })
        outbounds.put(JSONObject().apply {
            put("tag", "dns-out")
            put("protocol", "dns")
        })
        root.put("outbounds", outbounds)

        // 5. Routing
        val rules = JSONArray()
        if (enableTun) {
            // Route DoH DNS queries from dns-module through proxy outbound
            rules.put(JSONObject().apply {
                put("type", "field")
                put("inboundTag", JSONArray().put("dns-module"))
                put("outboundTag", "proxy")
            })
            rules.put(JSONObject().apply {
                put("type", "field")
                put("inboundTag", JSONArray().put("tun-in"))
                put("port", 53)
                put("outboundTag", "dns-out")
            })
        }
        rules.put(JSONObject().apply {
            put("type", "field")
            put(
                "ip",
                JSONArray()
                    .put("223.5.5.5/32")
                    .put("1.12.12.12/32")
                    .put("119.29.29.29/32")
                    .put("114.114.114.114/32")
                    .put("127.0.0.0/8")
                    .put("192.168.0.0/16")
            )
            put("outboundTag", "direct")
        })
        rules.put(JSONObject().apply {
            put("type", "field")
            put("port", "0-65535")
            put("outboundTag", "proxy")
        })

        root.put("routing", JSONObject().apply {
            put("domainStrategy", "AsIs")
            put("rules", rules)
        })

        return root.toString()
    }

    private fun buildProxyOutbound(
        node: ProxyNode,
        tag: String = "proxy",
        dialerProxyTag: String? = null
    ): JSONObject {
        val outbound = JSONObject()
        outbound.put("tag", tag)

        when (node.protocol) {
            NodeProtocol.HYSTERIA2 -> {
                outbound.put("protocol", "hysteria")
                outbound.put("settings", JSONObject().apply {
                    put("version", 2)
                    put("address", node.host)
                    put("port", node.port)
                })
                outbound.put("streamSettings", JSONObject().apply {
                    put("network", "hysteria")
                    put("security", "tls")
                    // Pitfall #1: NEVER include "allowInsecure" in Xray v26!
                    // Self-signed Hy2 certs use pinnedPeerCertSha256 resolved via Libv2ray.fetchQuicCertSha256.
                    put("tlsSettings", JSONObject().apply {
                        val serverName = node.sni.ifBlank { node.host }
                        if (serverName.isNotBlank()) {
                            put("serverName", serverName)
                        }
                        put("alpn", JSONArray().put("h3"))
                        put("fingerprint", node.fingerprint.ifBlank { "chrome" })
                        if (node.pinnedCertSha256.isNotBlank()) {
                            put("pinnedPeerCertSha256", node.pinnedCertSha256)
                        }
                    })
                    put("hysteriaSettings", JSONObject().apply {
                        put("version", 2)
                        put("auth", node.password)
                    })
                    if (node.obfs == "salamander" && node.obfsPassword.isNotBlank()) {
                        put("finalmask", JSONObject().apply {
                            put("udp", JSONArray().put(JSONObject().apply {
                                put("type", "salamander")
                                put("settings", JSONObject().apply {
                                    put("password", node.obfsPassword)
                                })
                            }))
                        })
                    }
                    put("sockopt", JSONObject().apply {
                        put("domainStrategy", "UseIPv4")
                        if (!dialerProxyTag.isNullOrBlank()) {
                            put("dialerProxy", dialerProxyTag)
                        }
                    })
                })
            }

            NodeProtocol.VLESS -> {
                outbound.put("protocol", "vless")
                outbound.put("settings", JSONObject().apply {
                    put("vnext", JSONArray().put(JSONObject().apply {
                        put("address", node.host)
                        put("port", node.port)
                        put("users", JSONArray().put(JSONObject().apply {
                            put("id", node.uuidOrUser)
                            put("encryption", "none")
                            if (node.flow.isNotBlank()) {
                                put("flow", node.flow)
                            }
                        }))
                    }))
                })
                outbound.put("streamSettings", buildStreamSettings(node, dialerProxyTag))
            }

            NodeProtocol.TROJAN -> {
                outbound.put("protocol", "trojan")
                outbound.put("settings", JSONObject().apply {
                    put("servers", JSONArray().put(JSONObject().apply {
                        put("address", node.host)
                        put("port", node.port)
                        put("password", node.password.ifEmpty { node.uuidOrUser })
                    }))
                })
                outbound.put("streamSettings", buildStreamSettings(node, dialerProxyTag))
            }

            NodeProtocol.VMESS -> {
                outbound.put("protocol", "vmess")
                outbound.put("settings", JSONObject().apply {
                    put("vnext", JSONArray().put(JSONObject().apply {
                        put("address", node.host)
                        put("port", node.port)
                        put("users", JSONArray().put(JSONObject().apply {
                            put("id", node.uuidOrUser)
                            put("alterId", 0)
                            put("security", "auto")
                        }))
                    }))
                })
                outbound.put("streamSettings", buildStreamSettings(node, dialerProxyTag))
            }

            NodeProtocol.SOCKS5 -> {
                outbound.put("protocol", "socks")
                outbound.put("settings", JSONObject().apply {
                    put("servers", JSONArray().put(JSONObject().apply {
                        put("address", node.host)
                        put("port", node.port)
                        if (node.uuidOrUser.isNotBlank()) {
                            put("users", JSONArray().put(JSONObject().apply {
                                put("user", node.uuidOrUser)
                                put("pass", node.password)
                            }))
                        }
                    }))
                })
                if (!dialerProxyTag.isNullOrBlank()) {
                    outbound.put("streamSettings", JSONObject().apply {
                        put("sockopt", JSONObject().apply {
                            put("dialerProxy", dialerProxyTag)
                        })
                    })
                }
            }

            NodeProtocol.HTTP -> {
                outbound.put("protocol", "http")
                outbound.put("settings", JSONObject().apply {
                    put("servers", JSONArray().put(JSONObject().apply {
                        put("address", node.host)
                        put("port", node.port)
                        if (node.uuidOrUser.isNotBlank()) {
                            put("users", JSONArray().put(JSONObject().apply {
                                put("user", node.uuidOrUser)
                                put("pass", node.password)
                            }))
                        }
                    }))
                })
                if (node.tls || !dialerProxyTag.isNullOrBlank()) {
                    outbound.put("streamSettings", JSONObject().apply {
                        put("network", "tcp")
                        if (node.tls) {
                            put("security", "tls")
                            put("tlsSettings", JSONObject().apply {
                                put("serverName", node.sni.ifBlank { node.host })
                                put("fingerprint", node.fingerprint.ifBlank { "chrome" })
                            })
                        }
                        if (!dialerProxyTag.isNullOrBlank()) {
                            put("sockopt", JSONObject().apply {
                                put("dialerProxy", dialerProxyTag)
                            })
                        }
                    })
                }
            }
        }

        return outbound
    }

    private fun buildStreamSettings(node: ProxyNode, dialerProxyTag: String? = null): JSONObject {
        return JSONObject().apply {
            val net = node.transport.lowercase()
            put("network", net)
            when {
                node.reality -> {
                    put("security", "reality")
                    put("realitySettings", JSONObject().apply {
                        put("serverName", node.sni.ifBlank { node.host })
                        put("fingerprint", node.fingerprint.ifBlank { "chrome" })
                        put("publicKey", node.publicKey)
                        put("shortId", node.shortId)
                        if (node.spiderX.isNotBlank()) {
                            put("spiderX", node.spiderX)
                        }
                    })
                }
                node.tls -> {
                    put("security", "tls")
                    // Pitfall #1: NEVER include "allowInsecure" in Xray v26!
                    put("tlsSettings", JSONObject().apply {
                        val serverName = node.sni.ifBlank { node.wsHost.ifBlank { node.host } }
                        if (serverName.isNotBlank()) {
                            put("serverName", serverName)
                        }
                        put("fingerprint", node.fingerprint.ifBlank { "chrome" })
                    })
                }
                else -> {
                    put("security", "none")
                }
            }

            when (net) {
                "ws" -> {
                    put("wsSettings", JSONObject().apply {
                        put("path", node.wsPath.ifBlank { "/" })
                        val h = node.wsHost.ifBlank { node.sni }
                        if (h.isNotBlank()) {
                            put("headers", JSONObject().apply {
                                put("Host", h)
                            })
                        }
                    })
                }
                "grpc" -> {
                    put("grpcSettings", JSONObject().apply {
                        put("serviceName", node.wsPath.trimStart('/'))
                    })
                }
                "httpupgrade" -> {
                    put("httpupgradeSettings", JSONObject().apply {
                        put("path", node.wsPath.ifBlank { "/" })
                        val h = node.wsHost.ifBlank { node.sni }
                        if (h.isNotBlank()) put("host", h)
                    })
                }
                "xhttp", "splithttp" -> {
                    put("network", "xhttp")
                    put("xhttpSettings", JSONObject().apply {
                        put("path", node.wsPath.ifBlank { "/" })
                        val h = node.wsHost.ifBlank { node.sni }
                        if (h.isNotBlank()) put("host", h)
                    })
                }
            }

            // China Unicom/Mobile/Telecom 5G CGNAT & IPv4 stability tuning + optional Bootstrap dialerProxy
            put("sockopt", JSONObject().apply {
                put("tcpKeepAliveInterval", 30)
                put("tcpFastOpen", false)
                put("domainStrategy", "UseIPv4")
                if (!dialerProxyTag.isNullOrBlank()) {
                    put("dialerProxy", dialerProxyTag)
                }
            })
        }
    }

    /**
     * Validates host against Pitfall #4 fake/loopback/LAN IP blacklists.
     */
    fun isValidPublicHost(rawHost: String): Boolean {
        val h = rawHost.trim().trim('[', ']').lowercase()
        if (h.isBlank() || h == "localhost" || h == "::1" || h.endsWith(".local")) return false
        val ipv4Parts = h.split('.')
        if (ipv4Parts.size == 4 && ipv4Parts.all { it.toIntOrNull() in 0..255 }) {
            val a = ipv4Parts[0].toInt()
            val b = ipv4Parts[1].toInt()
            if (a == 0 || a == 10 || a == 127) return false
            if (a == 169 && b == 254) return false
            if (a == 172 && b in 16..31) return false
            if (a == 192 && b == 168) return false
            if (a >= 224) return false
        }
        return true
    }

    fun parseNodeUri(
        rawLine: String,
        fallbackRegion: RegionCode? = null,
        isPrivate: Boolean = false,
        sourceTag: String = "pool"
    ): ProxyNode? {
        val line = rawLine.trim()
        if (line.isBlank() || line.startsWith("#")) return null
        val lower = line.lowercase()
        // Pitfall #4: Filter out legacy unreliable SS and SOCKS4 nodes
        if (lower.startsWith("ss://") || lower.startsWith("ssr://") || lower.startsWith("socks4://")) {
            return null
        }

        return runCatching {
            when {
                lower.startsWith("hy2://") || lower.startsWith("hysteria2://") ->
                    parseHysteria2(line, fallbackRegion, isPrivate, sourceTag)
                lower.startsWith("vless://") -> parseVlessOrTrojan(line, NodeProtocol.VLESS, fallbackRegion, isPrivate, sourceTag)
                lower.startsWith("trojan://") -> parseVlessOrTrojan(line, NodeProtocol.TROJAN, fallbackRegion, isPrivate, sourceTag)
                lower.startsWith("vmess://") -> parseVmess(line, fallbackRegion, isPrivate, sourceTag)
                // Public SOCKS5/HTTP proxies cannot pass domestic 5G + Google VPN TLS provisioning;
                // block them completely for public/cached pools and only allow explicit private user entries.
                isPrivate && (lower.startsWith("socks5://") || lower.startsWith("socks://")) ->
                    parseSimpleProxy(line, NodeProtocol.SOCKS5, false, fallbackRegion, true, sourceTag)
                isPrivate && (lower.startsWith("http://") || lower.startsWith("https://")) -> {
                    val hostOnly = runCatching { Uri.parse(line).host.orEmpty() }.getOrDefault("")
                    val isDomain = hostOnly.any { it.isLetter() }
                    parseSimpleProxy(line, NodeProtocol.HTTP, tls = lower.startsWith("https://") && isDomain, fallbackRegion, true, sourceTag)
                }
                else -> null
            }
        }.getOrNull()
    }

    fun withPinnedCertSha256(rawUri: String, sha256: String): String {
        val cleanHex = sha256.trim().replace(":", "").lowercase()
        if (cleanHex.length != 64 || rawUri.isBlank()) return rawUri
        if (rawUri.contains("pinSHA256=", ignoreCase = true) ||
            rawUri.contains("pinnedPeerCertSha256=", ignoreCase = true)
        ) return rawUri
        val hashIdx = rawUri.indexOf('#')
        val base = if (hashIdx >= 0) rawUri.substring(0, hashIdx) else rawUri
        val frag = if (hashIdx >= 0) rawUri.substring(hashIdx) else ""
        val sep = if (base.contains('?')) "&" else "?"
        return "${base}${sep}pinSHA256=$cleanHex$frag"
    }

    private fun isIpLiteral(value: String): Boolean {
        val h = value.trim().trim('[', ']')
        if (h.contains(':')) return true // IPv6
        val parts = h.split('.')
        return parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }
    }

    private fun sanitizeServerName(rawSni: String): String {
        var s = rawSni.trim()
        if (s.isBlank()) return ""
        repeat(4) {
            val decoded = runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)
            if (decoded == s) return@repeat
            s = decoded
        }
        s = s.trim()
            .removePrefix("https://")
            .removePrefix("http://")
            .substringBefore(',')
            .substringBefore('/')
            .substringBefore(' ')
            .substringBefore(';')
            .trim()
        if (s.isBlank() || s.equals("off", true) || s.equals("none", true) || s.equals("https:", true) || s.equals("http:", true)) {
            return ""
        }
        if (s.contains(':') || !s.contains('.')) return ""
        if (!Regex("""^[A-Za-z0-9.-]+$""").matches(s)) return ""
        return s
    }

    private fun parseHysteria2(
        uriStr: String,
        fallbackRegion: RegionCode?,
        isPrivate: Boolean,
        sourceTag: String
    ): ProxyNode? {
        val cleanUriStr = uriStr.replace("&amp;", "&")
        val uri = Uri.parse(cleanUriStr)
        val host = uri.host?.trim().orEmpty()
        var port = uri.port
        if (port !in 1..65535) {
            val mport = uri.getQueryParameter("mport").orEmpty()
            port = mport.substringBefore(',').substringBefore('-').toIntOrNull() ?: 443
        }
        val rawUserInfo = uri.userInfo?.trim().orEmpty()
        val auth = runCatching { URLDecoder.decode(rawUserInfo, "UTF-8") }.getOrDefault(rawUserInfo)
        if (!isValidPublicHost(host) || port !in 1..65535 || auth.isBlank()) return null

        val remark = uri.fragment?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }.orEmpty()
        val region = fallbackRegion ?: detectRegionFromText(remark.ifBlank { host }) ?: return null

        val obfs = uri.getQueryParameter("obfs")?.trim()?.lowercase().orEmpty()
        val obfsPassword = uri.getQueryParameter("obfs-password")
            ?: uri.getQueryParameter("obfsPassword")
            ?: ""
        if (obfs.isNotBlank() && obfs != "salamander") return null
        if (obfs == "salamander" && obfsPassword.isBlank()) return null

        val sni = sanitizeServerName(uri.getQueryParameter("sni").orEmpty())
        val pinRaw = (uri.getQueryParameter("pinSHA256")
            ?: uri.getQueryParameter("pinsha256")
            ?: uri.getQueryParameter("pinnedPeerCertSha256")
            ?: "").trim().replace(":", "").lowercase()
        val pinnedSha256 = if (pinRaw.length == 64 && Regex("^[0-9a-f]+$").matches(pinRaw)) pinRaw else ""

        val insecureParam = uri.getQueryParameter("insecure") ?: uri.getQueryParameter("allowInsecure")
        val allowInsecure = insecureParam == "1" ||
            insecureParam.equals("true", ignoreCase = true) ||
            isIpLiteral(sni.ifBlank { host })

        val cleanName = if (remark.isBlank() || remark.startsWith("hysteria2-", true) || remark.startsWith("hy2-", true)) {
            "${region.cnName} HY2 · ${host.take(18)}"
        } else remark

        return ProxyNode(
            id = "${region.code}-HY2-$host:$port-${auth.take(6)}",
            region = region,
            name = cleanName,
            protocol = NodeProtocol.HYSTERIA2,
            host = host,
            port = port,
            password = auth,
            sni = sni,
            transport = "hysteria",
            tls = true,
            obfs = obfs,
            obfsPassword = obfsPassword,
            pinnedCertSha256 = pinnedSha256,
            allowInsecure = allowInsecure,
            rawUri = cleanUriStr,
            isPrivate = isPrivate,
            sourceTag = sourceTag
        )
    }

    private fun parseVlessOrTrojan(
        uriStr: String,
        protocol: NodeProtocol,
        fallbackRegion: RegionCode?,
        isPrivate: Boolean,
        sourceTag: String
    ): ProxyNode? {
        val cleanUriStr = uriStr.replace("&amp;", "&")
        val uri = Uri.parse(cleanUriStr)
        val host = uri.host?.trim().orEmpty()
        val port = uri.port
        val userInfo = uri.userInfo?.trim().orEmpty()
        if (!isValidPublicHost(host) || port !in 1..65535 || userInfo.isBlank()) return null

        val remark = uri.fragment?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }.orEmpty()
        val region = fallbackRegion ?: detectRegionFromText(remark.ifBlank { host }) ?: return null

        val security = uri.getQueryParameter("security")?.lowercase().orEmpty()
        val isReality = security == "reality"
        val pbk = uri.getQueryParameter("pbk").orEmpty()
        val sid = uri.getQueryParameter("sid").orEmpty()
        val spx = uri.getQueryParameter("spx").orEmpty()
        val flow = uri.getQueryParameter("flow").orEmpty()
        if (isReality && pbk.isBlank()) return null

        val allowInsecureParam = uri.getQueryParameter("allowInsecure") ?: uri.getQueryParameter("insecure")
        if (!isReality && (allowInsecureParam == "1" || allowInsecureParam?.equals("true", true) == true)) {
            // Skip broken self-signed certs since Xray v26 removed allowInsecure
            return null
        }

        val tls = !isReality && (security == "tls" || protocol == NodeProtocol.TROJAN || port == 443)
        val rawTransport = uri.getQueryParameter("type")?.lowercase()?.ifBlank { "tcp" } ?: "tcp"
        val transport = if (rawTransport == "raw" || rawTransport == "none") "tcp" else rawTransport
        if (transport !in listOf("tcp", "ws", "grpc", "httpupgrade", "xhttp", "splithttp")) return null
        // Xray-core does NOT support ws + reality (sing-box only); reject so Wave 1 slots aren't wasted!
        if (isReality && transport == "ws") return null

        val sni = uri.getQueryParameter("sni").orEmpty()
        val wsHost = uri.getQueryParameter("host").orEmpty()
        val wsPath = uri.getQueryParameter("path") ?: uri.getQueryParameter("serviceName") ?: "/"
        val fp = uri.getQueryParameter("fp")?.ifBlank { "chrome" } ?: "chrome"

        val cleanName = if (remark.isBlank() || remark.startsWith("vless-") || remark.startsWith("trojan-")) {
            "${region.cnName} ${if (isReality) "REALITY" else protocol.label} · ${host.take(18)}"
        } else remark

        return ProxyNode(
            id = "${region.code}-${protocol.name}-$host:$port-${userInfo.take(6)}",
            region = region,
            name = cleanName,
            protocol = protocol,
            host = host,
            port = port,
            uuidOrUser = if (protocol == NodeProtocol.VLESS) userInfo else "",
            password = if (protocol == NodeProtocol.TROJAN) userInfo else "",
            sni = sni,
            wsHost = wsHost,
            wsPath = wsPath,
            transport = transport,
            tls = tls,
            reality = isReality,
            publicKey = pbk,
            shortId = sid,
            spiderX = spx,
            flow = if (protocol == NodeProtocol.VLESS) flow else "",
            fingerprint = fp,
            rawUri = uriStr,
            isPrivate = isPrivate,
            sourceTag = sourceTag
        )
    }

    private fun parseVmess(
        uriStr: String,
        fallbackRegion: RegionCode?,
        isPrivate: Boolean,
        sourceTag: String
    ): ProxyNode? {
        val b64 = uriStr.removePrefix("vmess://").removePrefix("VMESS://").trim()
        val decoded = String(Base64.decode(b64, Base64.DEFAULT or Base64.URL_SAFE))
        val json = JSONObject(decoded)
        val host = json.optString("add").trim()
        val port = json.optString("port").toIntOrNull() ?: json.optInt("port", -1)
        val uuid = json.optString("id").trim()
        if (!isValidPublicHost(host) || port !in 1..65535 || uuid.isBlank()) return null

        val remark = json.optString("ps")
        val region = fallbackRegion ?: detectRegionFromText(remark.ifBlank { host }) ?: return null
        val rawNet = json.optString("net", "tcp").trim().lowercase()
        val net = if (rawNet.isBlank() || rawNet == "none" || rawNet == "raw") "tcp" else rawNet
        if (net !in listOf("tcp", "ws", "grpc", "httpupgrade", "xhttp")) return null
        val tls = json.optString("tls").equals("tls", ignoreCase = true)
        val sni = json.optString("sni")
        val wsHost = json.optString("host")
        val wsPath = json.optString("path", "/")

        return ProxyNode(
            id = "${region.code}-VMESS-$host:$port-${uuid.take(6)}",
            region = region,
            name = remark.ifBlank { "${region.cnName} VMess ($host)" },
            protocol = NodeProtocol.VMESS,
            host = host,
            port = port,
            uuidOrUser = uuid,
            sni = sni,
            wsHost = wsHost,
            wsPath = wsPath,
            transport = net,
            tls = tls,
            rawUri = uriStr,
            isPrivate = isPrivate,
            sourceTag = sourceTag
        )
    }

    private fun parseSimpleProxy(
        uriStr: String,
        protocol: NodeProtocol,
        tls: Boolean,
        fallbackRegion: RegionCode?,
        isPrivate: Boolean,
        sourceTag: String
    ): ProxyNode? {
        val uri = Uri.parse(uriStr)
        val host = uri.host?.trim().orEmpty()
        val port = uri.port
        if (!isValidPublicHost(host) || port !in 1..65535) return null

        val remark = uri.fragment?.let { runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it) }.orEmpty()
        val region = fallbackRegion ?: detectRegionFromText("$remark $host") ?: return null

        val userParts = uri.userInfo?.split(':', limit = 2)
        val user = userParts?.getOrNull(0).orEmpty()
        val pass = userParts?.getOrNull(1).orEmpty()

        return ProxyNode(
            id = "${region.code}-${protocol.name}-$host:$port",
            region = region,
            name = remark.ifBlank { "${region.cnName} ${protocol.label} · $host:$port" },
            protocol = protocol,
            host = host,
            port = port,
            uuidOrUser = user,
            password = pass,
            tls = tls,
            rawUri = uriStr,
            isPrivate = isPrivate,
            sourceTag = sourceTag
        )
    }

    fun detectRegionFromText(text: String): RegionCode? {
        val upper = text.uppercase()
        // Explicitly reject other countries first so DE/NL/UK/FR/HK/KR/RU/CA/AU/UA nodes
        // NEVER get misclassified into US/IN/TR/TW/JP/SG!
        val nonTargetMarkers = listOf(
            "🇩🇪", "德国", "德國", "GERMANY", "FRANKFURT",
            "🇬🇧", "英国", "英國", "UNITED KINGDOM", "LONDON",
            "🇫🇷", "法国", "法國", "FRANCE", "PARIS",
            "🇳🇱", "荷兰", "荷蘭", "NETHERLANDS", "AMSTERDAM",
            "🇷🇺", "俄罗斯", "俄羅斯", "RUSSIA", "MOSCOW",
            "🇭🇰", "香港", "HONG KONG", "HONGKONG",
            "🇰🇷", "韩国", "韓國", "KOREA", "SEOUL",
            "🇨🇦", "加拿大", "CANADA", "TORONTO",
            "🇦🇺", "澳大利亚", "澳洲", "AUSTRALIA", "SYDNEY",
            "🇺🇦", "乌克兰", "烏克蘭", "UKRAINE",
            "🇵🇱", "波兰", "POLAND", "🇮🇹", "意大利", "ITALY",
            "🇪🇸", "西班牙", "SPAIN", "🇸🇪", "瑞典", "SWEDEN",
            "🇨🇭", "瑞士", "SWITZERLAND", "🇫🇮", "芬兰", "FINLAND"
        )
        if (nonTargetMarkers.any { upper.contains(it) }) return null

        return when {
            upper.contains("🇯🇵") || upper.contains("日本") || upper.contains("TOKYO") || upper.contains("OSAKA") ||
                Regex("""\b(JP|JPN|JAPAN|NRT|KIX|TYO)\b""").containsMatchIn(upper) -> RegionCode.JP
            upper.contains("🇹🇼") || upper.contains("台湾") || upper.contains("台灣") || upper.contains("TAIPEI") ||
                Regex("""\b(TW|TWN|TAIWAN|TPE)\b""").containsMatchIn(upper) -> RegionCode.TW
            upper.contains("🇸🇬") || upper.contains("新加坡") || upper.contains("狮城") || upper.contains("SINGAPORE") ||
                Regex("""\b(SG|SGP|SIN)\b""").containsMatchIn(upper) -> RegionCode.SG
            upper.contains("🇮🇳") || upper.contains("印度") || upper.contains("MUMBAI") || upper.contains("INDIA") ||
                Regex("""\b(IND|BOM|DEL)\b""").containsMatchIn(upper) -> RegionCode.IN
            upper.contains("🇹🇷") || upper.contains("土耳其") || upper.contains("ISTANBUL") || upper.contains("TURKEY") ||
                Regex("""\b(TR|TUR|IST)\b""").containsMatchIn(upper) -> RegionCode.TR
            upper.contains("🇺🇸") || upper.contains("美国") || upper.contains("美國") || upper.contains("LOS ANGELES") ||
                upper.contains("SAN JOSE") || upper.contains("SEATTLE") || upper.contains("UNITED STATES") ||
                Regex("""\b(US|USA|LAX|SJC|SEA|NYC|ORD|IAD)\b""").containsMatchIn(upper) -> RegionCode.US
            else -> null
        }
    }
}
