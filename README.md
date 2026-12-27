# EasyTier MC

把 [EasyTier](https://github.com/EasyTier/Easytier)（去中心化 P2P VPN / 虚拟局域网）封装成 Minecraft 模组，
让整合包玩家无需额外安装客户端就能组成虚拟局域网，跨网络联机到彼此的存档或服务器。

- **当前版本**：`1.5.0`，支持 6 个加载器端，客户端功能完全对齐：
  **Minecraft 1.18.2 / Forge 40.2.0**（Java 17）、**Minecraft 1.20.1 / Forge 47.3.0**（Java 17）、
  **Minecraft 1.21.1 / NeoForge 21.1.249**（Java 21），以及 **Fabric 1.18.2 / 1.20.1 / 1.21.1**
  （Fabric Loader + Fabric API，Java 17 / 17 / 21）。全部为客户端模组（`environment: client`）。
- **多加载器结构（multiloader）**：`common`（纯 Java，无 Minecraft 依赖）+ `forge`（Forge 1.18.2 适配层）+
  `forge1201`（Forge 1.20.1 适配层）+ `neoforge`（NeoForge 1.21.1 适配层）+
  `fabric/`（Fabric 多项目构建，共享 `fabric-shared` / `fabric-modern` 与三个版本的壳层）。
- **配置文件直接编辑**：不再提供游戏内设置界面。主菜单右上角的 **编辑 EasyTier 配置** 按钮会用系统文本编辑器
  打开 `config/easytier/network.toml`，保存后约 1~2 秒自动热重载（无需重启游戏）；模组不会重写玩家已有的配置文件
  （1.5.0 的一次性旧配置迁移除外，见下文）。
- **Windows 权限自动处理（1.5.0）**：默认启用真正的 TUN 虚拟网卡模式；游戏不是以管理员身份运行时，
  模组只为 EasyTier 核心弹出一次标准的 Windows UAC 确认框（“是否允许此应用对你的设备进行更改”点“是”），
  不再要求玩家右键启动器或手改防火墙。拒绝或失败时，主菜单会直接用中文告诉玩家该怎么做。
- **自动启动**：加载完成（看到主菜单）后在后台自动启动 EasyTier 核心，无需任何手动操作；
  首次运行会自动生成默认配置并下载对应平台的核心（下载期间主菜单保持流畅）。
- **主菜单设备列表**：核心运行并连上虚拟局域网后，主菜单右侧显示网内设备（主机名、虚拟 IPv4、
  到该设备的延迟，本机带标记高亮），每 3 秒自动刷新。
- **内嵌运行**：EasyTier 核心由模组以子进程方式托管（启动、退出游戏时自动结束），
  玩家感知不到独立客户端；专用服务器不会启动核心，也不会生成 EasyTier 客户端文件。
- **自动下载**：首次使用时按操作系统 / CPU 架构选择对应的官方 release 压缩包，
  依次尝试 GitHub 直连和多个 GitHub 镜像站，下载并解压到模组配置目录。
- **下载进度显示**：核心压缩包下载 / 解压期间，主菜单顶部居中显示当前阶段、版本、百分比、
  已下载 / 总大小和当前镜像（如 `gh-proxy.com`），下方是随进度增长的进度条；总大小未知时
  进度条改为来回滚动的指示块。下载完成后自动消失，不占界面。

## 实现方式说明

EasyTier 的核心是 Rust 编写的原生程序（tokio 异步运行时、多种加密算法、NAT 穿透、KCP/WireGuard 协议、
TUN/TAP 虚拟网卡等）。在本次开发范围内无法把整个 Rust 客户端等价重写为纯 Java，因此采用**混合内嵌**方案：

1. 配置生成 / 解析（`EasyTierConfig` + `TomlSerializer`）、平台检测（`Platform`）、
   下载与解压（`BinaryDownloader` + `ZipExtractor`）、进程管理（`EasyTierProcessManager`）、
   启动系统编辑器（`TextEditorLauncher`）、设备查询（`EasyTierCli` + 零依赖 JSON 解析）与界面
   全部由模组自己的 Java 代码实现，放在与加载器无关的 `common` 模块；
2. 只有 EasyTier 核心本体使用官方发布的 `easytier-core` 可执行文件，由模组按需自动下载，
   作为受管子进程内嵌在 Minecraft 进程树中运行，配置通过 `--config-file config/easytier/network.toml` 传入。

## 源码结构

```
build.gradle / settings.gradle / gradle.properties   Gradle 7.5.1 多模块构建（Java 17）
common/                                              纯 Java 公共模块（可移植到任何加载器）
  config/EasyTierConfig.java                         配置数据模型（EasyTier network.toml）
  config/TomlSerializer.java                         TOML 读写（生成默认配置；含转义/注释/数组/[[peer]]）
  config/LegacyConfigMigration.java                  1.5.0 一次性迁移：旧版生成的 no_tun = true 改回 false
  platform/Platform.java                             OS / CPU 架构检测与 EasyTier 命名映射
  download/BinaryDownloader.java                     按平台拼装 release 资源名、镜像回退下载
  process/EasyTierProcessManager.java                启动/停止核心进程，合并日志到 easytier-core.log
  process/WindowsElevation.java                      Windows 标准 UAC 提权托管核心（仅 PowerShell 自带命令，无需额外下载）
  process/CoreLogDoctor.java                         从核心日志诊断权限/防火墙/虚拟网卡问题，供主菜单提示
  util/ZipExtractor.java                             整包安全解压（防 zip-slip）及单文件提取
  util/TextEditorLauncher.java                       用系统默认文本编辑器打开指定文件（跨平台回退）
  cli/EasyTierCli.java                               定位官方 easytier-cli 并查询本机核心的 RPC 门户
  json/Json.java, JsonException.java                 零依赖的轻量 JSON 解析器（解析 route list 输出）
  status/RouteListParser.java                        路由表 → 设备列表（过滤、去重、排序、清洗）
  status/VirtualDevice.java, DeviceSnapshot.java     设备与快照数据模型
forge/                                               Forge 1.18.2 适配层
  EasyTierMod.java                                   @Mod 入口：注册配置；仅物理客户端注册自动启动、退出清理与界面
  ForgeModConfig.java                                Forge COMMON 配置（autoStart / easyTierVersion）
  EasyTierService.java                               单例服务：定位 config/easytier、编排启动/停止、分配专属 RPC 端口
  client/EasyTierClientSetup.java                    注册主菜单事件监听（物理客户端）
  client/EasyTierTitleOverlay.java                   主菜单“编辑 EasyTier 配置”按钮 + 设备列表面板绘制
  client/EasyTierStatusMonitor.java                  后台轮询设备列表（3 秒节流、过期结果丢弃）
  resources/META-INF/mods.toml, pack.mcmeta          模组元数据
  resources/assets/easytier/lang/*.json              界面本地化（en_us / zh_cn / zh_tw）
neoforge/                                            NeoForge 1.21.1 适配层（独立 Gradle 构建，Java 21）
  build.gradle, settings.gradle, gradle.properties    ModDevGradle 2.0.150；NeoForged CDN 重定向见“构建”
  src/main/java/com/easytier/mc/neoforge/
    EasyTierMod.java                                 @Mod 入口（构造注入 IEventBus / ModContainer），仅物理客户端注册界面与自动启动
    NeoForgeModConfig.java                           NeoForge COMMON 配置（autoStart / easyTierVersion，默认值与 Forge 版相同）
    EasyTierService.java, EasyTierDownloadStatus.java  服务编排 / 下载进度快照（与 Forge 适配层同构，直接复用 common）
    client/EasyTierClientSetup.java                  注册配置监听线程 + NeoForge.EVENT_BUS 主菜单事件
    client/EasyTierConfigWatcher.java                配置文件热重载监听
    client/EasyTierStatusMonitor.java                后台轮询设备列表（3 秒节流、过期结果丢弃）
    client/EasyTierTitleOverlay.java                 主菜单“编辑 EasyTier 配置”按钮、设备面板、下载进度、热重载状态行
  src/main/resources/META-INF/neoforge.mods.toml     模组元数据（modLoader=javafml，依赖 neoforge [21.1,) 与 minecraft [1.21.1,1.22)）
  src/main/resources/assets/easytier/lang/*.json      界面本地化（与 Forge 版同一套 key）
forge1201/                                           Forge 1.20.1 适配层（独立 Gradle 8.8 / ForgeGradle 6.0.54，Java 17）
  build.gradle, gradle.properties, gradlew          独立构建；直接纳入 common 源码并 reobfJar
  src/main/java/com/easytier/mc/forge/               EasyTierMod / ForgeModConfig / EasyTierService / EasyTierDownloadStatus
    client/                                          EasyTierClientSetup / EasyTierConfigWatcher / EasyTierStatusMonitor / EasyTierTitleOverlay
  src/main/resources/META-INF/mods.toml              modId easytier，依赖 forge [47,)、minecraft [1.20.1,1.21)
  src/main/resources/assets/easytier/lang/*.json      与其它端同一套界面 key
fabric/                                              Fabric 多项目构建（Gradle 8.14.6 + Loom 1.11.3，Java 17/21）
  settings.gradle, build.gradle                      子项目 v1_18_2 / v1_20_1 / v1_21_1，共享源码目录
  v1_18_2/                                          MC 1.18.2 + Fabric Loader 0.15.11 + Fabric API 0.77.0+1.18.2
  v1_20_1/                                          MC 1.20.1 + Fabric Loader 0.15.11 + Fabric API 0.92.2+1.20.1
  v1_21_1/                                          MC 1.21.1 + Fabric Loader 0.16.14 + Fabric API 0.116.19+1.21.1
    src/main/resources/fabric.mod.json              environment=client，entrypoint 为 EasyTierFabricClient
    src/main/resources/assets/easytier/lang/*.json  本地化文案
fabric-shared/src/main/java/com/easytier/mc/fabric/  Fabric 共用层（三个版本相同）
  EasyTierService.java, EasyTierDownloadStatus.java 服务编排 / 下载进度（与 Forge、NeoForge 同构）
  FabricModConfig.java                              读写 config/easytier-common.toml（autoStart / easyTierVersion）
  client/EasyTierConfigWatcher.java                  配置文件热重载监听
  client/EasyTierStatusMonitor.java                  后台轮询设备列表
fabric-modern/src/main/java/com/easytier/mc/fabric/  1.20.1 / 1.21.1 共用（GuiGraphics 渲染 API）
  EasyTierFabricClient.java, client/EasyTierTitleOverlay.java
fabric-1.18.2/src/main/java/com/easytier/mc/fabric/  1.18.2 专用（PoseStack 渲染 API）
  EasyTierFabricClient.java, client/EasyTierTitleOverlay.java
```

## 运行时目录（整合包 / 游戏实例的 config 下）

```
config/easytier/
  network.toml                     EasyTier 客户端配置（首次启动自动生成，之后由玩家用文本编辑器直接编辑）
  easytier-core.log                核心进程 stdout/stderr
  easytier-elevate.ps1             Windows 提权托管脚本（每次启动核心时由模组写出，纯 ASCII）
  easytier-core.stop               提权核心运行期间的临时停止信号（核心退出后自动删除）
  .tun-default-migrated            一次性配置迁移完成标记（1.5.0 新增）
  core/easytier-<os>-<arch>/      自动下载并解压的官方 release（含 easytier-core(.exe)、easytier-cli(.exe)、wintun.dll 等）
config/easytier-common.toml        Forge / NeoForge 侧 COMMON 配置，以及 Fabric 侧同名普通 TOML（autoStart / easyTierVersion；文件名、键名、默认值相同）
```

## 构建

要求 **JDK 17**（Gradle 7.5.1 / ForgeGradle 5 不支持更高版本的 JDK）。Windows：

```powershell
$env:JAVA_HOME = 'C:\path\to\jdk-17'
.\gradlew.bat build --no-daemon
```

产物：

- `forge/build/libs/easytier-mc-forge-1.18.2-1.5.0.jar` —— 可直接放入整合包 `mods/` 的模组 jar（已 reobf，内嵌 common 类）
- `forge/build/libs/*-sources.jar`、`common/build/libs/easytier-mc-common-1.5.0.jar` —— 源码包 / 公共库

> 构建说明：`forge` 模块把 `common/src/main/java` 直接纳入自己的源码集一起编译。原因是 ForgeGradle 的开发运行
> （`runClient` / `runServer`）只把 `forge` 的 `sourceSets.main` 输出当作模组，独立 `project(':common')` 依赖
> 在开发运行时不可见（发布 jar 不受影响）。这样开发运行与发布 jar 使用同一份输出，模组 jar 自带全部 common 类；
> `common` 模块本身仍可独立构建，供后续 Fabric / NeoForge 壳层复用。

开发运行：`.\gradlew.bat :forge:runClient`（需 JDK 17，首次会下载并反编译 Minecraft）。

### NeoForge 1.21.1 模块

`neoforge/` 是**独立的 Gradle 构建**（自带 wrapper、ModDevGradle 2.0.150、Java 21 工具链），
与根目录的 Forge 构建互不影响，可分别构建。要求 **JDK 21**（例如 `C:\path\to\jdk-21`）：

```powershell
cd neoforge
$env:JAVA_HOME = 'C:\path\to\jdk-21'
.\gradlew.bat build --no-daemon
```

产物：

- `neoforge/build/libs/easytier-mc-neoforge-1.21.1-1.5.0.jar` —— 可直接放入 1.21.1 NeoForge 整合包 `mods/` 的模组 jar（已内嵌 common 类）
- `neoforge/build/libs/*-sources.jar` —— 源码包

开发运行：`.\gradlew.bat runClient` / `.\gradlew.bat runServer`（工作目录 `neoforge/run`）。

### Forge 1.20.1 模块

`forge1201/` 是另一个**独立 Gradle 构建**（自带 wrapper、Gradle 8.8、ForgeGradle 6.0.54、Forge 47.3.0、Java 17 工具链），
与根目录的 Forge 1.18.2 构建隔离（后者使用 Gradle 7.5.1 / ForgeGradle 5），互不影响。要求 **JDK 17**：

```powershell
cd forge1201
$env:JAVA_HOME = 'C:\path\to\jdk-17'
.\gradlew.bat build --no-daemon
```

产物 `forge1201/build/libs/easytier-mc-forge-1.20.1-1.5.0.jar`（已内嵌 common 类并 reobf），开发运行
`.\gradlew.bat runClient` / `.\gradlew.bat runServer`（工作目录 `forge1201/run`）。

### Fabric 模块（1.18.2 / 1.20.1 / 1.21.1）

`fabric/` 是单一多项目 Gradle 构建（Gradle 8.14.6 + Fabric Loom 1.11.3）。`v1_18_2` / `v1_20_1` 使用 Java 17 工具链，
`v1_21_1` 使用 Java 21 工具链；运行 Gradle 本身建议用 JDK 21 并让工具链自动定位 JDK 17：

```powershell
cd fabric
$env:JAVA_HOME = 'C:\path\to\jdk-21'
.\gradlew.bat build --no-daemon            # 构建三个版本
.\gradlew.bat :v1_20_1:build --no-daemon   # 只构建某一个版本
```

产物（每个版本均带 `-sources.jar`）：

- `fabric/v1_18_2/build/libs/easytier-mc-fabric-1.18.2-1.5.0.jar`
- `fabric/v1_20_1/build/libs/easytier-mc-fabric-1.20.1-1.5.0.jar`
- `fabric/v1_21_1/build/libs/easytier-mc-fabric-1.21.1-1.5.0.jar`

Fabric 构建会把 `fabric-shared`（以及 1.20.1/1.21.1 的 `fabric-modern`）源码直接并入各子项目一起 remap，发布 jar 内含全部依赖类。
开发运行示例：`.\gradlew.bat :v1_20_1:runClient`（需要 Fabric API；Loom 会自动带上声明的依赖）。Fabric 版本要求预先安装
Fabric API（`fabric-api` 为必需依赖）。Fabric 首次构建会下载三个版本的 Minecraft、映射与 Fabric API，耗时和磁盘占用都明显高于单版本。

> 依赖仓库说明：ModDevGradle 默认从 `maven.neoforged.net` 解析 NeoForge 与 Mojang 元数据。部分网络访问该主机超时，
> 而官方 CDN 镜像 `neoforged.forgecdn.net` 可达，因此 `neoforge/settings.gradle` 默认把仓库主机重定向到该镜像
> （`gradle.beforeProject` 中替换 `maven.neoforged.net` → `neoforged.forgecdn.net`，仅作用于 NeoForge 模块）。
> 如需改回直连官方主机，追加系统属性 `-Deasytier.useNeoForgedCdn=false` 即可。
> 首次联网构建需要下载/生成 Minecraft 1.21.1 与 NeoForge 21.1.249 的产物；生成完成后加 `--offline` 也可构建与运行。
> `forge` 模块仍使用 Gradle 7.5.1 + JDK 17，与 `neoforge` 模块互不干扰。

## 使用说明

1. 将对应加载器的 jar 放入整合包的 `mods/` 目录（联机的每位玩家都要安装）：
   Forge 1.18.2 用 `easytier-mc-forge-1.18.2-1.5.0.jar`，NeoForge 1.21.1 用 `easytier-mc-neoforge-1.21.1-1.5.0.jar`。
2. **Windows 玩家无需手动以管理员身份运行启动器**：首次自动启动核心时，桌面会弹出一次 Windows UAC 确认框
   （来自系统自带 PowerShell，询问是否允许此应用对你的设备进行更改），点 **“是”** 即可。已是管理员身份运行的游戏
   不会弹框；Linux/macOS 仍需 root 或 `CAP_NET_ADMIN` 权限。详见下文“Windows 权限与防火墙告警优化（1.5.0）”。
3. 无需任何点击：加载完成后模组自动执行——若 `config/easytier/network.toml` 不存在则生成默认配置；
   检查 `config/easytier/core/` 下是否有可用的核心，没有就从镜像站下载当前平台的官方压缩包并解压；
   然后用 `--config-file` 与专属 `--rpc-portal` 启动 `easytier-core`。整个过程在后台线程进行，
   首次下载约 31 MB，期间主菜单可正常操作，顶部居中显示下载进度（见下文“下载进度显示”）。
4. 点击主菜单右上角的 **编辑 EasyTier 配置**（英文界面为 `Edit EasyTier Config`）按钮，
   系统默认文本编辑器会打开 `config/easytier/network.toml`（Windows 为记事本，macOS 为“文本编辑”，
   Linux 依次尝试默认编辑器 / `xdg-open` / 常见桌面编辑器）。鼠标悬停可看到操作说明与配置文件完整路径。
   如果系统没有可用编辑器，日志会给出失败原因和路径，手动用任意编辑器打开该文件即可。
5. 在编辑器里修改配置并保存——**不需要重启游戏**：模组会在一秒左右发现文件变化，自动用新配置重启核心
   （见下面的“热重载”）。如果新配置有语法错误或核心用新配置起不来，模组会**自动写回上一份可用配置**并重启，
   主菜单面板上会提示“新配置无效，已恢复上一份”。
   - `network_name` / `network_secret`：同一虚拟网的所有玩家必须一致，请设置自己的网络名与较强的密钥；
   - `hostname`：本机在虚拟网中的显示名称，建议每台机器不同（不写则使用系统主机名）；
   - `ipv4` 与 `dhcp`：`dhcp = true` 时由 EasyTier 自动分配虚拟地址；设为 `false` 时每台机器需填写互不相同的
     `10.144.144.x` 地址；
   - `listeners`：本机监听地址，默认 TCP/UDP `11010`；若被其他程序占用可改成别的端口（如 `21010`）；
   - `[[peer]]`：可选的初始对等节点（知道对方公网 IP/域名时填写，便于首次互联）。
6. 所有玩家都启动游戏并连上同一网络后，在 Minecraft 的 `多人游戏 → 直接连接` 中输入主机的虚拟网地址
   （如 `10.144.144.1`）即可联机；回到主菜单，右侧 EasyTier 面板会列出当前虚拟局域网内的设备。

### network.toml 默认内容与字段

首次启动自动生成的文件如下（`hostname` 为空时省略该行）：

```toml
# EasyTier configuration used by the EasyTier MC mod.
# Edit this file directly with a text editor; saving it restarts the EasyTier core
# automatically (hot reload) - no game restart needed.
# 直接编辑本文件即可，保存后模组会自动重启 EasyTier 核心，无需重启游戏。
instance_name = "default"
ipv4 = "10.144.144.1"
dhcp = true
listeners = ["tcp://0.0.0.0:11010", "udp://0.0.0.0:11010"]

[network_identity]
network_name = "default"
network_secret = ""

[flags]
enable_encryption = true
enable_ipv6 = false
mtu = 1400
multi_thread_count = 4
no_tun = false
```

| 配置项 | 说明 |
| --- | --- |
| `instance_name` | 本机 EasyTier 实例名（仅本地标识） |
| `ipv4` | 虚拟 IPv4 地址；`dhcp = false` 时必须为网内唯一地址 |
| `dhcp` | 是否由 EasyTier 自动分配虚拟 IP，默认 `true` |
| `hostname` | 设备显示名称，显示在主菜单设备面板中；省略时由核心使用系统主机名 |
| `listeners` | 本机监听地址数组，默认 TCP/UDP `0.0.0.0:11010` |
| `[network_identity] network_name` | 虚拟网络名，同一网络的所有玩家必须一致 |
| `[network_identity] network_secret` | 网络密钥，同一网络的所有玩家必须一致；不要泄露给无关的人 |
| `[[peer]] uri` | 初始对等节点地址，可重复多个 `[[peer]]` 表，例如 `uri = "tcp://<公网IP或域名>:11010"` |
| `[flags] enable_encryption` | 是否启用加密 |
| `[flags] enable_ipv6` | 是否启用 IPv6 |
| `[flags] mtu` | 虚拟网卡 MTU，默认 `1400` |
| `[flags] multi_thread_count` | 核心工作线程数，默认 `4` |
| `[flags] no_tun` | 默认 `false`：创建 TUN 虚拟网卡，游戏流量才能走虚拟局域网。设为 `true` 是高级退出选项：不创建虚拟网卡，Windows 下用用户态 TCP/IP 栈且无需管理员权限，但 Minecraft 无法通过虚拟 IP 直接联机 |

说明：

- 模组**只在文件不存在时生成默认配置**，之后不会覆盖你的修改，因此你可以自由添加 EasyTier 支持的
  任何其他字段（例如 `[file_logger]` 等高级配置），核心会按原样读取。唯一的自动改写是 1.5.0 首次启动时
  把 1.4.0 及更早版本生成的 `no_tun = true` 就地改为 `false`（保留其他所有内容），只执行一次，详见下文。
  `TomlSerializer` 仅用于生成默认配置与单元测试，不会用于覆盖玩家文件。
- **不要手动配置管理端口**：EasyTier 核心会忽略配置文件中的顶层 `rpc_portal`。模组每次启动核心时自动挑选
  一个空闲的本地回环端口，通过命令行 `--rpc-portal 127.0.0.1:<端口>` 传入，因此无需也不能在 `network.toml` 中设置它。
- `network_secret` 为空表示无密码网络，仅适合临时测试；正式联机请填写密钥。

### 热重载（修改配置后无需重启游戏）

模组在后台守护线程 `EasyTierMC-watch` 里轮询两个配置文件（每 400 ms 检查一次修改时间/大小/文件标识），
文件连续 800 ms 不再变化才动手（编辑器“另存为临时文件再改名”的保存方式也只算一次变化）：

| 被修改的文件 | 模组的反应 |
| --- | --- |
| `config/easytier/network.toml` | 停止核心 → 用新文件重新启动（`--config-file` 指向同一个文件）。核心用新配置正常存活，面板提示“配置已更新”；核心一启动就退出且日志里是配置解析错误，则把**上一份可用配置文本**写回文件并重启，面板提示“新配置无效，已恢复上一份” |
| `config/easytier-common.toml` 的 `autoStart` | 改成 `true` 立即启动核心，改成 `false` 立即停止核心（面板提示“已启动/已停止 EasyTier”） |
| `config/easytier-common.toml` 的 `easyTierVersion` | 按新版本号检查本地是否已安装：**同版本直接复用、不重新下载**；版本不同先下载解压（日志打印 `Installing EasyTier <版本> (this can take a few minutes)`，下载期间核心保持原样运行），成功后按当前状态重启并提示“配置已更新”；版本不存在/下载失败时提示“配置更新失败”，**原核心与文件都不动** |

细节：

- 核心没在运行时修改 `network.toml` 不会顺手启动核心（只在日志里记一条跳过记录），下次启动时直接读新文件。
- 文件被清空或写坏到无法读取时不动运行中的核心，只在日志里记一条警告。
- 只有“配置解析错误”才回滚；端口被占用、TUN 创建失败这类运行环境错误不会触发回滚（否则会把正确的配置回退）。
- 核心重启会短暂断开虚拟网：Minecraft 里已经连接的多玩家会话会掉线，需要重新连接；主菜单上看只是面板转圈一下。
- 保存时不一次性写完整文件的编辑器（例如先写一半再补全）可能被读到中间状态；此时若核心拒绝新配置，
  自动回滚会保住可用配置，修好后再保存一次即可。
- 启动瞬间 Forge 会按自己的格式重写 `easytier-common.toml`（补全注释/键），监听线程把这**第一次读取当作基线**，
  不会把 Forge 的改写误判成玩家改了版本号；读到只写了一半的文件（例如还没写出 `easyTierVersion`）时不算基线，
  会继续等到完整内容。
- 监听线程每 30 秒在 debug 日志里打一条 `Watcher alive; common=<mtime>/<size>, network=<mtime>/<size>`
  心跳，可用它确认监听是否还在工作；下载核心期间监听线程在下载中阻塞，心跳会暂停，下载结束即恢复。
- 专用服务器上不会运行这个监听线程。

### 主菜单设备面板

- **配置按钮**：位于主菜单右上角（不遮挡原版按钮与 Forge 的 Mods 按钮），文字随游戏语言切换
  （简体中文“编辑 EasyTier 配置”，繁体中文“編輯 EasyTier 設定”，英文 `Edit EasyTier Config`）。
  悬停提示分两行显示操作说明和配置文件完整路径；点击后立即返回，编辑器在后台启动，不阻塞游戏。
- **设备面板**：位于主菜单右侧，仅在 EasyTier 核心**正在运行**时出现。核心刚启动、首次查询尚未返回时显示
  “正在连接...”，查询成功但路由表里暂时没有有效设备时显示“未发现设备”，其余情况每个设备占两行：
  - 第一行：状态圆点 + 主机名。**本机**用金色圆点与金色名称显示，其他设备用蓝色圆点与白色名称；
    主机名为空时显示“未命名设备”。主机名来自对端 EasyTier 的 `hostname` 配置，属于远端输入，
    显示前会去掉 `§` 颜色控制符和其他控制字符，并限制长度。
  - 第二行：设备的虚拟 IPv4 地址；对远端设备，若已知延迟则在同一行右侧显示 `N ms`
    （≤ 60 ms 绿色、≤ 150 ms 黄色、更高为红色），本机不显示延迟。
  - 设备按本机优先、其余按 IPv4 从小到大排列；空间不足时最后一行显示“还有 N 台未显示”。
- **热重载状态行**：分隔线下方会显示一行短暂状态——正在应用新配置...（灰）、配置已更新 / 已启动 EasyTier（绿，
  约 4 秒后消失）、已停止 EasyTier（灰）、新配置无效，已恢复上一份（黄）、配置更新失败（红），后两者约 10 秒。
  核心已停止但刚有状态变化时，面板只显示这一行提示；否则核心未运行时面板整体隐藏。
- **数据来源**：EasyTier 官方 release 压缩包里的 `easytier-cli`（与核心一同下载，无需额外组件）。
  模组执行 `easytier-cli -p <专属端口> -o json route list`，不会去连接本机其他 EasyTier 实例默认的 `15888`
  端口，也不会读到别的实例的数据。面板只展示路由表中 `ipv4` 有效的条目（本机与经 EasyTier 路由可达的对端设备），
  中继节点等没有虚拟 IP 的条目会被过滤；面板是只读的，不会修改任何配置或网络状态。
- **刷新策略**：主菜单绘制时触发检查，最快每 3 秒查询一次，查询在后台守护线程中进行，不阻塞渲染；
  每次查询带 3 秒超时。核心停止后立即隐藏面板，重新启动会清空旧数据并重新查询。
  查询失败（例如核心刚启动 RPC 尚未就绪）时沿用上一次成功的结果，不会闪烁报错；
  连续失败只在日志里记录一次状态切换，不会刷屏。
- 面板、按钮与自动启动都只注册在物理客户端（`FMLEnvironment.dist == Dist.CLIENT`）。
  专用服务器只保留 Forge 配置定义，不会下载/启动核心，也不会生成 `config/easytier/`。

### 加载器侧配置（`config/easytier-common.toml`，各加载器一致）

- `autoStart`（默认 `true`）：物理客户端加载完成时是否自动启动 EasyTier 核心。设为 `false` 时不会自动启动，
  也不会自动下载核心。该配置对专用服务器无效。
- `easyTierVersion`（默认 `v2.6.4`）：要下载的 EasyTier release 版本号（带 `v` 前缀）。
- 这两个选项没有游戏内界面，直接用文本编辑器修改 `config/easytier-common.toml` 即可，**保存后立即生效**
  （模组监听该文件，见上一节“热重载”）；Forge / NeoForge 会异步发布新值，模组最多再多等约 4 秒重读确认。
- Fabric 版没有使用 Loader 的配置 API，而是直接读写同名的普通 TOML 文件（首次启动自动生成，含默认值与注释）；
  改动同样由监听线程检测并生效。
- **从 1.1.0 升级**：1.1.0 生成的默认值是 `autoStart = false`，Forge 不会覆盖已存在的值，
  升级后请手动改为 `true`（或删除该文件让游戏重新生成）。

## 自动启动与线程模型（维护者参考）

- 自动启动在 `FMLLoadCompleteEvent` 回调里只创建一个后台守护线程 `EasyTierMC-autostart`，依次执行
  `ensureConfig()`（缺省生成 `network.toml`）→ `ensureBinary()`（缺失时下载解压核心）→ 启动核心进程；
  渲染线程只负责注册监听器，不参与任何 I/O。
- `EasyTierService` 用两把独立的锁：`prepareLock` 保护“配置/下载/解压”，`lifecycleLock` 只保护进程句柄。
  下载耗时较长时不会持有 `lifecycleLock`，因此界面查询 `status()`/`isRunning()` 不会被下载阻塞；
  `status()` 本身也不加锁。
- `stop()` 会递增取消代数并请求取消正在进行的准备，且先摘除进程句柄、再在锁外 `waitFor`，
  避免与状态查询互相等待。停止后若有迟到的启动请求会看到取消标记并放弃。
- 设备面板的刷新由主菜单绘制触发，仅做节流判断并把查询任务交给守护线程 `EasyTierMC-status`，
  查询结果按核心会话号与 RPC 端口匹配，核心重启后旧结果自动丢弃。
- 热重载由守护线程 `EasyTierMC-watch` 负责（`EasyTierConfigWatcher`）：400 ms 轮询 `network.toml` 与
  `easytier-common.toml` 的 `(mtime, size, fileKey)`，稳定 800 ms 后处理；`easyTierVersion` 变更时先比对
  `config/easytier/core/.easytier-version`（下载解压成功后写入的版本标记），已安装同一版本就只重启、不下载。
  `EasyTierService.reload()` 在 `prepareLock` 内 stop → start，并最多观察 1.5 秒判断核心是否
  立刻退出；只有核心日志里出现 TOML 解析类错误才回滚配置文本，避免把“端口被占用”误判成配置问题。

## 自动下载与镜像回退

- 支持平台（与官方 release 资源命名一致）：
  - Windows：`x86_64`、`arm64`、`i686` → `easytier-windows-<arch>-<ver>.zip`
  - Linux：`x86_64`、`aarch64`、`arm`、`armv7`、`armv7hf`、`loongarch64`、`mips`、`mipsel`、`riscv64`
  - macOS：`x86_64`、`aarch64` → `easytier-macos-<arch>-<ver>.zip`
  - FreeBSD：`x86_64` → `easytier-freebsd-13.2-x86_64-<ver>.zip`
- 下载顺序：GitHub 直连 → `https://gh-proxy.com/` → `https://ghfast.top/` → `https://ghproxy.net/` →
  `https://mirror.ghproxy.com/`（前缀代理形式 `<mirror><完整 GitHub URL>`），任一成功即停止；
  下载到临时文件后校验并解压，失败的镜像会切换到下一个，中途失败不会留下残缺的临时压缩包。
- 官方压缩包内带平台子目录（例如 `easytier-windows-x86_64/easytier-core.exe`），且 Windows 版还包含
  `wintun.dll`、`Packet.dll`、`WinDivert64.sys` 等运行库。模组会把**整个压缩包**解压到 `config/easytier/core/`
  （带 zip-slip 防护），然后递归定位 `easytier-core(.exe)`，并在 POSIX 系统上补齐可执行权限。
- 已存在可用核心时直接复用，不会重复下载；Windows 下会额外检查 `wintun.dll` 是否就位。
- 下载 / 解压期间主菜单顶部显示实时进度（阶段、版本、百分比、已下载与总大小、当前镜像），
  见下文“下载进度显示”；进度只由下载线程写、渲染线程读，不参与任何等待。
- 默认下载的 `v2.6.4` 是查询 GitHub Releases API 时最新的正式版（`v2.7.x` 当时为 prerelease）。
- 全部镜像失败时游戏照常运行，只是没有虚拟局域网；日志里有每个镜像的失败原因。下次启动游戏会自动重试，
  也可以手动删除 `config/easytier/core/` 中不完整的目录后再启动。

## 下载进度显示

- **采集**：`BinaryDownloader.ensureBinary(targetDir, force, version, listener)` 在传输过程中每约 250 ms
  或每 256 KiB 回调一次，内容为已传输字节、`Content-Length` 给出的总长度与当前镜像主机名；
  `DownloadProgress.downloading(...)` 把它打包成不可变快照，解压开始前再发一条
  `DownloadProgress.extracting(...)`。
- **发布**：Forge 侧的 `EasyTierDownloadStatus` 保存最新快照（`volatile` + 发布时间），由下载线程写入；
  `EasyTierService.ensureBinary` 在 `finally` 里调用 `clear()`，所以安装完成、失败或重启都不会留下
  “永远在下载”的假象。日志按 10% 一档记录一行，例如
  `EasyTier core v2.6.4 download: 40% (13106542/32657720 bytes via gh-proxy.com)`。
- **渲染**：`EasyTierTitleOverlay` 在主菜单（`TitleScreen`）的渲染后事件中读取快照
  （Forge 1.18.2 为 `ScreenEvent.DrawScreenEvent.Post`，NeoForge 1.21.1 为 `ScreenEvent.Render.Post` + `GuiGraphics`），
  绘制两行文本加一条进度条，没有下载时不绘制任何东西。总长度未知（服务器未给 `Content-Length`）时第二行显示
  `正在连接下载镜像…`，进度条改为来回滚动的指示块；解压阶段显示 `正在安装 EasyTier 核心 …` / `正在解压文件…`
  并以满格进度条收尾。进度条宽度取 `min(240, 可用宽度)`，同时避开右上角的配置按钮，小分辨率或大 GUI 缩放
  下自动收窄。
- **本地化 key**：`easytier.download.downloading` / `.extracting` / `.unknown` / `.unpacking`
  （`assets/easytier/lang/{en_us,zh_cn,zh_tw}.json`）。

## Windows 权限与防火墙告警优化（1.5.0）

### 问题出在哪

EasyTier 核心在 Windows 上创建 Wintun 虚拟网卡后，会尝试把自己加入 Windows 防火墙白名单，并创建网络适配器配置
（日志里的 `Failed to add Easytier to firewall allowlist ... 拒绝访问 (0x80070005)`）。这两步都需要管理员权限：

- 普通权限运行时，核心会先打一条 `WARN ... firewall allowlist`，随后虚拟网卡也创建失败并退出（`Failed to create adapter`）；
- 以前模组默认生成的配置带 `no_tun = true`，核心虽然能启动，但**根本没有虚拟网卡**，Minecraft 的流量无法走 EasyTier，
  同时这条告警仍会出现在日志里，玩家既看不懂也联不上机；
- 要求每位玩家“退出游戏、右键启动器以管理员身份运行”对不熟悉电脑的朋友门槛太高。

### 1.5.0 的做法（玩家角度：点一次“是”就行）

1. **默认真正启用 TUN 模式**：新生成的 `network.toml` 明确写入 `no_tun = false`。
2. **自动申请权限，不需要管理员身份启动游戏**：Windows 上核心启动时，如果游戏本身不是管理员，模组通过系统自带的
   PowerShell 调用标准 UAC 弹窗（`Start-Process -Verb RunAs`），**只把 EasyTier 核心以管理员身份运行**，Minecraft 本身仍是普通权限。
   弹窗是 Windows 自己的“是否允许此应用对你的设备进行更改”，点 **“是”** 后核心以管理员身份创建虚拟网卡并由 EasyTier
   自己写入防火墙白名单，不再出现“拒绝访问”告警，可以直接联机。无需下载任何额外程序，也无需手动修改防火墙。
3. **已经以管理员身份运行游戏时完全静默**：模组检测到当前进程已有高完整性令牌（`whoami /groups` 中的
   `S-1-16-12288` / `S-1-16-16384`）时直接启动核心，不弹任何窗。习惯“右键以管理员身份运行启动器”的玩家保持原样即可。
4. **拒绝或无法提权时给玩家看得懂的提示**：点“否”或 UAC 弹窗被系统阻止后，主菜单右侧会显示一张中文提示卡片
   （英文 / 繁体中文界面同样有本地化文案）：标题“EasyTier 需要管理员权限”或“未获得管理员权限”，正文用一两句话说明
   原因和操作（重新启动游戏，在提示中选“是”；或退出游戏后右键启动器选择“以管理员身份运行”）。不再是只有日志里才有线索。
5. **升级自动迁移旧配置**：1.4.0 及更早版本生成过的 `network.toml` 里写着 `no_tun = true`，单纯改默认值救不了老玩家。
   1.5.0 首次启动时会在 `[flags]` 表中把这一行**就地**改成 `no_tun = false`（注释、格式和未知字段全部保留），
   随后写入标记文件 `config/easytier/.tun-default-migrated`。迁移只做一次：之后玩家若**主动**把它设回 `true`，
   模组会尊重这个选择，不再改写文件；手动删除该标记文件可让迁移再次运行。
6. **高级退出选项 `no_tun = true`**：给不需要虚拟网卡的特殊用法（如仅看设备列表、子网代理、端口转发）。Windows 下此时
   模组会额外传入 EasyTier 官方的 `--use-smoltcp true`，核心改用用户态 TCP/IP 栈，不需要管理员权限、也不再尝试改防火墙
   或创建 Wintun（实测日志无任何 WARN / ERROR）。注意它**不会**为 Minecraft 创建虚拟网卡路由，普通游戏联机请保持 `no_tun = false`。
   提权路径与非提权路径互斥，不会出现 `no_tun = true` 却仍弹 UAC 的情况。

### 实现细节（维护者参考）

- `EasyTierProcessManager.start()`：`requestElevation = windows && !cfg.noTun && !alreadyElevated`；
  `useSmoltcp = windows && cfg.noTun`。普通启动直接 `ProcessBuilder`；需要提权时把核心交给 `WindowsElevation.start()`。
- `WindowsElevation` 把纯 ASCII 的 `easytier-elevate.ps1` 写到核心日志同目录，分两段运行：
  - 非提权的外层脚本用 `Start-Process -Verb RunAs -WindowStyle Hidden -PassThru` 拉起提权副本；被拒绝或失败时把
    `[EasyTierMC] Administrator permission was declined ...` 写进 `easytier-core.log` 并以退出码 1223 结束。
    外层通过轮询 PID 等待提权副本消失，因此 Java 持有的外层进程存活状态与核心保持一致；
  - 提权后的内层脚本以 `--config-file <文件> --rpc-portal <专属端口>` 启动 `easytier-core.exe`，把它的 stdout/stderr
    逐段拷入原来的 `easytier-core.log`（保持日志位置不变），并充当看门狗：看到停止信号文件 `easytier-core.stop`
    或 Minecraft 进程（`-ParentPid`）消失时用 `taskkill /T /F` 结束核心进程树、清理临时文件后退出。
    因为核心是提权进程，普通权限的 `Process.destroy()` 停不掉它，所以 `stop()` 改为写停止信号并等待外层退出。
- `CoreLogDoctor` 每次启动前在日志里追加 `[EasyTierMC] Launching EasyTier core ...` 标记，只分析最近一次启动之后的日志；
  `ELEVATION_DECLINED_MARKER` 判定为“UAC 被拒绝/失败”，`Failed to create adapter` / `Failed to create wintun` /
  `Failed to add Easytier to firewall allowlist` / `Failed to configure Windows Firewall for interface` 判定为“需要管理员权限”。
  两个加载器的 `EasyTierStatusMonitor` 在核心未运行且诊断为上述问题时向 `EasyTierTitleOverlay` 提供 `Issue`，
  主菜单据此绘制提示卡片（文案 key：`easytier.issue.elevation_declined.title/.body`、`easytier.issue.admin_required.title/.body`）。
- 仅 Windows 走提权逻辑；Linux / macOS 仍由系统权限（root 或 `CAP_NET_ADMIN`）决定，本次未为它们添加提权助手。

## 注意事项与已知限制

- **权限**：EasyTier 需要创建 TUN 虚拟网卡。Windows 下 1.5.0 起无需手动以管理员身份运行游戏：模组会在核心启动时
  弹出一次 UAC 确认框，点“是”即可；若拒绝，主菜单右侧会显示中文操作提示（详情见上文）。Linux/macOS 仍需要 root
  或相应能力（如 `CAP_NET_ADMIN`），权限不足时核心会报 `Failed to create adapter` 并退出，详见 `config/easytier/easytier-core.log`。
- **安全软件拦截**：UAC 弹窗由 Windows 自带 PowerShell 发起；极少数安全软件可能拦截脚本或弹窗。若提示卡片持续出现，
  可退出游戏后右键启动器选择“以管理员身份运行”，或把模组文件加入安全软件信任列表。
- **端口占用**：默认监听 TCP/UDP `11010`；若本机已有其他 EasyTier 实例占用该端口，核心会启动失败
  （日志 `failed to listen on tcp://0.0.0.0:11010 ... os error 10048`）。在 `network.toml` 的 `listeners`
  中改成其他端口（例如 `21010`）并重启游戏，或关闭占用端口的程序。联机各方不必使用相同监听端口。
- **版本号写错**：`easyTierVersion` 填了不存在的版本（如 `v9.9.9`）时，下载会因所有镜像 404 而失败
  （日志 `Failed to switch EasyTier to v9.9.9: ... Failed to download ... from all mirrors`，主菜单提示“配置更新失败”），
  **运行中的核心不受影响**；若此时重启游戏，自动启动会因为拿不到核心而不启动（面板隐藏）。
  把版本号改回 `v2.6.4` 即恢复，不会重复下载（已安装的同版本直接复用）。
- **配置生效时机**：修改 `network.toml` / `easytier-common.toml` 后**无需重启游戏**，保存后约 1~2 秒自动热重载；
  没有游戏内的启动/停止按钮（1.2.0 起已移除游戏内设置界面），启动状态由 `autoStart` 控制。
  热重载会重启核心，已在游戏里建立的多人会话会短暂断开，需要重新连接。
- **设备列表**：依赖官方压缩包中的 `easytier-cli`；如果整合包作者只保留了 `easytier-core` 而删掉了其他文件，
  面板会一直停留在“正在连接…”，删除 `config/easytier/core/` 后重启游戏会重新下载完整压缩包。
  面板显示的是 EasyTier 路由表里可达的设备，对端是否真正在线取决于 EasyTier 自身的路由与保活机制；
  延迟数值为路由表中记录的路径延迟（无路径延迟时回退到下一跳延迟），仅作参考。
- **非纯 Java 重写**：如“实现方式说明”所述，核心本体仍为官方 Rust 可执行文件，由模组自动下载并托管；
  未实现把 EasyTier 协议栈完整翻译为 Java 的工作。
- **加载器**：已实现 Forge 1.18.2、Forge 1.20.1、NeoForge 1.21.1 与 Fabric 1.18.2 / 1.20.1 / 1.21.1（六个端功能一致）；
  Fabric 版需要整合包同时提供对应版本的 Fabric API。所有加载器的模组 id 均为 `easytier`、配置文件名与键名相同，
  但分别运行在各自版本的 Minecraft 中，不共享同一个游戏实例；同一个实例中只能放对应加载器与对应 Minecraft 版本的那一个 jar。
- 自动下载的官方可执行文件受 EasyTier 项目自身许可证约束；本模组只负责下载与托管，不修改其二进制。

## 已验证内容（本机实测，Windows）

- **新增端构建（1.5.0，2026-12-27）**：
  - **Forge 1.20.1**：`forge1201/gradlew build --no-daemon`（JDK 17、Gradle 8.8、ForgeGradle 6.0.54、Forge 47.3.0）
    `BUILD SUCCESSFUL`，产出 `easytier-mc-forge-1.20.1-1.5.0.jar`（97,949 字节、63 个条目），含 `common` 全部类、
    Forge 适配类与 `EasyTierTitleOverlay`，`mods.toml` 展开为 `version="1.5.0"`，Manifest `Implementation-Version: 1.5.0`。
    构建曾发现 Groovy 模板展开 `mods.toml` 时缺少 `${file.jarVersion}` 属性，已在 `processResources` 中补充 `file.jarVersion`。
  - **Forge 1.20.1 专用服务器冒烟**：`forge1201/gradlew runServer --console=plain --no-daemon` 启动真实
    Minecraft 1.20.1 + Forge 47.3.0（日志 `ModLauncher ... forge 47.3.0`），模组配置被加载并生成
    `forge1201/run/config/easytier-common.toml`（`autoStart = true`、`easyTierVersion = "v2.6.4"`），
    最终输出 `Done (19.081s)!`；运行目录中没有生成 `config/easytier/`，没有启动客户端核心。
  - **Fabric 1.18.2 / 1.20.1 / 1.21.1**：`fabric/gradlew build --no-daemon`（JDK 21 运行 Gradle，Java 17/17/21 工具链，
    Loom 1.11.3）`BUILD SUCCESSFUL`；三个发布 jar 分别为 `easytier-mc-fabric-1.18.2-1.5.0.jar`（100,467 字节）、
    `easytier-mc-fabric-1.20.1-1.5.0.jar`（100,330 字节）、`easytier-mc-fabric-1.21.1-1.5.0.jar`（98,521 字节）。
    逐一检查：`fabric.mod.json` 的 `version` 已展开为 `1.5.0`，`environment` 为 `client`，entrypoint 与对应版本
    依赖范围正确；jar 内同时包含 `common`、Fabric 共用层、入口 `EasyTierFabricClient` 和对应渲染版本的
    `EasyTierTitleOverlay`；`javap` 抽查确认发布 jar 已被 Loom remap 为 Intermediary 名称（如 `net/minecraft/class_442`），
    而不是开发期的 Mojang 官方名。构建过程中发现并修复了两处构建脚本问题：子项目最初未把 `common/src/main/java`
    纳入源码集，以及 1.18.2 子项目最初未加入 `fabric-1.18.2/src/main/java`（导致首个 1.18.2 jar 缺少入口类，补上后重新构建并复查）。
  - **Fabric 1.21.1 / 1.20.1 / 1.18.2 真实客户端冒烟（开发运行 `:v1_21_1:runClient` / `:v1_20_1:runClient` / `:v1_18_2:runClient`，Windows）**：
    三个版本均启动真实的 Minecraft + Fabric 客户端，日志列出模组 `easytier 1.5.0`，`EasyTierConfigWatcher` 开始监听
    `run/config/easytier/network.toml` 与 `easytier-common.toml`。运行目录放入官方核心包 v2.6.4（`easytier-core.exe` + `easytier-cli.exe`）
    与测试用 `network.toml`（`hostname = "FabricNode"`、`ipv4 = "10.144.144.1"`、`listeners = tcp/udp 24010`、`no_tun = true`、
    测试用网络名与密钥）。该文件符合 1.5.0 对旧版默认配置的识别规则，启动时被一次性旧配置迁移改回 `no_tun = false`，
    因此三端实际走的是 TUN 模式：核心日志均记录 `[EasyTierMC] Launching EasyTier core (elevated=true, smoltcp=false)`、
    `new listener added listener=udp://0.0.0.0:24010` / `tcp://0.0.0.0:24010` 以及 `tun device ready dev="et_14_..."`，
    客户端日志记录 `EasyTier core binary ready ... (release v2.6.4)` 与 `EasyTier core started (running (pid ..., rpc portal 127.0.0.1:...))`。
    三端主菜单截图均确认右上角出现 `Edit EasyTier Config` 按钮，右侧设备面板显示 `EasyTier 1`、本机（金色圆点）
    `FabricNode` 与 `10.144.144.1`；菜单底部版本分别显示 `Minecraft 1.21.1` / `1.20.1` / `1.18.2`，均为 Fabric (Modded)。
  - **Fabric 1.21.1 额外验证**：把 `easytier-common.toml` 的 `autoStart` 从 `false` 改为 `true` 后，热重载监听线程记录
    `EasyTier started (autoStart enabled)` 并启动核心；状态监视器从启动初期的一次 `Cannot read ... yet` 恢复正常并记录
    `EasyTier device list is available again (1 device(s))`。点击 `Edit EasyTier Config` 后日志记录 `Opened EasyTier config in the system text editor`
    且系统记事本打开了对应的 `network.toml`（测试后已关闭记事本并结束客户端）。Fabric 1.18.2 / 1.20.1 为开启 `autoStart = true` 后直接启动，
    同样出现上述启动日志与主菜单设备面板；1.18.2 / 1.20.1 未单独点击按钮（与 1.21.1 共用 `fabric-shared` 的打开编辑器逻辑）。
    每次测试结束都确认 Java 客户端与模组启动的核心子进程无残留（仅保留测试机原有的用户 EasyTier 进程）。
  - **本轮未做**：Forge 1.20.1 客户端实际界面验证（构建与专用服务器冒烟通过，界面代码沿用 Forge 1.18.2 同一套；Fabric 三端已真机运行），
    以及两个客户端之间的真实虚拟局域网握手（测试为真实核心 + 单机路由列表，未做跨机联机）；Fabric 客户端测试使用预置的官方核心包，
    未重复等待模组自身的首次联网下载；下载逻辑与其它端共用 `common`。
- **构建**：`gradlew clean :forge:build --no-daemon` 成功，产出 reobf 后的 `easytier-mc-forge-1.18.2-1.4.0.jar`，
  内含 `mods.toml`、`pack.mcmeta`、Forge 适配类与 common 类，Manifest 含 `Implementation-Version: 1.4.0`。
- **首次启动自动下载不阻塞界面（v1.2.0，`gradlew :forge:runClient` 真实 Minecraft 1.18.2 + Forge 40.2.0）**：
  清空开发运行目录后启动，`18:36:05` 日志记录生成默认 `network.toml`；`18:36:12` 截图时 `config/easytier/core`
  尚不存在（正在下载），主菜单已完整渲染、右上角显示 `Edit EasyTier Config`、进程 `Responding=True`
  （截图 `docs/screenshots/title-during-first-download.png`）。下载于 `18:38:47` 完成（测试网络约 2 分 42 秒），
  自动启动核心 `running (pid 7800), rpc portal 127.0.0.1:7750`。该测试机上 `11010` 端口已被用户自己的其他
  EasyTier 实例占用，核心随后因监听失败退出，状态监视器只记录了一次警告，界面保持可用。
  说明：初版实现曾在下载期间占住渲染线程导致标题界面无响应；已重构为“准备锁 / 生命周期锁”分离并在锁外等待进程退出，
  上面的截图与日志是重构后的实测结果。
- **自动启动、设备面板、提示框与编辑器（v1.2.0 最终构建）**：在开发运行目录预置已下载的核心与一份**仅用于测试**的
  `network.toml`（`no_tun = true`、`dhcp = false`、`ipv4 = "10.144.144.1"`、`listeners` 为 TCP/UDP `21010`），
  启动客户端后自动启动核心 `running (pid 38688), rpc portal 127.0.0.1:31300`，核心日志显示成功监听 `21010`。
  中文主菜单截图 `docs/screenshots/main-menu-devices-zh.png`：右上角“编辑 EasyTier 配置”按钮，右侧面板标题 `EasyTier`、
  设备数 `1`，金色本机圆点与主机名 `Monad`（核心识别的系统主机名）、第二行 `10.144.144.1`，数据来自真实的
  `easytier-cli -o json route list` 查询。悬停按钮时提示框分两行完整显示“用系统文本编辑器打开 EasyTier 配置文件：”
  与完整路径 `F:\...\config\easytier\network.toml`（截图 `docs/screenshots/title-tooltip-zh.png`）。
  点击按钮后 Windows 记事本启动并打开 `network.toml`（进程标题 `network.toml - Notepad`），客户端日志记录
  `Opened EasyTier config in the system text editor: F:\...\config\easytier\network.toml`，测试后关闭了该记事本，
  配置文件未被模组改动。测试中发现并修复：提示框把换行当成单行导致超宽裁切（改用 `renderComponentTooltip` 传两行）；
  记事本启动因 stdin 重定向 `DISCARD` 在 Windows 非法而失败（已移除输入重定向），修复后均复测通过。
- **设备列表链路（v1.1.0 实测，v1.2.0 未改动）**：用官方 `easytier-core.exe`（`--no-tun true`、专用 RPC 端口）启动真实核心，
  模组 `EasyTierCli.queryDevices` 通过 `easytier-cli.exe -p <端口> -o json route list` 成功拿到本机设备；
  重复查询约 70 ms，核心停止后查询能正确报错而不是挂起。自测脚本对 JSON 解析器（转义、非法输入）、
  路由表清洗（中继过滤、去重、延迟优先级、主机名净化、排序）等共 25 项检查全部通过。**未做**两节点真实握手测试：
  本开发环境网络栈限制，第二个节点无法向本地监听地址建立隧道，“多台远端设备同时显示”只由构造的路由表数据
  验证了解析与渲染逻辑，未在真实双机环境中观察。
- **专用服务器冒烟测试（v1.2.0 最终构建）**：`gradlew :forge:runServer` 启动真实 Minecraft 1.18.2 + Forge 40.2.0 专用服务器，
  日志确认模组配置被加载并生成默认 `config/easytier-common.toml`（`autoStart = true`、`easyTierVersion = "v2.6.4"`），
  最终输出 `Done (14.722s)!`；运行目录中**没有**生成 `config/easytier/`，系统进程中也**没有**出现新的 `easytier-core`。
  该轮测试曾发现初版把自动启动监听器无条件注册，导致专用服务器也启动了核心；已将监听器与退出钩子移入
  `FMLEnvironment.dist == Dist.CLIENT` 守卫内并复测通过。
- **热重载五条路径（v1.3.0 最终构建，`gradlew :forge:runClient` 真实客户端，测试配置 `no_tun = true`、监听 `22010`）**：
  `22:29:44` 启动，`22:30:20` 监听线程开始工作，`22:30:38` 自动启动核心 `running (pid 36476), rpc portal 127.0.0.1:20182`
  并直接复用已下载的核心（日志 `... (release v2.6.4)`，**没有**重新下载）；`22:30:50` 起每 30 秒一条 `Watcher alive` 心跳；
  Forge 启动时按自己格式重写 `easytier-common.toml`（内容与默认值相同），监听线程只刷新了基线、未触发任何动作。
  ① `22:31:23` 把 `easyTierVersion` 改成 `v9.9.9`：0.8 秒内 `changed on disk` → `Installing EasyTier v9.9.9 (this can take a few minutes)`
  → `22:31:58` `Failed to switch EasyTier to v9.9.9: java.io.IOException: Failed to download easytier-windows-x86_64-v9.9.9.zip from all mirrors`
  + `EasyTier config reload failed (version v9.9.9)`（面板显示红色“配置更新失败”），期间运行中的核心没有被停掉。
  ② 改回 `v2.6.4`：`EasyTier v2.6.4 is already installed`，不重新下载。
  ③ `22:32:51` 把 `listeners` 端口 `22010` 改为 `22011`：`22:32:52` 停止旧核心 → 重启（`pid 38248`, portal 55895）
  → `22:32:53` `EasyTier config reloaded`（面板绿色“配置已更新”）。
  ④ `autoStart=false`：`22:33:08` 核心停止（`EasyTier stopped (autoStart disabled)`）；⑤ 改回 `true`：`22:33:22` 重新启动（`pid 37708`）。
  该轮开工前的回归：“启动后立刻强制重新下载 v2.6.4、之后修改版本号毫无反应”。根因是启动时读到了 Forge 正在改写的半截配置
  （只有 `autoStart` 没有 `easyTierVersion`）并当作基线，随后完整内容被判成“版本变更”而触发整包强制重下（约 2.5 分钟，
  期间监听线程阻塞在下载里，心跳和其它检测都停住）。修复：半截快照不建立基线；`core/.easytier-version` 标记记录已安装版本，
  同版本只重启不下载；监听线程改用配置里读到的版本号并**不强制**下载。修复后复测即上述结果。
- **未实测范围**：macOS / Linux 的实际运行（平台识别、资源命名与编辑器启动逻辑已按平台实现，但本机只有 Windows 环境）；
   本机管理员权限下的真实 TUN 网卡与真实双机联机流量（测试机上 `11010` 被用户自己的实例占用，且自动化环境无法完成
   真实握手）；游戏内已移除设置界面，故不再有相关点击流程。该轮（v1.2.0）测试用的 `no_tun = true` 只写在开发运行目录的测试配置里，
   当时模组生成的默认配置不包含它；1.5.0 起默认配置明确写入 `no_tun = false` 并自动处理 Windows 权限（见下文）。
- **核心下载进度显示（v1.4.0 最终构建，`gradlew :forge:runClient` 真实客户端）**：删除 `config/easytier/core`
  后启动，`22:56:34` 主菜单顶部出现两行进度——`Downloading EasyTier core v2.6.4` 与 `0%  (0.0 / 31.1 MB)`
  （镜像 `gh-proxy.com`），进度条 `125..302`（界面宽 427）。日志每秒一条布局与数值记录，依次可读到
  `detail='96%  (30.0 / 31.1 MB)'`；`22:58:35` 下载线程记录 `100% (32657720/32657720 bytes via gh-proxy.com)`
  （约 2 分钟），随即切到解压阶段 `Installing EasyTier core v2.6.4` / `unpacking the archive…`；
  `22:58:36` 解压完成并写出版本标记 `core/.easytier-version`（内容 `v2.6.4`，此前一直未覆盖到的**写入**路径
  本次实测通过），核心启动 `running (pid 41796), rpc portal 127.0.0.1:64070` 并成功监听 `23010`。
  下载结束后顶部进度立即消失（此后日志再无 `Download overlay`，右侧设备面板照常刷新）。
  同一轮的前一次运行（`22:52:54` 起下载）验证了“总大小未知”分支：显示 `Downloading EasyTier core v2.6.4 ...`
  与来回滚动的指示块。进度数据只来自下载线程发布的不可变快照（`EasyTierDownloadStatus`），渲染线程只读快照、不等待。

- **NeoForge 1.21.1（v1.4.0，`gradlew runClient --offline` / `runServer --offline`，Windows，真实 Minecraft 1.21.1 + NeoForge 21.1.249）**：
  - 构建：`gradlew build --offline --no-daemon` 成功，产出 `easytier-mc-neoforge-1.21.1-1.4.0.jar`；
    开发客户端日志显示模组以 `{easytier} 1.4.0` 加载，生成 `config/easytier-common.toml`（`autoStart=true`、`easyTierVersion="v2.6.4"`）
    与默认 `config/easytier/network.toml`，配置监听线程启动。
  - 首次下载进度：在核心尚未下载时启动，主菜单顶部居中显示 `Downloading EasyTier core v2.6.4`、`0% (0.3 / 31.1 MB)`
    与进度条（随后 `2% (0.9 / 31.1 MB)`），界面保持响应。本次测试网络直连 GitHub 很慢（约 7 KB/s），
    测试时改用与模组内置相同的 gh-proxy.com 镜像（约 180–220 KB/s，149 秒下完 31.1 MB 的官方压缩包）预置到开发运行目录，
    以继续验证后续功能；**模组自身在该网络上从直连开始自动回退到镜像的完整过程未在 NeoForge 轮次重新等待完成**
    （Forge 1.18.2 轮次已实测完整下载与解压）。
  - 自动启动与设备面板：预置官方核心后启动，日志 `EasyTier core binary ready: ... (release v2.6.4)`、`EasyTier core started (running (pid 40556), rpc portal 127.0.0.1:54023)`；
    核心日志显示监听 TCP/UDP `23010`。主菜单截图确认右上角 `Edit EasyTier Config` 按钮与右侧面板（标题 `EasyTier`、计数 `1`、
    本机设备 `Monad` / `10.144.144.1`），数据来自真实 `easytier-cli -p 127.0.0.1:41039 -o json route list` 查询。
    说明：默认 `11010` 端口在该测试机上被用户自己的 EasyTier 实例占用（`os error 10048`），测试配置把 `listeners` 改到 `23010/23011`，
    并在开发运行配置中加了 `no_tun = true`；模组默认配置与代码不含 `no_tun`。
  - 热重载：核心运行中修改 `network.toml` 的监听端口 `23010 → 23011`，日志依次出现
    `EasyTier config changed on disk, restarting the core` → `EasyTier core stopped` → `EasyTier core started (running (pid 39200), rpc portal 127.0.0.1:41039)`
    → `EasyTier config reloaded`，核心日志显示新监听 `23011`，主菜单面板随后仍正常显示设备。核心未运行时保存配置只记一条跳过日志、不会顺手启动核心（与 Forge 版行为一致）。
  - 专用服务器：`gradlew runServer --offline` 启动真实 1.21.1 NeoForge 专用服务器，模组列表含 `EasyTier MC 1.4.0 (easytier)`，
    最终输出 `Done (6.554s)!`；服务器日志没有任何 EasyTier 客户端初始化/监听/核心启动记录，核心日志未被写入，系统进程中没有新增 `easytier-core`。
  - **未实测范围（NeoForge 轮次）**：受桌面自动化前台限制，未在 NeoForge 客户端中实际点击配置按钮/悬停提示框（按钮绘制与点击回调已移植，
    Forge 1.18.2 版本已实测点击打开记事本与两行提示框）；未做两台真实 NeoForge 客户端之间的虚拟局域网握手与游戏内联机；
    未在真实 NeoForge 整合包启动器中测试发布 jar（开发运行加载的是同一 `sourceSets.main` 输出，发布 jar 由 `jar` 任务打包并已验证内容）。

- **Windows 权限 / 防火墙告警优化（v1.5.0，最终 jar 与真实官方 `easytier-core.exe` v2.6.4，Windows）**：
  - 构建：`gradlew :common:clean :common:jar :forge:clean :forge:build --offline --no-daemon` 与
    `neoforge/gradlew clean build --offline --no-daemon` 均 `BUILD SUCCESSFUL`；最终产物
    `easytier-mc-forge-1.18.2-1.5.0.jar`（98019 字节）与 `easytier-mc-neoforge-1.21.1-1.5.0.jar`（95322 字节）的 Manifest 均为
    `Implementation-Version: 1.5.0`，均已内嵌 `WindowsElevation`、`CoreLogDoctor`、`LegacyConfigMigration` 与三种语言的提示文案。
  - 根因复现：测试机当前进程 `isProcessElevated=false`。直接以 `no_tun = false` 启动真实核心（即使加 `--use-smoltcp true`），
    核心仍先输出 `WARN CORE: Failed to add Easytier to firewall allowlist ...` 然后 `Failed to create adapter` 退出；
    单独加 smoltcp 参数不能解决默认 TUN 模式的权限问题，因此改为对核心自动提权。
  - 默认配置与诊断（最终 `easytier-mc-common-1.5.0.jar`）：`TomlSerializer.serialize(defaults)` 含 `no_tun = false` 且读回 `false`；
    `CoreLogDoctor.classify` 对“管理员权限被拒绝”标记返回 `ELEVATION_DECLINED`，对包含 `Failed to add Easytier to firewall allowlist`
    的最近一次启动日志返回 `ADMIN_REQUIRED`；旧日志中的同类错误不会粘到后续成功启动上。
  - 旧配置迁移：带用户注释、`mtu` 与未知 `[custom] keep` 的旧配置（`no_tun = true # old default`）首次 `migrate` 返回 `true`，
    结果仅该行值变为 `no_tun = false # old default`，其他内容原样保留并生成 `.tun-default-migrated`；第二次返回 `false`；
    之后玩家手动改回 `true` 时保持 `true` 不被覆盖。
  - 退出选项 `no_tun = true`（非管理员、真实核心）：模组自动附加 `--use-smoltcp true`，日志回显 `no_tun = true`、`use_smoltcp = true`，
    成功监听本地 TCP/UDP 端口；`status=running`、`isRunning=true`、`isElevatedLaunch=false`、`diagnose=NONE`，`stop()` 后状态 `stopped`，
    核心进程无残留。整份日志中没有 `WARN`、`ERROR`、`firewall` 或 `adapter` 字样，确认普通权限用户态栈不再出现防火墙告警。
  - 提权托管脚本：从最终 jar 提取的 `easytier-elevate.ps1` 经 Windows PowerShell 语法解析 `errors=0`。内层（已提权分支）用真实核心实测：
    启动子进程、把 stdout/stderr 写入目标日志、收到停止信号后在 10 秒内结束核心树并清理临时文件；外层脚本在模拟去掉 UAC 的测试副本中实测：
    参数含中文与空格的路径可正确传递，外层在核心运行期间存活、核心停止后随即退出且无残留进程/临时文件。
  - **未在自动化环境实测的部分**：真正的 UAC 弹窗需要交互式桌面点击，本机自动测试未去点“是/否”，因此“管理员同意后由
    EasyTier 成功写入防火墙白名单并创建真实 WinTun 网卡、两台电脑实际联机”的完整链路，以及新版提示卡片在完整游戏窗口中的实际渲染，
    留待你在自己的电脑上做最终确认（Forge 与 NeoForge 共用同一份 `common` 核心启动与诊断代码，两个最终 jar 均已重新构建）。
  - 若想立即观察效果：保持新默认配置启动游戏，在 Windows 弹窗中选“是”，日志里应不再出现上述两条 `WARN CORE` / 权限拒绝告警；
    若点了“否”，主菜单右侧中文卡片会提示重新启动并选“是”，或退出后右键启动器以管理员身份运行。

## 界面截图

开发运行实测（简体中文界面，测试配置 `no_tun = true`、监听 `21010`；截图取自 1.2.1 构建，
1.3.0 只增加了热重载状态行、1.4.0 只在顶部增加下载进度行，布局与按钮位置未变）：

![首次启动下载核心期间的英文主菜单：界面保持响应，右上角已有 Edit EasyTier Config 按钮](docs/screenshots/title-during-first-download.png)

![中文主菜单：右上角“编辑 EasyTier 配置”按钮，右侧设备面板显示已连接的本机设备 Monad / 10.144.144.1](docs/screenshots/main-menu-devices-zh.png)

![悬停配置按钮：两行提示（操作说明 + 配置文件完整路径），同时可见设备面板](docs/screenshots/title-tooltip-zh.png)
