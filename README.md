# GV 点火器（GV Igniter）— Google Pixel 原生 VPN 地区一键切换与前置点火器

[![Android 14–18](https://img.shields.io/badge/Android-14%20%E2%80%93%2018%20(16%20KB%20Aligned)-3DDC84?logo=android&logoColor=white)](https://developer.android.com/guide/practices/page-sizes)
[![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack%20Compose%20%2B%20Material%203-7F52FF?logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Xray-core](https://img.shields.io/badge/Core-Xray%20v26%20(HY2%20%2F%20VMess%20%2F%20VLESS)-0284C7)](https://github.com/XTLS/Xray-core)
[![Release](https://img.shields.io/badge/Release-v3.1.4-1A73E8)](https://github.com/NicolasNo4/GVIgniter/releases/latest)

**GV 点火器（GV Igniter）** 是一款专为 **Google Pixel（Android 14 / 15 / 16 / 17，前瞻兼容 Android 18）** 打造的旗舰级原生 Android 应用，提供 **免 Root（Shizuku）版** 与 **Root（su）版** 双版本。

单击任意地区卡片，App 即自动在本地拉起零冲突前置通道（不占系统 `VpnService` 槽位）→ 经 Shizuku / Root 注入全局代理并毫秒级唤醒 Pixel 系统内置 **VPN by Google**（`com.google.android.apps.privacy.wildlife`）→ 校验原生 IKEv2/IPsec 隧道落地目标国家 → 自动清理并关闭前置通道，让 Google VPN 以 **100% 原生零残留状态** 运行。

> ### 📦 立即下载安装（v3.1.4 · 16 KB 内存页对齐 · `arm64-v8a`）
> - **免 Root 版（推荐，配合 Shizuku 无线调试）**：👉 **[点击下载 GVIgniter-v3.1.4-shizuku.apk](https://github.com/NicolasNo4/GVIgniter/releases/latest/download/GVIgniter-v3.1.4-shizuku.apk)**
> - **Root 版（免 Shizuku，适配 Magisk / KernelSU / APatch）**：👉 **[点击下载 GVIgniter-v3.1.4-root.apk](https://github.com/NicolasNo4/GVIgniter/releases/latest/download/GVIgniter-v3.1.4-root.apk)**
> - **全部历史版本与校验信息**：[查看 GitHub Releases](https://github.com/NicolasNo4/GVIgniter/releases)

---

## ✨ 核心特性

- **6 地区一键切换（内置实时节点池 + 原生 Hysteria2 / VMess / VLESS）**
  - 支持 **日本（JP）、台湾（TW）、新加坡（SG）、美国（US）、印度（IN）、土耳其（TR）** 6 个前置出口。
  - 原生集成 **Xray-core v26**（`2dust/AndroidLibXrayLite`）：全面支持 **Hysteria2（`hy2://` / `hysteria2://`，含 Salamander 混淆与 `Libv2ray.fetchQuicCertSha256` 自动证书固定）**、**VMess**、**Trojan** 与 **VLESS（REALITY / WS+TLS / XHTTP / gRPC）**，彻底剔除易被拦截和 MITM 污染的明文 SOCKS5 / HTTP 公共代理池。
  - 内置 **`/24` 网段与 SNI 多样性去重**、**高风控云商 IP 自动跳过（Alibaba/Tencent/Huawei/Datacamp）**、**Google 拒收提前快切** 及 **严格地理锁校验**，杜绝克隆农场霸榜与跨区伪装节点，并对 `phosphor-pa.googleapis.com` 做真证书链预检。
- **零 VpnService 抢占冲突 + 独立 Token 看门狗**
  - 点火阶段仅开启本地代理端口（`127.0.0.1:10809`）+ 系统全局代理注入，完全避免系统 `onRevoke()` 误杀前置通道导致握手回落国内 IP。
  - 全局代理看门狗绑定独立会话 Token，连续跨区切换时绝不会误杀新一轮点火代理；15 秒未建链自动轮换下一候选节点。
  - 实时监听 `ConnectivityManager` 的 `TRANSPORT_VPN` 状态与 `onResume` 同步：手动下拉磁贴或在系统设置中关闭 Google VPN 后，界面立即同步回「待机就绪」。
- **⚡ 启动引导前置加速 + 零配置自动两段自举（5G 破壁搜源）**
  - **零配置自动自举**：即便未填写任何个人节点，在电信/联通/移动 5G 首轮直连仅破壁出少数地区节点（如 `HY2 / VLESS REALITY`）时，App 会自动借用已测通的直连节点作为临时引导代理，反向拉取最新源并二次穿透救活其余 0 节点地区。
  - **个人引导常驻加速**：也可在 **设置 → 启动引导前置节点** 中填入个人海外节点（推荐 `hy2://` 或 `vmess://`），开启后直接一步到位穿透搜源并常驻兜底。
- **纯前置直连模式（长按卡片独立开关）**
  - 长按任意地区卡片可切换为 **「仅用前置直连（不跳 Google VPN）」**，按需启用合规 `specialUse` 前台 `PreHopVpnService`（Xray v26 内置 TUN + DoH 隧道防污染），轻松应对账号归属地策略限制印度 / 土耳其接管 GV 的场景。
  - 支持长按任意地区卡片 **添加 / 管理个人私有节点**（支持 `hy2://`、`vless://`、`trojan://`、`vmess://`）或手动锁定候选出口。
- **高定旗舰级 Material 3 Expressive 视觉、4 套主题与在线检查更新**
  - 提供 **「曜石钛蓝（深色）」「凝霜白瓷（浅色）」「黑金奢华（深色）」「Pixel 动态取色（随系统浅/深自动切换）」** 4 套主题。
  - 精密轨道雷达 Hero 仪表盘、四阶段流光进度条、等宽数字（`tnum`）延迟与出口 IP 展示、Spring 物理按压微动效 + 触觉反馈，以及带分色标签与一键复制的开发者终端日志抽屉。
  - **应用内在线检查更新**：启动静默检测 + 设置页一键「检查更新」，自动匹配当前 **Shizuku 免 Root 版 / Root 版** 安装包，支持 GitHub 原链与国内加速镜像一键下载。

---

## 🌍 6 地区与模式一览

| 地区 | 代码 | 协议优先级 | 特色能力 |
| :--- | :---: | :--- | :--- |
| **日本** | `JP` | HY2 → VMess → Trojan → VLESS | 自动测活原生 HY2 / 加密节点，精准落东京/大阪 POP |
| **台湾** | `TW` | HY2 → VMess → Trojan → VLESS | 支持引导穿透搜源 + 严格地域校验 |
| **新加坡** | `SG` | HY2 → VMess → Trojan → VLESS | 低延迟直连 HY2 优先，秒连狮城 POP |
| **美国** | `US` | HY2 → VMess → Trojan → VLESS | 配置个人美国引导节点后自动置顶常驻兜底，永不归零 |
| **印度** | `IN` | HY2 → VMess → Trojan → VLESS | 支持长按切换「纯前置直连（不跳 GV）」 |
| **土耳其** | `TR` | HY2 → VMess → Trojan → VLESS | 支持长按切换「纯前置直连（不跳 GV）」 |

---

## 🚀 安装与使用指南

### 方式一：免 Root 版（推荐，适配未解锁 Pixel）
1. 下载并安装 **[GVIgniter-v3.1.4-shizuku.apk](https://github.com/NicolasNo4/GVIgniter/releases/latest/download/GVIgniter-v3.1.4-shizuku.apk)**。
2. 在手机上启动 **Shizuku**（开启开发者选项 → 无线调试即可，无需电脑）。
3. 打开 **GV 点火器**，点击右上角状态胶囊授予 Shizuku 权限（胶囊变为绿点「Shizuku 已就绪」）。
4. 等待首轮 6 地区节点池测活完毕，**单击任意地区卡片** 即可自动完成「前置测通 → 唤醒 Google VPN → 校验出口 → 清理前置」全流程。

### 方式二：Root 版（免 Shizuku）
1. 下载并安装 **[GVIgniter-v3.1.4-root.apk](https://github.com/NicolasNo4/GVIgniter/releases/latest/download/GVIgniter-v3.1.4-root.apk)**。
2. 在 Magisk / KernelSU / APatch 弹窗中授予 `su` 权限后即可直接使用。
3. 若 Root 设备因系统完整性校验无法开启原生 Google VPN，可长按任意地区卡片开启 **「仅用前置直连（不跳 Google VPN）」** 使用系统级 Xray TUN 隧道。

### 进阶：在 5G 移动数据下开启「启动引导前置」
1. 点击右上角 **⚙️ 设置图标**；
2. 打开最顶部的 **「⚡ 启动引导前置节点（5G 破壁搜源）」**；
3. 粘贴你自己的海外节点（推荐 `hy2://` 或 `vmess://`），点击 **「保存并应用」**，即可大幅提升国内三网 5G 下的搜源速度与台湾/新加坡/印度可用率。

---

## 🛡️ Android 15 / 16 / 17 / 18 合规与工程特性

- **16 KB 内存页大小对齐**：启用 `jniLibs.useLegacyPackaging = false`，全部产物均通过 `zipalign -c -P 16 4` 验证，兼容 Pixel 新内核 16 KB 页设备。
- **全面屏 Edge-to-Edge（零废弃 API）**：通过 `enableEdgeToEdge(SystemBarStyle.light/dark)` 动态适配浅色/深色状态栏与导航栏图标，使用 Jetpack Compose `WindowInsets` 做安全区避让。
- **预测性返回手势（Predictive Back）**：显式启用 `android:enableOnBackInvokedCallback="true"`，全部抽屉与面板均支持标准返回预览。
- **零非公开反射 API**：Shizuku 版仅使用官方 `UserService` AIDL 接口（`dev.rikka.shizuku:api:13.1.5`），严禁使用已废弃的 `Shizuku.newProcess`。

---

## 🔨 从源码自行构建

1. 克隆本仓库：
   ```bash
   git clone https://github.com/NicolasNo4/GVIgniter.git
   cd GVIgniter
   ```
2. 前往 [2dust/AndroidLibXrayLite Releases](https://github.com/2dust/AndroidLibXrayLite/releases) 下载最新 `libv2ray.aar`（Xray v26+，支持 Hysteria2 与 16 KB 页对齐），放置到：
   ```text
   app/libs/libv2ray.aar
   ```
3. 使用 JDK 17+ 与 Android SDK 编译双版本：
   ```bash
   ./gradlew assembleShizukuRelease assembleRootRelease
   ```
4. 校验 16 KB 页对齐：
   ```bash
   zipalign -c -P 16 4 app/build/outputs/apk/shizuku/release/app-shizuku-release.apk
   zipalign -c -P 16 4 app/build/outputs/apk/root/release/app-root-release.apk
   ```

---

## 📄 免责声明

本项目仅供网络技术研究、个人学习与 Android 平台兼容性验证使用，内置不提供任何个人私有服务器凭证。请遵守当地法律法规与相关服务条款。
