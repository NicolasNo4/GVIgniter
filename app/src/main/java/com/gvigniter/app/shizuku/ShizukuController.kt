package com.gvigniter.app.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import com.gvigniter.app.BuildConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import java.io.File
import java.util.concurrent.TimeUnit

enum class ShizukuStatus(private val shizukuLabel: String, private val rootLabel: String) {
    READY("Shizuku 已就绪", "Root 已就绪"),
    UNAUTHORIZED("待授权 Shizuku", "待授权 Root"),
    NOT_RUNNING("Shizuku 未运行", "Root 未就绪"),
    NOT_INSTALLED("未安装 Shizuku", "未检测到 Root");

    val label: String
        get() = if (BuildConfig.IS_ROOT_EDITION) rootLabel else shizukuLabel
}

class ShizukuController(private val context: Context) {

    companion object {
        const val WILDLIFE_PKG = "com.google.android.apps.privacy.wildlife"
        private val SHIZUKU_PACKAGES = listOf(
            "moe.shizuku.privileged.api",
            "af.shizuku.plus.api"
        )
        private const val REQ_CODE_PERMISSION = 2026
    }

    private val _status = MutableStateFlow(ShizukuStatus.NOT_RUNNING)
    val status: StateFlow<ShizukuStatus> = _status.asStateFlow()

    @Volatile
    private var shellService: IShellService? = null
    @Volatile
    private var suSupportsShellUid: Boolean? = null
    private val bindMutex = Mutex()
    private var pendingBind: CompletableDeferred<IShellService?>? = null

    private val userServiceArgs = Shizuku.UserServiceArgs(
        ComponentName(context.packageName, ShellUserService::class.java.name)
    )
        .daemon(false)
        .processNameSuffix("shell_worker")
        .debuggable(BuildConfig.DEBUG)
        .version(BuildConfig.VERSION_CODE)

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val bound = if (service != null && service.pingBinder()) {
                IShellService.Stub.asInterface(service)
            } else null
            shellService = bound
            pendingBind?.complete(bound)
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            shellService = null
        }
    }

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refreshStatus()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        shellService = null
        refreshStatus()
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
            if (requestCode == REQ_CODE_PERMISSION) {
                refreshStatus()
                if (grantResult == PackageManager.PERMISSION_GRANTED) {
                    // Warm up binder asynchronously
                }
            }
        }

    fun registerListeners() {
        if (BuildConfig.IS_ROOT_EDITION) {
            refreshStatus()
            return
        }
        Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
        Shizuku.addBinderDeadListener(binderDeadListener)
        Shizuku.addRequestPermissionResultListener(permissionResultListener)
        refreshStatus()
    }

    fun unregisterListeners() {
        if (BuildConfig.IS_ROOT_EDITION) return
        runCatching {
            Shizuku.removeBinderReceivedListener(binderReceivedListener)
            Shizuku.removeBinderDeadListener(binderDeadListener)
            Shizuku.removeRequestPermissionResultListener(permissionResultListener)
            if (shellService != null) {
                Shizuku.unbindUserService(userServiceArgs, serviceConnection, true)
                shellService = null
            }
        }
    }

    private fun hasSuBinary(): Boolean {
        val paths = listOf(
            "/system/bin/su",
            "/system/xbin/su",
            "/sbin/su",
            "/su/bin/su",
            "/debug_ramdisk/su",
            "/data/adb/ksu/bin/su",
            "/data/adb/ap/bin/su",
            "/data/adb/magisk/su"
        )
        return paths.any { File(it).exists() }
    }

    private fun buildCleanShellProcess(args: List<String>): ProcessBuilder {
        return ProcessBuilder(args).apply {
            redirectErrorStream(true)
            val env = environment()
            // Strip app-inherited ART/linker paths so `am`, `pm`, `settings`, `uiautomator`
            // never load com.gvigniter.app's private TMPDIR / LD_LIBRARY_PATH under su.
            env.remove("LD_LIBRARY_PATH")
            env.remove("CLASSPATH")
            env["HOME"] = "/data/local/tmp"
            env["TMPDIR"] = "/data/local/tmp"
            env["PATH"] = "/product/bin:/apex/com.android.runtime/bin:/apex/com.android.art/bin:/system_ext/bin:/system/bin:/system/xbin:/odm/bin:/vendor/bin"
        }
    }

    private fun execSuSync(
        cmd: String,
        timeoutSec: Long = 20L,
        preferShellUid: Boolean = false
    ): Pair<Int, String> {
        val args = if (preferShellUid && suSupportsShellUid == true) {
            listOf("su", "2000", "-c", cmd)
        } else {
            listOf("su", "-c", cmd)
        }
        val proc = buildCleanShellProcess(args).start()
        runCatching { proc.outputStream.close() }
        val outBuf = StringBuilder()
        val readerThread = Thread {
            runCatching {
                proc.inputStream.bufferedReader().use { reader ->
                    var line: String?
                    while (reader.readLine().also { line = it } != null) {
                        outBuf.appendLine(line)
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }
        val finished = proc.waitFor(timeoutSec, TimeUnit.SECONDS)
        if (!finished) {
            proc.destroyForcibly()
            readerThread.join(500L)
            return -1 to outBuf.toString().trim()
        }
        readerThread.join(1500L)
        return proc.exitValue() to outBuf.toString().trim()
    }

    fun isShizukuInstalled(): Boolean {
        val pm = context.packageManager
        return SHIZUKU_PACKAGES.any { pkg ->
            runCatching {
                pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
                true
            }.getOrDefault(false)
        }
    }

    fun isWildlifeInstalled(): Boolean {
        return runCatching {
            context.packageManager.getPackageInfo(
                WILDLIFE_PKG,
                PackageManager.PackageInfoFlags.of(0)
            )
            true
        }.getOrDefault(false)
    }

    fun refreshStatus(): ShizukuStatus {
        if (BuildConfig.IS_ROOT_EDITION) {
            val next = runCatching {
                val (code, out) = execSuSync("id", timeoutSec = 4L, preferShellUid = false)
                when {
                    code == 0 && out.contains("uid=0") -> {
                        if (suSupportsShellUid == null) {
                            val (sCode, sOut) = runCatching {
                                val p = buildCleanShellProcess(listOf("su", "2000", "-c", "id")).start()
                                runCatching { p.outputStream.close() }
                                val txt = p.inputStream.bufferedReader().use { it.readText() }
                                val ok = p.waitFor(3L, TimeUnit.SECONDS)
                                if (!ok) {
                                    p.destroyForcibly()
                                    -1 to ""
                                } else p.exitValue() to txt
                            }.getOrDefault(-1 to "")
                            suSupportsShellUid = (sCode == 0 && sOut.contains("uid=2000"))
                        }
                        ShizukuStatus.READY
                    }
                    hasSuBinary() -> ShizukuStatus.UNAUTHORIZED
                    else -> ShizukuStatus.NOT_INSTALLED
                }
            }.getOrElse {
                if (hasSuBinary()) ShizukuStatus.UNAUTHORIZED else ShizukuStatus.NOT_INSTALLED
            }
            _status.value = next
            return next
        }
        val next = try {
            if (!Shizuku.pingBinder()) {
                if (isShizukuInstalled()) ShizukuStatus.NOT_RUNNING else ShizukuStatus.NOT_INSTALLED
            } else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
                ShizukuStatus.READY
            } else {
                ShizukuStatus.UNAUTHORIZED
            }
        } catch (_: Throwable) {
            if (isShizukuInstalled()) ShizukuStatus.NOT_RUNNING else ShizukuStatus.NOT_INSTALLED
        }
        _status.value = next
        return next
    }

    fun requestPermissionIfNeeded() {
        if (BuildConfig.IS_ROOT_EDITION) {
            // Trigger Magisk / KernelSU / APatch superuser prompt asynchronously
            Thread { refreshStatus() }.start()
            return
        }
        try {
            if (Shizuku.pingBinder() &&
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED &&
                !Shizuku.shouldShowRequestPermissionRationale()
            ) {
                Shizuku.requestPermission(REQ_CODE_PERMISSION)
            } else if (Shizuku.pingBinder() &&
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED
            ) {
                Shizuku.requestPermission(REQ_CODE_PERMISSION)
            }
        } catch (_: Throwable) {
        }
    }

    private suspend fun ensureService(): IShellService? = bindMutex.withLock {
        val existing = shellService
        if (existing != null && existing.asBinder().pingBinder()) {
            return existing
        }
        if (refreshStatus() != ShizukuStatus.READY) return null
        val deferred = CompletableDeferred<IShellService?>()
        pendingBind = deferred
        withContext(Dispatchers.Main) {
            Shizuku.bindUserService(userServiceArgs, serviceConnection)
        }
        return withTimeoutOrNull(6000L) { deferred.await() }
    }

    suspend fun exec(cmd: String): Result<String> = withContext(Dispatchers.IO) {
        if (BuildConfig.IS_ROOT_EDITION) {
            return@withContext runCatching {
                // Drop to uid=2000 (shell) when supported so am/pm/settings/uiautomator execute
                // with the exact same UID & SELinux behavior as Shizuku (prevents Android 17 wildlife crashes).
                val (code, out) = execSuSync(cmd, timeoutSec = 25L, preferShellUid = true)
                if (code != 0 && out.isBlank()) {
                    throw IllegalStateException("Root su 执行失败 (exit=$code)，请在 Magisk / KernelSU 中授予 Root 权限")
                }
                out
            }
        }
        val svc = ensureService()
            ?: return@withContext Result.failure(IllegalStateException("Shizuku UserService 未就绪，请检查 Shizuku 授权"))
        runCatching { svc.execCommand(cmd) }
    }

    /**
     * Sets system global HTTP proxy to 127.0.0.1:[port] with a token-guarded 110-second self-cleaning
     * watchdog. Using a unique session token file prevents an older watchdog from a previous ignition
     * from waking up mid-session and wiping a newer ignition's active proxy!
     */
    suspend fun applyGlobalProxyWithWatchdog(port: Int): Result<Unit> {
        val token = "${System.currentTimeMillis()}_${port}"
        val cmd = """
            echo "$token" > /data/local/tmp/gv_proxy_token
            settings --user 0 put global http_proxy 127.0.0.1:$port
            settings --user 0 put global global_http_proxy_host 127.0.0.1
            settings --user 0 put global global_http_proxy_port $port
            settings --user 0 put global global_http_proxy_exclusion_list 127.0.0.1,localhost,::1
            nohup sh -c 'sleep 110; TOK=$(cat /data/local/tmp/gv_proxy_token 2>/dev/null); if [ "${'$'}TOK" = "$token" ]; then rm -f /data/local/tmp/gv_proxy_token; settings --user 0 put global http_proxy :0; settings --user 0 delete global global_http_proxy_host >/dev/null 2>&1; settings --user 0 delete global global_http_proxy_port >/dev/null 2>&1; settings --user 0 delete global global_http_proxy_exclusion_list >/dev/null 2>&1; fi' </dev/null >/dev/null 2>&1 &
            settings --user 0 get global http_proxy
        """.trimIndent()
        return exec(cmd).mapCatching { out ->
            if (!out.contains("127.0.0.1:$port")) {
                throw IllegalStateException("写入全局代理失败: $out")
            }
        }
    }

    suspend fun clearGlobalProxy() {
        exec(
            """
            rm -f /data/local/tmp/gv_proxy_token
            settings --user 0 put global http_proxy :0
            settings --user 0 delete global global_http_proxy_host >/dev/null 2>&1 || true
            settings --user 0 delete global global_http_proxy_port >/dev/null 2>&1 || true
            settings --user 0 delete global global_http_proxy_exclusion_list >/dev/null 2>&1 || true
            """.trimIndent()
        )
    }

    /**
     * Dynamically discovers Wildlife's Quick Settings TileService via PackageManager service query
     * (never hardcoding component class names).
     */
    suspend fun discoverWildlifeTileComponent(): String? {
        val out = exec("cmd package query-services -a android.service.quicksettings.action.QS_TILE")
            .getOrNull().orEmpty()
        fun toShort(pkg: String, cls: String): String {
            val shortCls = if (cls.startsWith("$pkg.")) cls.removePrefix(pkg) else cls
            return "$pkg/$shortCls"
        }
        val slashRegex = Regex("""(com\.google\.android\.apps\.privacy\.wildlife)/([A-Za-z0-9_.$]+)""")
        slashRegex.find(out)?.let { m ->
            return toShort(m.groupValues[1], m.groupValues[2])
        }
        val nameRegex = Regex("""name=(com\.google\.android\.apps\.privacy\.wildlife\.[A-Za-z0-9_.$]*TileService[A-Za-z0-9_.$]*)""")
        return nameRegex.find(out)?.groupValues?.getOrNull(1)?.let { cls -> toShort(WILDLIFE_PKG, cls) }
    }

    suspend fun isWildlifeVpnConnected(): Boolean {
        // API 37 (Android 17): dumpsys vpn_management reports the platform IKEv2 profile as
        // "0: [Legacy VPN] / Active package name: [Legacy VPN] / Active vpn type: -1",
        // NOT as Active package name: com.google.android.apps.privacy.wildlife / vpn type: 2.
        // The old check therefore never matched and every ignition timed out. Detect the real
        // IKEv2 state via the ipsec* interface plus the most recent IKE/Runner event instead.
        val out = exec(
            """
            ip -4 addr show 2>/dev/null | grep -E "ipsec[0-9]+" || true
            dumpsys vpn_management 2>/dev/null | grep -E '\[IKE\] Start|\[VPNRunner\] Disconnect runner' | head -n 2 || true
            """.trimIndent()
        ).getOrNull().orEmpty()
        if (out.contains("ipsec")) return true
        // mEventChanges is printed "most recent first", so the first matched line wins.
        return out.lines().firstOrNull { it.isNotBlank() }?.contains("[IKE] Start") == true
    }

    /**
     * Direct, ultra-fast Google VPN ignition (no QS tile):
     * 1. Jump to Wildlife MainSettingsActivity.
     * 2. Immediately handle errorState=4 self-heal / Onboarding Opt-In / switch_widget / Resume button.
     * 3. IMMEDIATELY return to GV Igniter foreground so Android 17 never freezes/throttles our
     *    local Xray pre-hop proxy (127.0.0.1:10809) while Wildlife completes IKEv2 provisioning!
     */
    suspend fun igniteWildlifeFreshSession(
        onLog: (String) -> Unit
    ): Result<Unit> {
        val sdk = Build.VERSION.SDK_INT
        onLog("系统 API $sdk · 极速跳转开启 Google VPN 并立即切回前台...")

        val uiScript = """
            COMP=${'$'}(cmd package resolve-activity --user 0 --brief -a com.android.settings.action.wildlife 2>/dev/null | tail -n 1)
            if [ -z "${'$'}COMP" ]; then COMP="$WILDLIFE_PKG/.settings.settingsui.MainSettingsActivity"; fi
            am start --user 0 -n ${'$'}COMP >/dev/null 2>&1
            sleep 0.55
            pkill -f uiautomator >/dev/null 2>&1 || true
            rm -f /data/local/tmp/gv_ig1.xml
            uiautomator dump /data/local/tmp/gv_ig1.xml >/dev/null 2>&1

            # Case A: True errorState=4 ("您所在的地点不支持 Google VPN" / "不可用" with NO switch)
            # Never pm clear if a Retry/Resume button or switch_widget is already available!
            if grep -q 'error_action_button' /data/local/tmp/gv_ig1.xml 2>/dev/null && ! grep -qE 'resource-id="android:id/switch_widget"|class="android.widget.Switch"' /data/local/tmp/gv_ig1.xml 2>/dev/null; then
              ERR_BTN=${'$'}(cat /data/local/tmp/gv_ig1.xml | sed 's/></>\n</g' | grep 'error_action_button' | head -n 1)
              if echo "${'$'}ERR_BTN" | grep -qE '重试|Retry|恢复|Resume'; then
                EB=${'$'}(echo "${'$'}ERR_BTN" | sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p')
                set -- ${'$'}EB
                input tap ${'$'}(( (${'$'}1 + ${'$'}3) / 2 )) ${'$'}(( (${'$'}2 + ${'$'}4) / 2 ))
                sleep 0.25
                rm -f /data/local/tmp/gv_ig1.xml
                am start --user 0 -n ${context.packageName}/.MainActivity --activity-reorder-to-front --activity-single-top >/dev/null 2>&1
                echo "IGNITED_ERROR_RETRY"
                exit 0
              fi
              echo "HEALING_ERROR_STATE_4"
              pm clear --user 0 $WILDLIFE_PKG >/dev/null 2>&1
              sleep 0.4
              am start --user 0 -n ${'$'}COMP >/dev/null 2>&1
              # Poll up to 4.5s until Onboarding opt_in_button or switch_widget finishes rendering
              for _w in 1 2 3 4 5 6; do
                sleep 0.75
                rm -f /data/local/tmp/gv_ig1.xml
                uiautomator dump /data/local/tmp/gv_ig1.xml >/dev/null 2>&1
                if grep -qE 'opt_in_button|resource-id="android:id/switch_widget"|class="android.widget.Switch"' /data/local/tmp/gv_ig1.xml 2>/dev/null; then
                  break
                fi
              done
            fi

            # Case B: Onboarding Opt-In screen (opt_in_button stays fixed at bottom-right; avoid hammering uiautomator during Lottie animation)
            if grep -q 'opt_in_button' /data/local/tmp/gv_ig1.xml 2>/dev/null; then
              MOB=${'$'}(cat /data/local/tmp/gv_ig1.xml | sed 's/></>\n</g' | grep 'ignore_vpn_for_carrier_apps_toggle' | head -n 1)
              if echo "${'$'}MOB" | grep -q 'checked="false"'; then
                MB=${'$'}(echo "${'$'}MOB" | sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p')
                set -- ${'$'}MB
                input tap ${'$'}(( (${'$'}1 + ${'$'}3) / 2 )) ${'$'}(( (${'$'}2 + ${'$'}4) / 2 ))
                sleep 0.25
              fi
              OPT=${'$'}(cat /data/local/tmp/gv_ig1.xml | sed 's/></>\n</g' | grep 'resource-id="com.google.android.apps.privacy.wildlife:id/opt_in_button"' | head -n 1)
              OB=${'$'}(echo "${'$'}OPT" | sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p')
              if [ -n "${'$'}OB" ]; then
                set -- ${'$'}OB
                OX=${'$'}(( (${'$'}1 + ${'$'}3) / 2 ))
                OY=${'$'}(( (${'$'}2 + ${'$'}4) / 2 ))
                # Tap 1 ("更多/More") -> scroll, Tap 2 ("更多/使用 VPN"), then check once if a 3rd tap or VPN dialog is needed
                input tap ${'$'}OX ${'$'}OY
                sleep 0.45
                input tap ${'$'}OX ${'$'}OY
                sleep 0.55
                rm -f /data/local/tmp/gv_ig1.xml
                uiautomator dump /data/local/tmp/gv_ig1.xml >/dev/null 2>&1
                if grep -q 'opt_in_button' /data/local/tmp/gv_ig1.xml 2>/dev/null; then
                  input tap ${'$'}OX ${'$'}OY
                  sleep 0.55
                  rm -f /data/local/tmp/gv_ig1.xml
                  uiautomator dump /data/local/tmp/gv_ig1.xml >/dev/null 2>&1
                fi
              fi
              # Handle optional Android VPN permission confirmation dialog after fresh pm clear
              if grep -q 'android:id/button1' /data/local/tmp/gv_ig1.xml 2>/dev/null; then
                OKB=${'$'}(cat /data/local/tmp/gv_ig1.xml | sed 's/></>\n</g' | grep 'resource-id="android:id/button1"' | head -n 1)
                OKC=${'$'}(echo "${'$'}OKB" | sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p')
                if [ -n "${'$'}OKC" ]; then
                  set -- ${'$'}OKC
                  input tap ${'$'}(( (${'$'}1 + ${'$'}3) / 2 )) ${'$'}(( (${'$'}2 + ${'$'}4) / 2 ))
                  sleep 0.3
                fi
              fi
              rm -f /data/local/tmp/gv_ig1.xml /data/local/tmp/gv_ig2.xml
              am start --user 0 -n ${context.packageName}/.MainActivity --activity-reorder-to-front --activity-single-top >/dev/null 2>&1
              echo "IGNITED_ONBOARD_OPTIN"
              exit 0
            fi

            # Case C: Standard MainSettingsActivity Switch + Retry/Resume button
            RES=${'$'}(cat /data/local/tmp/gv_ig1.xml 2>/dev/null | sed 's/></>\n</g' | grep -E '立即恢复|Resume|text="重试"|text="Retry"' | head -n 1)
            SW=${'$'}(cat /data/local/tmp/gv_ig1.xml 2>/dev/null | sed 's/></>\n</g' | grep 'package="com.google.android.apps.privacy.wildlife"' | grep -E 'resource-id="android:id/switch_widget"|class="android.widget.Switch"' | head -n 1)
            if [ -n "${'$'}SW" ]; then
              BOUNDS=${'$'}(echo "${'$'}SW" | sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p')
              set -- ${'$'}BOUNDS
              CX=${'$'}(( (${'$'}1 + ${'$'}3) / 2 ))
              CY=${'$'}(( (${'$'}2 + ${'$'}4) / 2 ))
              if echo "${'$'}SW" | grep -q 'checked="false"'; then
                input tap ${'$'}CX ${'$'}CY
                TAG="IGNITED_SWITCH_ON"
              elif [ -n "${'$'}RES" ]; then
                RB=${'$'}(echo "${'$'}RES" | sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p')
                set -- ${'$'}RB
                input tap ${'$'}(( (${'$'}1 + ${'$'}3) / 2 )) ${'$'}(( (${'$'}2 + ${'$'}4) / 2 ))
                TAG="IGNITED_RESUME_RETRY"
              else
                input tap ${'$'}CX ${'$'}CY
                sleep 0.55
                input tap ${'$'}CX ${'$'}CY
                TAG="IGNITED_SWITCH_RESET"
              fi
              sleep 0.2
              rm -f /data/local/tmp/gv_ig1.xml
              am start --user 0 -n ${context.packageName}/.MainActivity --activity-reorder-to-front --activity-single-top >/dev/null 2>&1
              echo "${'$'}TAG"
              exit 0
            fi

            rm -f /data/local/tmp/gv_ig1.xml
            am start --user 0 -n ${context.packageName}/.MainActivity --activity-reorder-to-front --activity-single-top >/dev/null 2>&1
            echo "NO_MATCH"
        """.trimIndent()

        val uiResult = exec(uiScript).getOrNull().orEmpty()
        if (uiResult.contains("HEALING_ERROR_STATE_4")) {
            onLog("检测到 Google VPN 历史地域锁死缓存 (errorState=4)，已自动清洗并重激活！")
        }
        if (uiResult.contains("IGNITED_")) {
            val tag = uiResult.lines().lastOrNull { it.contains("IGNITED_") }.orEmpty()
            onLog("Google VPN 极速点火完成 ($tag)，已立即切回前台保持代理活跃")
            return Result.success(Unit)
        }

        return Result.failure(IllegalStateException("本次 Google VPN 界面未就绪，将自动轮换下一节点重试"))
    }

    /**
     * Force-resets Google VPN cleanly (no QS tile):
     * Jump to Wildlife settings -> immediately tap switch OFF -> immediately return to app.
     */
    suspend fun forceResetWildlife(returnToApp: Boolean, onLog: (String) -> Unit): Result<Unit> {
        onLog("正在清理全局代理并极速关闭旧 Google VPN...")
        clearGlobalProxy()
        val script = """
            COMP=${'$'}(cmd package resolve-activity --user 0 --brief -a com.android.settings.action.wildlife 2>/dev/null | tail -n 1)
            if [ -z "${'$'}COMP" ]; then COMP="$WILDLIFE_PKG/.settings.settingsui.MainSettingsActivity"; fi
            am start --user 0 -n ${'$'}COMP >/dev/null 2>&1
            sleep 0.5
            pkill -f uiautomator >/dev/null 2>&1 || true
            rm -f /data/local/tmp/gv_reset.xml
            uiautomator dump /data/local/tmp/gv_reset.xml >/dev/null 2>&1
            SW=${'$'}(cat /data/local/tmp/gv_reset.xml 2>/dev/null | sed 's/></>\n</g' | grep 'package="com.google.android.apps.privacy.wildlife"' | grep -E 'resource-id="android:id/switch_widget"|class="android.widget.Switch"' | head -n 1)
            if echo "${'$'}SW" | grep -q 'checked="true"'; then
              BOUNDS=${'$'}(echo "${'$'}SW" | sed -n 's/.*bounds="\[\([0-9]*\),\([0-9]*\)\]\[\([0-9]*\),\([0-9]*\)\]".*/\1 \2 \3 \4/p')
              set -- ${'$'}BOUNDS
              input tap ${'$'}(( (${'$'}1 + ${'$'}3) / 2 )) ${'$'}(( (${'$'}2 + ${'$'}4) / 2 ))
              sleep 0.25
              echo "TURNED_OFF"
            else
              echo "ALREADY_OFF"
            fi
            rm -f /data/local/tmp/gv_reset.xml
        """.trimIndent()
        val res = exec(script)
        if (returnToApp) {
            bringAppToFront()
        }
        return res.map { }
    }

    suspend fun bringAppToFront() {
        exec("am start --user 0 -n ${context.packageName}/.MainActivity --activity-reorder-to-front --activity-single-top >/dev/null 2>&1")
    }
}
