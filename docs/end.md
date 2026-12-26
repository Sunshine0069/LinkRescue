# LinkRescue 技术拆解 · 从按下 SOS 到指挥端看到现场

这份手册按当前工程的实际代码讲解。示例把 K80 Pro 叫作 **A01 现场端**，把 K40S 叫作 **B01 指挥端**。手机可以换，编号也可以换。想看怎么演示，读[四分钟演示稿](Stage15.md)。想知道为什么能这样运行，读下面的内容。

**先记住四件事。**

1. 两台手机装同一个 APK。选择角色后，页面内容、能做的操作和服务端接受的消息会跟着变。
2. 手机热点负责让设备互相访问。运行在 K40S 的两个程序分别负责调度和转发直播。只开热点、没启动服务，应用仍会连不上。
3. SOS、指令和对讲用 WebSocket，视频直播用 RTSP。即使指挥端显示“在线”，视频服务也可能没启动。
4. 项目里需要到第三方平台完成开发者认证、申请应用 Key 的核心功能是**高德定位和地图**。相机、麦克风、通知、局域网等由 Android 管理授权。两类授权不能互相替代。

## 阅读路线

| 想弄明白什么 | 从这里读 |
| --- | --- |
| 框架、页面和模块如何分工 | [一、整体架构](#architecture) · [二、Android 客户端](#android) |
| SDK 要去哪申请，手机会弹什么权限 | [三、接入和认证清单](#access) · [四、高德接入](#amap) |
| 为什么两台手机能互相找到 | [五、手机服务器和发现](#server) |
| 断网求助是否会丢，怎样接警、回复和提醒 | [六、控制连接](#control) · [七、SOS 和调度](#dispatch) · [八、提醒](#alerts) |
| 地名、地图、轨迹怎么实现 | [九、位置链路](#location) |
| 推流、播放、录制、弱网和对讲怎么实现 | [十、图传](#video) · [十一、录像和弱网](#record) · [十二、对讲](#ptt) |
| 数据存在哪里，怎么证明功能真的可用 | [十三、数据与诊断](#data) · [十四、复现与排查](#verify) |

<a id="architecture"></a>

## 一、整体架构 · 一套客户端，两种角色，两项服务

假设 A01 在现场，B01 在指挥点。A01 上报“我需要帮助”时，应该有人记住这件事，哪怕 B01 暂时没打开页面。A01 开始直播时，B01 又需要一条连续的视频通道。项目把这两件事分开处理。

~~~text
K80 Pro / A01                                      K40S / B01
现场端 APK                                          指挥端 APK
    │                                                   │
    ├── TCP 8000  HTTP、WebSocket ──► 调度程序 ◄──────────┤
    │                               │                  │
    │                             SQLite               │
    ├── UDP 38554 查询与应答 ◄──────► 调度程序的发现功能     │
    │                                                   │
    └── TCP 8554 发布直播 ──────────► MediaMTX ──拉流─────┘

               调度程序和 MediaMTX 都能在 K40S 的 Termux 中运行
~~~

**怎么理解“离网”？** 没有公网，手机之间仍有热点或 Wi-Fi 可用，本地调度与媒体服务就有通信路径。如果连这条本地路径也断了，A01 可以先保存求助，B01 无法立刻收到。地名、在线地图和部分定位能力还受外部数据源影响。项目没有实现卫星通信、蓝牙组网或无网络实时传输。

| 模块 | 采用的技术 | 为什么这么分工 |
| --- | --- | --- |
| Android 展示 | Kotlin、Jetpack Compose、Material 3 | 同一套代码按角色和状态更新界面 |
| 状态与异步 | AndroidViewModel、StateFlow、协程、Lifecycle | 网络回调、定位和页面共享状态，离开页面可停止相关工作 |
| 本机配置和记录 | Preferences DataStore、Room、应用私有文件 | 小设置、待发消息、轨迹和大视频分开存 |
| 发现与调度 | UDP、OkHttp、HTTP、WebSocket、JSON | 找地址、测连通、长期双向传消息 |
| 服务端 | Python、Uvicorn、FastAPI 或 Starlette、SQLite | 同一套调度规则在电脑和手机上运行 |
| 位置 | 高德 Android 合包、定位前台服务、地图控件、Compose Canvas | 获取位置、显示人员、记录并回放轨迹 |
| 图传 | RootEncoder、Camera2、H.264、AAC、MediaMTX、Media3 | 分别负责采集编码、转发、解码显示 |
| 对讲 | AudioRecord、AudioTrack、PCM、WebSocket 二进制帧 | 按住说话，服务器决定谁能发言 |
| 提醒与诊断 | RingtoneManager、VibratorManager、MediaCodecList、运行日志 | 播放系统提示音、振动、查询设备能力和运行状态 |

<a id="android"></a>

## 二、Android 客户端 · 页面为什么会自动更新

### 2.1 工程和依赖在哪里

只有一个 Android 应用模块 `:app`，包名 `com.zj.linkrescue`。最低 API 33（Android 13），编译和目标 API 均为 37。Java 源码兼容级别为 11，这不等于构建 Gradle 时必须安装 JDK 11。

- [settings.gradle.kts](../settings.gradle.kts) 指定下载依赖的位置。常规依赖走 Google 或 Maven Central，RootEncoder 对应的依赖组另外走 JitPack。
- [libs.versions.toml](../gradle/libs.versions.toml) 统一管理一部分版本。例如 `libs.amap.bundle` 就是高德合包的别名。
- [app/build.gradle.kts](../app/build.gradle.kts) 声明应用实际依赖、SDK 版本、Compose、KSP 和高德 Key 注入规则。看版本要同时看这两份文件。
- [主清单](../app/src/main/AndroidManifest.xml) 声明入口、权限、服务和高德元数据。[调试清单](../app/src/debug/AndroidManifest.xml) 允许演示所需的明文网络访问。当前部署使用 HTTP、WS 和 RTSP，不能直接把 Debug 的运行情况当作正式发布验收。

| 依赖或工具 | 工程使用的版本 | 在这里做什么 |
| --- | --- | --- |
| Android Gradle Plugin / Kotlin Compose 插件版本 | 9.5.3 / 2.2.10 | 构建 Android 应用、编译 Compose 页面 |
| Compose BOM / Activity Compose | 2026.02.01 / 1.13.0 | BOM 协调多个 Compose 库的版本，Activity 通过 `setContent` 载入界面 |
| Lifecycle Runtime Compose | 2.11.1 | 让页面按生命周期收集状态 |
| DataStore Preferences | 1.2.1 | 保存角色、编号、地址、画质和提醒偏好 |
| Room Runtime / Compiler / KSP | 2.8.5 / 2.8.5 / 2.3.16 | 用注解描述表和查询，构建时生成数据库访问代码 |
| OkHttp | 4.12.0 | 连接测试、WebSocket、底层 Ping |
| 高德地图定位搜索合包 | 11.3.100_loc11.3.101_sea9.8.1 | 代码实际使用地图和定位，地名来自定位结果 |
| RootEncoder | 2.6.5 | 相机预览、编码、推流、录像 |
| Media3 RTSP / UI | 1.11.2 | 收取直播、解码、显示 |

### 2.2 这算不算 MVVM

可以称为**以 ViewModel 和单向状态流为主的轻量 MVVM**。页面负责展示，状态模型负责调度，数据由本机数据库和服务器提供。项目直接在模型里调用网络和数据库，没有为每个功能都建立独立的 Repository、UseCase 或依赖注入层。

| 入口 | 大白话解释 |
| --- | --- |
| [RescueApp](../app/src/main/java/com/zj/linkrescue/TrackingService.kt) | 应用进程里的共享入口。它提供 ViewModelStore，延迟创建 TerminalModel。页面与持续定位服务拿到同一份模型，不必各开一条调度连接。 |
| [MainActivity](../app/src/main/java/com/zj/linkrescue/MainActivity.kt) | 打开 Compose 页面、处理系统授权、启动或停止定位。进入前台执行 model.start，退到后台执行 model.stop。 |
| [TerminalModel](../app/src/main/java/com/zj/linkrescue/TerminalModel.kt) | 保存当前终端状态，负责注册、连接、收消息、发消息、补发、上报位置和日志。 |
| [Console](../app/src/main/java/com/zj/linkrescue/Console.kt) | 根据当前身份和选中页面显示终端、调度、图传、诊断和对讲。用 rememberSaveable 记住页签等界面状态，BackHandler 处理返回。 |
| [主题](../app/src/main/java/com/zj/linkrescue/ui/theme/Theme.kt) 与 [导航和标题](../app/src/main/java/com/zj/linkrescue/TerminalChrome.kt) | 现场端用天蓝色，指挥端用紫罗兰色。换角色时预览主题，保存后持久化。告警红、在线绿等状态含义保持一致。 |

**举个例子。** B01 点“人工接警”，页面把事件编号交给模型。模型先保存待发记录，再把消息发给服务器。服务器更新数据库并回传新状态。模型用 `value.copy(...)` 生成一份新状态，`StateFlow` 通知正在观察它的页面，Compose 把按钮从“人工接警”换成“解除告警”。没有点击操作的 A01 也能同步看到变化。

协程可以理解成可暂停、可取消的任务。连接重试和待发检查跑在模型管理的任务里。阻塞网络探测和文件校验放到后台线程。图传对象由图传页持有，离页释放。普通页面退后台且没有持续轨迹任务时，控制连接会停止，所以不能承诺应用被关闭后仍能收到消息。

<a id="access"></a>

## 三、接入和认证清单 · 谁给谁授权

最容易混淆的是“开发者拿 Key”“用户给权限”“手机向调度服务注册”这三件事。

| 功能 | 开发者要申请什么 | 手机用户要做什么 |
| --- | --- | --- |
| 高德定位、位置转地名、人员地图 | 注册并认证高德开发者，创建应用，申请与包名和签名证书匹配的 Android Key | 阅读隐私提示。采集本机位置时授权定位。只查看队员已上传的位置不需要获取指挥手机自身位置 |
| Compose、Lifecycle、Room、DataStore、OkHttp | 本工程直接通过 Gradle 引入，无单独业务账号或 SDK Key | 使用网络功能时按系统要求允许局域网访问 |
| 摄像头预览、推流、录像 | RootEncoder 与系统相机、编解码能力，无需直播云平台账号 | 允许相机。只有需要声音时才允许麦克风 |
| 指挥端看直播 | Media3、本地 MediaMTX，无需另申请播放 Key | 允许访问局域网。仅收看直播不需要相机或麦克风 |
| 半双工对讲 | Android 音频接口和自建调度服务，无第三方语音账号 | 发言需要麦克风，只听不需要 |
| 响铃和振动 | 使用系统通知音和振动接口，无音频服务 Key | 检查系统通知音、音量、勿扰和振动策略 |
| 持续定位、轨迹记录 | 复用高德 Key，清单声明位置类型前台服务 | 在应用可见时开启，授予位置权限，允许通知便于从通知栏停止 |
| 服务端与发现 | 自己运行 Python、SQLite、MediaMTX，安装依赖即可，不需要购买本项目专用云实例 | 运行服务、连接同一个可信网络 |
| A01、B01 注册 | 无需短信、OAuth 或第三方账号 | 选择不同编号和身份，连接后程序自动向服务端登记 |

**编号不能证明身份。** 当前服务端能约束角色和操作顺序，但没有用户密码或设备证书校验。知道编号的人可能占用同编号连接。发现到一台能回答请求的服务器也不代表它可信。只在受控演示网络使用，避免传输真实敏感信息。

### 3.1 Android 权限怎么看

| 清单项 | 什么时候用 | 没有权限时的影响 |
| --- | --- | --- |
| `INTERNET`、`ACCESS_NETWORK_STATE`、`ACCESS_WIFI_STATE` | 访问网络、观察网络类型或状态。这些在清单中声明 | 能用网络接口不表示一定有公网。局域网也需要网络能力 |
| `ACCESS_LOCAL_NETWORK` | 项目面向 API 37。在 Android 17 及以上按需申请，连接本机 127.0.0.1 时跳过该申请 | 发现、连接其他手机可能失败，仍可离线保留求助。见 [Android 局域网权限](https://developer.android.com/privacy-and-security/local-network-permission) |
| `ACCESS_COARSE_LOCATION`、`ACCESS_FINE_LOCATION` | 打开定位时同时请求，代码接受近似或精确位置 | 没有授权就没有新坐标，仍可发送无位置求助 |
| `CAMERA`、`RECORD_AUDIO` | 预览、采集、对讲时按功能请求 | 拒绝相机不能推送现场视频。拒绝麦克风可选纯视频，仍可收听 |
| `FOREGROUND_SERVICE`、`FOREGROUND_SERVICE_LOCATION` | 声明持续定位服务及其类型 | 这些清单项不能代替实际的位置授权。见 [Android 前台服务类型](https://developer.android.com/develop/background-work/services/fgs/service-types) |
| `POST_NOTIFICATIONS` | 持续定位时提供通知和停止入口 | 本项目即使拒绝通知也会尝试开始记录，可在终端页停止。见 [Android 通知运行时权限](https://developer.android.com/develop/ui/compose/notifications/notification-permission) |
| `VIBRATE` | 消息振动，清单声明 | 系统仍可因勿扰或用户设置拦截 |

项目没有申请全盘存储权限，也没有声明 `ACCESS_BACKGROUND_LOCATION`。持续定位由用户在可见页面手动启动，靠位置类型前台服务延续。不能据此承诺应用可以在任意后台状态自行启动采集。

<a id="amap"></a>

## 四、高德 SDK 从申请到第一次定位

### 4.1 开发者先做的事

1. 登录[高德开放平台控制台](https://console.amap.com/)，完成开发者实名认证。[高德未认证账号公告](https://lbs.amap.com/news/permission-closed)说明未认证账号无法新增 Key。
2. 个人学习、研究和公司项目要按真实用途选择主体。个人认证和企业认证的适用场景、配额有差别，见[账号认证说明](https://lbs.amap.com/faq/account/certification/39670)。正式商用、代开发或对外交付前，另核对[技术服务许可和配额说明](https://lbs.amap.com/faq/advisory/authorization/43168)。拿到 Key 并不等于取得所有商业用途授权。
3. 在项目根目录执行下面的命令，找到实际构建变体对应的 `SHA1`。这是签名证书指纹，不能用 APK 文件的 SHA-1 摘要代替。

~~~powershell
.\gradlew.bat :app:signingReport
~~~

4. 在控制台创建应用，添加 **Android 平台 SDK** 类型的 Key。包名填 `com.zj.linkrescue`，根据控制台要求填写调试版和发布版签名指纹。换电脑、换签名或改 applicationId 后需要重新核对。操作以[高德 Android Key 申请指南](https://lbs.amap.com/api/android-location-sdk/guide/create-project/get-key)为准。
5. 在工程根目录已有的 `local.properties` 中追加一行，保留原来的 SDK 路径。下方只有占位符。改完重新构建并安装。

~~~properties
AMAP_ANDROID_KEY=替换为自己申请的Android平台Key
~~~

### 4.2 代码怎样拿到 Key

Gradle 读取本机属性 → 赋给 `manifestPlaceholders["amapKey"]` → 构建时替换清单里的 `${amapKey}` → 高德 SDK 读取 `com.amap.api.v2.apikey` 元数据。清单还注册了高德定位使用的 `APSService`。

| 安装来源 | 本工程的实际行为 |
| --- | --- |
| 普通 Debug 构建 | 从本机配置读取，没配置时为空 |
| 阶段十五的面试分发包 | [构建脚本](../termux/interview.init.gradle)主动清空 Key。用它演示调度即可，不依赖地图或地名 |
| 当前 Release 构建配置 | 默认占位值为空，未见针对 Release 的 Key 注入。还需处理正式签名、正确 Key 和网络配置后再验收 |

本地属性文件可以避免把真实 Key 写进源码，但写入清单的值会随 APK 分发。不要把真实 Key 写进面试文档、截图或公开仓库。

### 4.3 接入时容易漏掉的步骤

- 高德合包由 `implementation(libs.amap.bundle)` 引入。定位对象和地图控件分别初始化。项目先显示用途和隐私说明，用户同意后调用各自的 `updatePrivacyShow`、`updatePrivacyAgree`，再创建定位客户端或地图。见[高德定位 SDK 说明](https://lbs.amap.com/api/android-location-sdk/locationsummary/)。
- 定位 SDK 本身可以返回文字地址。工程开启 `setNeedAddress(true)`，没有再单独调用 Web 服务逆地理编码接口，也没有另外申请搜索、轨迹或猎鹰服务 Key。
- 调试顺序建议从安装包来源开始，再核对包名和签名、手机定位开关、运行时权限、网络与 SDK 错误码。只看到“暂未获取地名”时，先看坐标和采集时间。有坐标说明获取位置与获取地址的结果可能不同。


<a id="server"></a>

## 五、服务端和自动发现 · 两部手机怎么找到彼此

### 5.1 为什么手机上还要装 Termux

Termux 为 Android 提供命令行环境。项目用它在 B01 上运行 Python 调度程序和 MediaMTX。**安装 APK 只安装了客户端。** 启动调度和媒体服务还需要另外执行脚本。

| 组件 | 项目里如何接入 | 主要职责 |
| --- | --- | --- |
| [电脑入口](../server/main.py) | [桌面依赖](../server/requirements.txt) 使用 FastAPI 0.168.4、Uvicorn 0.58.0、websockets 17.4，测试还用 httpx | FastAPI 注册请求路径，Uvicorn 负责监听端口和运行程序 |
| [手机入口](../server/mobile.py) | [Termux 依赖](../termux/requirements.txt) 使用 Starlette 1.11.2、Uvicorn 0.58.0、websockets 17.4 | 手机环境缺少匹配的 Pydantic 原生预编译包，改用 Starlette 直接接入相同处理函数 |
| [调度逻辑](../server/dispatch.py) | Python 的 asyncio 处理多连接，sqlite3 写本地数据库 | 注册、收发、状态流转、去重、更新位置和同步事件 |
| [公共对讲频道](../server/radio.py) | 调度程序直接创建 Radio 对象 | 管理在线成员、当前发言人、语音包转发 |
| [MediaMTX 配置](../mediamtx/mediamtx.yml) | 单独运行媒体程序，手机端实测版本 1.23.0 | 现场端把流发进来，指挥端从同一路径读取。Python 不逐帧转发视频 |

这两个 Python 入口是两种部署选择。手机演示只需启动手机入口和媒体程序。连接表、话权和最新位置存在当前进程内，按单进程运行。如果简单开多个工作进程，不同用户可能分散到不同的连接表。

### 5.2 手机如何部署

电脑在工程根目录执行 `powershell -File termux/package.ps1`，得到 `build/linkrescue.tar.gz`。压缩包只包含后台代码、媒体配置、依赖清单和启动脚本。把它放进手机的 Download 目录。首次安装依赖时需要联网，后续启动无需重新下载。

~~~bash
# 新手机首次准备，在 Termux 里运行。先允许它访问下载目录。
termux-setup-storage
mkdir -p ~/linkrescue
tar -xzf ~/storage/downloads/linkrescue.tar.gz -C ~/linkrescue
bash ~/linkrescue/termux/install.sh

# 以后每次演示启动这条
bash ~/linkrescue/termux/start.sh
~~~

[安装脚本](../termux/install.sh) 安装 Python、pip、MediaMTX、curl 和手机端 Python 依赖。[启动脚本](../termux/start.sh) 校验地址与端口，生成临时媒体配置，启动两个子进程，检查 HTTP 健康接口和 RTSP 端口，再显示 `LinkRescue READY`。按 Ctrl+C 时清理两个进程和临时配置，保留 SQLite 数据库。已有 K40S 额外配了 `bash ~/start.sh` 快捷方式，新手机请用上面的完整路径。

### 5.3 谁开热点，地址怎么填

| 现场情况 | A01 的服务器地址 | B01 的服务器地址 |
| --- | --- | --- |
| A01 开热点，B01 连入并运行 Termux | B01 在 Wi-Fi 详情里获得的 IP | 127.0.0.1 |
| B01 自己开热点并运行 Termux，A01 连入 | A01 看到的热点网关，需确认允许访问 | 127.0.0.1 |
| 两机连接同一个路由器，B01 运行 Termux | B01 当前的 Wi-Fi IP | 127.0.0.1 |

`127.0.0.1` 只指操作它的这台设备。`0.0.0.0` 在启动脚本中表示监听本机所有 IPv4 接口，不能作为现场端要访问的目标地址。换热点后地址可能变化。

### 5.4 “自动发现服务器”按钮做了什么

[ServerDiscovery.kt](../app/src/main/java/com/zj/linkrescue/ServerDiscovery.kt) 使用系统 DatagramSocket。它只向本机和广播地址发少量查询，不需要知道对方的完整 IP。

1. 手机生成一次性的随机串，组成 `LINKRESCUE/1 FIND <随机串>`，向 UDP 38554 发送。包含本机回环地址、可用网卡的广播地址和受限广播地址。共三轮，每轮等约半秒。
2. 手机端服务启动时通过环境变量获得监听地址、控制端口和媒体端口。收到匹配请求后，原样带回随机串及两个端口。
3. 客户端取应答包的实际来源 IP，检查随机串、协议、私网或回环地址及端口。把同机重复返回的地址合并。
4. [设置页](../app/src/main/java/com/zj/linkrescue/Console.kt) 并发请求候选服务的 `/health`。只有一个可达结果就自动填入，多个可达结果供选择，用户点保存才替换配置。

随机串用来排除旧包和无关应答，不能证明服务器身份。热点屏蔽广播时还可以手动填 IP。桌面 FastAPI 入口没有这套 UDP 应答逻辑。

<a id="control"></a>

## 六、控制连接 · 两端怎么知道对方在线

### 6.1 接口一览

| 地址 | 用途 | 不能由此推出什么 |
| --- | --- | --- |
| `GET /health` | 快速测试调度服务，成功返回 `{"ok":true}` | 不能说明直播 8554 能用 |
| `GET /devices` | 查看设备角色、在线状态、位置和推流状态 | 登记过的设备可能已离线 |
| `GET /events` | 查询 SOS 和指令记录 | “服务端收到”不能代替人工操作 |
| `ws://主机:8000/ws` | 设备注册、实时双向消息、回执、位置与对讲 | 连接建立后还需要注册成功 |
| `rtsp://主机:8554/live/A01` | A01 发布，B01 按同一路径播放 | 端口开放不能证明 A01 正在推流 |

### 6.2 从点击保存到显示在线

[TerminalModel.kt](../app/src/main/java/com/zj/linkrescue/TerminalModel.kt) 通过 OkHttp 的 `newWebSocket` 建立连接。连接打开后先发送 `REGISTER`。服务端检查版本、编号和角色，把编号与角色写入 devices 表，把连接对象放进内存。返回 `REGISTERED` 时带上当前设备能看的事件。指挥端看到全部调度事件和设备，现场端只收到属于自己的事件。

同一编号重复登录时，新连接会替换旧连接。旧端收到 4001 后暂停重试，避免两台手机不停互相挤下线。同一编号不能随意改为另一个已登记角色。编号最长 32 位，只用英文字母、数字、下划线或短横线，避开 `SERVER` 和 `COMMAND`。

**心跳为什么有两层？**

- OkHttp 每 15 秒发一次底层 Ping，检查连接是否存活。
- 应用约每 10 秒发 `PROBE`，服务端回 `PROBE_REPLY`。根据对应编号算往返耗时。下一次探测时上一次仍没回复，模型把连接当作异常处理。
- 注册阶段约 16 秒超时。普通异常后按约 1、2、4、8 秒逐步延长等待，加少量随机浮动，最长约 30 秒。系统网络变化也会触发连接检查。用户主动断开时保持暂停。
- 重新注册后会同步事件，恢复已加入的对讲频道，报告推流状态，尝试上报仍然新鲜的位置，再处理待发消息。这个流程不会替你重新打开摄像头。

<a id="dispatch"></a>

## 七、SOS 与调度 · 怎样防丢、去重和确认

### 7.1 先看一条求助长什么样

下面是便于阅读的示例，缩短了编号，未包含位置。真实程序使用 UUID 生成编号。

~~~json
{
  "version": 1,
  "type": "SOS",
  "messageId": "m-101",
  "from": "A01",
  "to": "COMMAND",
  "needAck": true,
  "timestamp": 1798099200000,
  "payload": {
    "eventId": "s-900",
    "command": "",
    "result": "",
    "expires": 0,
    "locationAvailable": false,
    "reason": "MANUAL_SOS"
  }
}
~~~

- `messageId` 是这一条消息的编号。发送失败重试时沿用它，ACK 里的 `refId` 指向它。
- `eventId` 是整件事情的编号。“我求助”“我已接警”“我解除告警”是三条不同消息，但它们围绕同一件事。
- `to = COMMAND` 表示发给指挥角色。下发指令时则把目标写成具体设备，如 A01。
- `timestamp` 是消息时间，`expires` 是业务有效期。`expires = 0` 的求助不会按普通指令的截止时间删除。

### 7.2 模拟一次断网求助

| 步骤 | 程序具体做什么 | 用户看到什么 |
| --- | --- | --- |
| ① 长按两秒 | [Console.kt](../app/src/main/java/com/zj/linkrescue/Console.kt) 检查持续按压时间，提前松开就取消。达到两秒后调用 enqueue | 进度条走完 |
| ② 写入本机 | 生成消息，把整段 JSON 和归属信息写入 [Room 待发表](../app/src/main/java/com/zj/linkrescue/Storage.kt)。本机写入失败会提示 | 离线时待发数增加 |
| ③ 尝试发送 | drain 读取当前身份的记录。连接在线才发送，正常发出后约 5 秒没有业务 ACK 就可以再次尝试 | 可在诊断日志看到发送记录 |
| ④ 服务端处理 | [dispatch.py](../server/dispatch.py) 在 SQLite 事务中按发送者和消息编号去重，再检查事件编号，写入 RECEIVED | 服务端只有一条对应求助 |
| ⑤ 返回回执 | 服务端发送带 refId 的 ACK，客户端按归属和消息编号删除待发项。服务器同时向有关终端同步事件 | 待发归零，B01 出现待接警告警 |
| ⑥ 人工接警 | B01 发 SOS_ACCEPT，服务端检查原状态，更新操作员并广播 | 两边显示指挥端已接警 |
| ⑦ 解除 | B01 发 SOS_CLOSE，只有已接警的事件能解除 | 两端显示告警已解除 |

**最容易被追问的情况：服务端写成功了，回执却丢了。** A01 不知道对方处理到哪一步，只能保留原记录再发一次。服务端发现相同发送者和消息编号已经处理过，返回确认并同步已有结果。即便换了一条消息编号，同一设备同一个 SOS 事件编号也不会重复创建。这里追求的是“允许重复传输，让同一件事只生效一次”。

当前 SOS 收到明确 ERROR 时会保留并安排约 30 秒后再试，其他被拒绝的消息会提示并移出待发队列。设备掉电后能否恢复取决于本机数据库仍在、地址和身份一致、程序重新启动并能连接服务。没有能力保证任意情况下必达。

### 7.3 指令和回执有什么不同

B01 在人员卡片上选择一条预设指令，客户端默认给 5 分钟有效期，服务器要求到期时间晚于当前时间、不能超过 6 分钟。两部手机系统时钟相差太大会影响校验。过期后客户端停止补发，服务端也不再接受过期回复。

| 指令 | A01 确认后实际发生的事 |
| --- | --- |
| 上报当前位置 | 经过定位授权，拿到有效位置后再确认。正在持续定位时可用最近 30 秒内的位置 |
| 请确认现场情况 | 发送已确认回执 |
| 请返回集合点 | 发送已确认回执，不代表系统已检测到人员到达 |
| 请求现场视频 | 同意后跳到图传页，仍需现场人员手动启动采集 |

指令状态为 `PENDING → CONFIRMED` 或 `PENDING → DECLINED`。服务端会校验回复者是否为目标设备。界面根据截止时间识别“已过期”，它与主动拒绝含义不同。

<a id="alerts"></a>

## 八、为什么收到消息才响，刷新列表不会一直响

[MessageAlerts.kt](../app/src/main/java/com/zj/linkrescue/MessageAlerts.kt) 对比前后两份事件列表。用事件编号找到上一状态，再判断这次变化应不应该提醒当前角色。首次同步只建立基准，避免把历史记录全部播一遍。

| 哪个手机收到 | 触发提醒的变化 |
| --- | --- |
| 指挥端 | 新 SOS。自己下发的指令被确认或拒绝 |
| 现场端 | 自己的求助被接警或解除。发给自己的新指令仍在有效期内 |

设置页提供 SOS、调度两组开关，每组都有铃声和振动，默认开启，用 DataStore 自动保存。多个状态同一批到达时合并提醒。铃声通过 `RingtoneManager` 读取系统默认通知音，最长播放约 2.5 秒。振动通过 `VibratorManager` 和 `VibrationEffect` 产生两段短振动。

[ReminderStatus.kt](../app/src/main/java/com/zj/linkrescue/ReminderStatus.kt) 检查勿扰、通知音量和默认通知音，有限制时提示用户打开系统声音设置。没有接入第三方推送平台。应用不再维持调度连接时，不能依靠这个逻辑从后台唤醒应用提醒用户。

<a id="location"></a>

## 九、经纬度、地名、地图、轨迹分别怎么来

### 9.1 现场端如何上报位置

[LocationSource 与 TrackingService](../app/src/main/java/com/zj/linkrescue/TrackingService.kt) 包含两条定位路径，普通前台定位跟随 Activity，持续记录由用户启动前台服务。两者使用相同的高德定位封装。

1. 用户同意并完成授权后，创建 `AMapLocationClient`。设置每 5 秒请求一次，关闭定位缓存，开启地址返回。这个间隔是请求目标，无法保证每次都有有效结果。
2. 回调检查错误码、精度和经纬度范围。优先读取完整地址，没有时拼接省、市、区、街道和门牌号。地标优先用区域名，再考虑附近兴趣点，减少重复拼接。
3. 组装 `latitude`、`longitude`、`accuracyMeters`、`locationTime`、`coordinateSystem`、`source`。只有拿到地名才添加 `placeName`。
4. 连接在线且采集时间距现在 0 到 30 秒时发送 `LOCATION_REPORT`。旧位置显示“最后已知位置”。[位置详情组件](../app/src/main/java/com/zj/linkrescue/LocationDetails.kt) 把经度、纬度、精度、坐标系、来源和时间分别标注，例如把“高德 5”解释成“高德 · Wi-Fi”。
5. 发送 SOS 时把新鲜位置一起装进消息。若暂时没有，先发求助。后续有效定位可补到同一设备尚未关闭、且位置为空的 SOS 上。有位置的历史求助不会被每个新点覆盖。

**为什么能看到坐标却没有地名？** 坐标是设备估计自己在哪里，地名需要把数字转换为可读地址。无网络、SDK 没返回地址或旧记录没存地名时，客户端显示“暂未获取地名”。目前没有内置离线地址库。

### 9.2 指挥端如何画地图

[DispatchMap.kt](../app/src/main/java/com/zj/linkrescue/DispatchMap.kt) 用 Compose 的 AndroidView 承载高德 MapView。用户同意初始化地图后，页面按设备编号维护标记和精度圆，位置更新时移动已有标记，设备退出列表时移除标记。地图只直接使用 GCJ-02 点，避免不同坐标系混放造成偏移。其他坐标可以在列表查看。

蓝圈半径来自定位返回的精度米数。例如 ±75 米表示定位有不确定性，不能据此认定人就站在图钉中心。地图超过约 12 秒仍没加载完成时显示降级提示。页面暂停、恢复和销毁时同步调用地图控件对应的生命周期方法。

### 9.3 锁屏后怎么记轨迹，回放又是怎么做的

持续定位使用 `startForegroundService` 和位置类型通知。每次开始生成一个会话编号，点按归属、会话编号和采集时间写进 [TrailStore.kt](../app/src/main/java/com/zj/linkrescue/TrailStore.kt)。点击停止、身份变化或服务销毁时结束采集。服务采用 `START_NOT_STICKY`，进程被杀以后不承诺自动恢复。

[TrailPanel.kt](../app/src/main/java/com/zj/linkrescue/TrailPanel.kt) 按会话分组，读取按时间排序的点。Canvas 把经纬度换成相对平面位置，按可用尺寸缩放后画线。坐标系变化或两点间隔超过 30 秒就断开，避免把缺失数据画成一条走过的直线。可以拖动进度或每秒播放两个点。这里是路线示意，不等于离线导航。

断网时如果还能获得有效定位，轨迹可以继续写入本机。连接恢复时只上报新鲜位置，不会自动上传整段轨迹。曾经观察到锁屏采样中断，详见[阶段八记录](Stage8.md)。


<a id="video"></a>

## 十、从现场摄像头到指挥端第一帧

### 10.1 先把几个容易混淆的名字拆开

| 名称 | 用大白话说 | 在项目里从哪里接入 |
| --- | --- | --- |
| RootEncoder | 让 Android 手机能充当直播摄像机 | Gradle 通过 JitPack 引入 `com.github.pedroSG94.RootEncoder:library:2.6.5`，在 [MediaSession.kt](../app/src/main/java/com/zj/linkrescue/MediaSession.kt) 创建 RtspStream |
| Camera2、麦克风 | 提供原始画面和声音 | RootEncoder 使用 Camera2Source 和可选的 MicrophoneSource。本工程没有通过 CameraX 采集 |
| H.264 / AVC、AAC | 把连续画面和声音压小，降低传输量 | 推流端配置视频和音频编码参数，接收端按实际收到的轨道解码 |
| RTSP、RTP | 前者负责协商、开始和停止播放，后者负责承载实时媒体数据 | 发布和播放都选用 TCP，音视频包也走这条 TCP 通道 |
| MediaMTX | 接收现场端的流，让观看者从同一路径取流 | 运行独立程序并加载配置。Android 端通过地址使用它，无需集成服务商的云直播 SDK |
| Jetpack Media3 | 让指挥端充当直播播放器 | Gradle 引入 `androidx.media3:media3-exoplayer-rtsp` 和 `androidx.media3:media3-ui`。前者支持 RTSP，后者提供 PlayerView |

这条链路不需要申请直播账号、推流密钥或购买云流量。实际使用仍要满足相机、麦克风授权要求，还要保证热点的传输能力。推流和播放使用同一地址，例如 `rtsp://10.85.1.65:8554/live/A01`。如果播放器和服务就在同一台手机上，主机部分可以是 `127.0.0.1`。

### 10.2 点“开始推流”后发生了什么

1. [VideoPanel.kt](../app/src/main/java/com/zj/linkrescue/VideoPanel.kt) 根据角色显示操作区。现场端选择清晰度、是否带声音，检查对应权限。只看自己的预览时不需要指挥端在线。
2. [Publisher](../app/src/main/java/com/zj/linkrescue/MediaSession.kt) 把 Camera2Source 交给 RtspStream。需要声音时使用 MicrophoneSource，关闭声音时使用 NoAudioSource，并把 RTSP 客户端设为仅视频。这样用户关掉麦克风时就没有现场音频轨道。
3. 调用 `prepareVideo` 设置宽高、目标码率、帧率、两秒关键帧间隔和旋转角度。码率从界面上的 kbps 乘 1000 转成 SDK 接收的 bps。开启帧率限制。有声时按 44.1 kHz 单声道准备音频。关键帧可以理解为一张能独立解码的完整画面，新接入的播放器需要合适的起点才能出图。
4. `startPreview` 把画面送到本机 TextureView，`startStream` 把编码后的内容发给服务器。MediaMTX 配置限定路径为 `live/[A-Za-z0-9_-]{1,32}`，并关闭 `overridePublisher`。已有 A01 在推时，第二个发布者不能直接顶掉它。
5. 通过 ConnectChecker 回调判断连接结果，并用控制消息 `STREAM_STATUS` 报告 `CONNECTING`、`LIVE` 或 `STOPPED`。等待连接设有 15 秒超时。每次启动带一个新的内部标记，旧连接迟到的回调不能改写新一轮状态。

| 档位 | 配置宽 × 高 | 每秒帧数 | 视频目标 kbps | 开启声音时的音频 kbps |
| --- | --- | ---: | ---: | ---: |
| 高清 | 1280 × 720 | 25 | 1800 | 64 |
| 标准 | 854 × 480 | 20 | 700 | 48 |
| 窄带 | 320 × 240 | 10 | 180 | 24 |

表格给出的是编码配置。竖屏采集还要考虑旋转。高清有声的目标合计约 1.864 Mbps，实际流量随画面、编码器和协议开销变化。有人观看时，服务器还得把收到的流再发给观看者。

### 10.3 指挥端显示“直播中”，为什么还可能没画面

“直播中”来自控制连接。要确认直播真的看得到，还需要检查接收端是否收到媒体轨道、是否解码出了第一帧。

- [Receiver](../app/src/main/java/com/zj/linkrescue/MediaSession.kt) 用 `ExoPlayer.Builder` 创建播放器，给 `RtspMediaSource.Factory` 设置 LiveSocketFactory、强制 RTP 走 TCP、设置 8000 毫秒超时。用直播地址创建媒体源，再依次调用 `setMediaSource`、`prepare`、`play`。
- 监听轨道变化、视频尺寸和首帧回调。只有当前播放器的回调才生效。发生播放错误或播放结束时释放对应资源。有视频没声音，先看发布端有没有开启音频，再看播放端有没有音频轨道。
- [LiveSocketFactory.kt](../app/src/main/java/com/zj/linkrescue/LiveSocketFactory.kt) 单独处理直播 RTSP 响应。部分时间戳信息可能让播放器算错音视频起点。这里把可选的 `RTP-Info` 响应头改为等长的其他名称，让接收端按各轨道首包确定起点。处理范围只限这条直播连接，不会重新编码视频，也没有改全应用的网络请求。

### 10.4 竖屏视频为什么不再塞进正方形

[VideoGeometry.kt](../app/src/main/java/com/zj/linkrescue/VideoGeometry.kt) 负责计算画面比例，[VideoPanel.kt](../app/src/main/java/com/zj/linkrescue/VideoPanel.kt) 按比例安排预览或播放器容器。预览遇到 90° 旋转要交换宽高。接收端用播放器返回的显示尺寸，按 `宽 × 像素宽高比 ÷ 高` 计算，避免重复旋转。

例如可用宽度为 360 dp，16∶9 横屏画面需要约 203 dp 高，9∶16 竖屏画面需要 640 dp 高。两种画面都放进 360 dp 的正方形，必然有一边留下较多空白。现在常用按钮放到上方，下方容器跟着画面变化。预览使用 Adjust，[播放器布局](../app/src/main/res/layout/live_player.xml) 使用 texture_view 和 fit，保留画面边缘，避免拉伸或裁掉现场信息。视频源本身带的黑边仍会保留。

### 10.5 切后台和断线要分开看

Compose 用 `remember` 保留当前页面的发布器和接收器，通过 `LifecycleStartEffect` 在页面停止或移除时释放它们。因此锁屏后持续推流不能按前台定位服务的行为来推断。摄像头出错时，正在推流且没有录像的场景有有限次数的重试，最多三次。[MediaRecovery.kt](../app/src/main/java/com/zj/linkrescue/MediaRecovery.kt) 中有恢复逻辑，但不能仅凭存在这个文件就认为所有断流都能自动续播。控制连接恢复后仍要核实推流和首帧，必要时重新推流、重新播放。

<a id="record"></a>

## 十一、本地录像与弱网调节

### 11.1 为什么录像先存成临时文件

[Clips.kt](../app/src/main/java/com/zj/linkrescue/Clips.kt) 的 ClipRecorder 支持单独录像，也可在推流时录像。它复用现场端的采集和编码能力，不要求指挥端再把直播下载回来。

1. 根据本机设备编号生成稳定的 UUID 目录，写到 `noBackupFilesDir/clips/设备对应目录/`。不同编号的录像分开列出。
2. 录制中先用 `.part` 临时文件。停止后等待录像写完，使用系统 MediaMetadataRetriever 检查有没有视频轨道、时长是否大于零。
3. 通过检查的文件才改为 `.mp4`，无效文件清理掉。这样列表里更少出现点开就报错的半成品。异常退出前还没写完的内容仍可能丢失。
4. 回看使用系统 VideoView 和 MediaController。文件放在应用私有目录，不需要相册读取权限，不会自动上传服务器。卸载或清除应用数据会影响这些录像。

### 11.2 它怎么知道网络变差了

[BitratePolicy.kt](../app/src/main/java/com/zj/linkrescue/BitratePolicy.kt) 判断的是推流端有没有来不及发出去的数据。每秒检查发送缓存的占用比例，以及 SDK 累计丢弃的视频和音频帧数有没有新增。

| 观察结果 | 当前策略 |
| --- | --- |
| 缓存连续两次达到 20%，或出现新增丢帧 | 目标码率降到当前的 75%，最低为该档初始码率的一半 |
| 缓存不高于 5% 且连续八次满足恢复条件 | 增加初始码率的 10%，最多恢复到初始值 |
| 处于中间区间 | 暂时保持，避免频繁升降 |

比如高清档从 1800 降到 1350 kbps，持续稳定后每次加 180，依次到 1530、1710、1800。这个例子在[阶段九记录](Stage9.md)中可以对照。界面还支持手动减半和恢复。这里调整的是编码器的目标码率，分辨率不会自动从高清切到窄带。目标值、实际吞吐量和观众端延迟是三个不同指标。

<a id="ptt"></a>

## 十二、按住说话的对讲是怎么做的

对讲和直播有声是两套功能。直播声音跟着 RTSP 视频走，对讲把短小的原始语音包放在现有 WebSocket 中。一个公共频道同一时刻只允许一个人发言，这种模式叫半双工。它没有接入第三方 RTC 平台，无需申请 AppID 或房间令牌。

### 12.1 为什么按下按钮后要先等一下

1. [RadioPanel.kt](../app/src/main/java/com/zj/linkrescue/RadioPanel.kt) 处理加入、按下、松开和离开。加入时发 `PTT_JOIN`，长按时发带请求编号的 `PTT_REQUEST`。
2. [server/radio.py](../server/radio.py) 判断谁是当前发言人，把频道状态用 `PTT_STATE` 发给成员。另一台手机已经在说话时，后来的人不能同时占用频道。
3. [Radio.kt](../app/src/main/java/com/zj/linkrescue/Radio.kt) 核对发言人和请求编号，确认是这次按住获得的话权才打开麦克风。等待约 3 秒没拿到话权就超时。用户已经松手时，迟到的许可也不应该让手机突然录音。
4. 松开发 `PTT_RELEASE`，退出发 `PTT_LEAVE`。服务端在断开连接时回收话权，并设置约 30 秒的单次占用上限，避免有人掉线后整个频道一直被占用。

### 12.2 说的一句话怎么变成对方听到的声音

Android 自带的 AudioRecord 使用 VOICE_COMMUNICATION 音源，以 8000 Hz、单声道、16 位 PCM 采集。PCM 可以理解为直接记录每次采样的数值。每个样本两字节，所以 40 毫秒是 `8000 × 2 × 0.04 = 640` 字节，每秒约 25 包，原始音频约 128 kbps，另有网络开销。

发送端把语音作为二进制帧发出，服务器检查发言资格后转发给其他成员。接收端用 AudioTrack 播放，按语音内容、媒体用途配置。听不到声音时也要检查**媒体音量**和蓝牙输出设备。选用通信音源并不保证所有手机都有相同的回声消除效果。

### 12.3 为什么对讲不补发

客户端接收队列最多放六包，满了丢掉最早的包。六包只相当于约 240 毫秒的原始语音，这不是端到端延迟保证。服务器也限制语音队列，满时放弃新语音包，优先保证频道状态。发送端还检查 WebSocket 积压，达到 6400 字节时触发拥塞保护。现场求助需要留下记录，而实时对讲如果积压几秒再播，可能把已经过时的指挥话语当成当前指令。


<a id="data"></a>

## 十三、数据存在哪里，重启后还剩什么

| 数据 | 保存位置和接入方式 | 重启或断线时会怎样 |
| --- | --- | --- |
| 身份、服务器地址、画质、提醒开关 | [Storage.kt](../app/src/main/java/com/zj/linkrescue/Storage.kt) 用 `preferencesDataStore("terminal")` 创建偏好存储，写入用 edit，读取用 Flow | 下次启动读取保存值。临时修改表单和保存配置要区分 |
| 尚未确认的业务消息 | Room 的 `rescue.db`，通过实体描述待发表，通过 DAO 执行增删查 | 进程重启仍能读取。切换服务器或身份时，原来的待发项不会擅自发到新目标 |
| 本机轨迹 | [TrailStore.kt](../app/src/main/java/com/zj/linkrescue/TrailStore.kt) 使用独立的 `trails.db`，从版本 1 升到 2 时增加地名与来源字段 | 本机可以回看历史。独立建库让轨迹改表时不必同时改动 SOS 待发表 |
| 视频文件 | 本机私有 clips 目录 | 正常结束并通过校验的录像可回看。指挥端不能通过事件列表取回它 |
| 设备角色、事件、已处理消息编号 | 服务端 SQLite 的 devices、events、receipts 三张表。`LINK_DB` 指定数据库，默认文件名为 `linkrescue.sqlite3` | 使用原数据库文件重启可以保留记录。设成 `:memory:` 时退出即丢失 |
| 在线连接、设备最新位置、直播状态、话权 | Python 进程内存 | 服务端重启后需要重新注册、上报和加入。已写入事件的位置与在线设备的最新位置是两份数据 |
| 对讲语音、诊断日志 | 语音使用短队列，TerminalModel 只保留最近 200 条内存日志 | 没有服务器语音历史回放，进程重启也无法通过界面取回上次日志 |

**为什么用三种手机存储？** 一个开关只需要记住是开还是关，用 DataStore 就够。待发消息要按归属查找、按编号删除，轨迹要按时间查询，适合 Room。视频可能很大，按文件写入和播放更方便。Room 底层仍然使用 SQLite，KSP 在编译期间根据注解生成访问代码，手机运行时不需要再安装一个数据库服务。

### 13.1 诊断页面的数字怎么读

- [CodecPanel.kt](../app/src/main/java/com/zj/linkrescue/CodecPanel.kt) 通过系统 `MediaCodecList.REGULAR_CODECS` 枚举常规编解码器，过滤别名，检查 AVC 编解码和 AAC 编码能力。列表说明手机声明支持哪些能力。要判断某次推流是否成功，还得看实际初始化、推流回调和对端画面。
- `PROBE` 往返耗时是手机发出探测到收到服务器回复的时间。视频还有采集、压缩、转发、缓冲、解码和显示，不能拿这个数当视频延迟。
- 本机待发归零说明对应记录已经移出待发表。判断对方是否接警，要看事件状态和操作人。判断对方是否看过画面，要在观看端核实首帧。
- 定位看采集时间、坐标系和精度，不能只看地名。提醒先用本机测试，再从另一台设备实际下发一条新指令，分别验证系统输出和消息触发。

<a id="verify"></a>

## 十四、如何复现、排查和说明项目能力

### 14.1 拿到新电脑和两台手机，按什么顺序验证

1. 打开工程完成 Gradle 同步，确认本机 Android SDK 可用。想演示真实地图和定位，先按第四节配置与签名匹配的高德 Key。只看调度流程可以先跳过这一步。
2. 在项目根目录执行以下命令构建普通 Debug APK 并运行本地单元测试。真机测试和服务器测试要单独进行。

~~~powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
~~~

3. 两台手机安装同一个 Debug APK。按第五节在 K40S 启动服务，保持 Termux 运行。K80 Pro 开热点，K40S 接入。先在 K40S 用本机地址测服务，再让 K80 Pro 自动发现或手填 K40S 的地址。
4. 现场端保存 A01，指挥端保存 B01。确认两边在线、指挥端能看到 A01。用测试身份断开 A01 的应用连接，长按 SOS，确认待发增加。重连后看待发归零、B01 只出现一件求助，再接警、下发指令、回复、解除。
5. 单独测媒体。先在 A01 预览，再推标准档无声视频，B01 选择 A01 播放，确认画面随现场变化。然后再测带声推流、录像回看、停止后的资源释放。测试对讲前先停止带声推流，减少同时占用麦克风对排查的干扰。
6. 有定位授权和合适安装包时，再验证坐标、地名、地图、轨迹与回放。最后保留热点、断开公网重测，单独记录还能使用的功能。关闭热点会同时切断局域网，属于另一种测试。

### 14.2 遇到现象先看哪里

| 现象 | 先检查 | 怎么缩小范围 |
| --- | --- | --- |
| K40S 能连，K80 Pro 失败 | 在 K80 Pro 访问 `http://K40S当前IP:8000/health` | 本机成功只证明程序在运行。远端打不开就查 IP、热点隔离、监听地址、局域网权限。能打开再查应用配置、注册日志 |
| 自动发现为空，手填能连 | UDP 38554 和广播路径 | 广播可能被过滤。HTTP 和 WebSocket 仍可用，保留手填地址即可 |
| 两台设备互相挤下线 | 编号是否相同，是否出现 4001 | 给现场端和指挥端不同编号，核对已登记角色 |
| 看到在线但直播失败 | MediaMTX 是否运行，8554 是否可达，路径是否为同一个现场编号 | 先确认本机预览，再看发布回调、播放轨道、首帧。8000 正常不能证明 8554 正常 |
| 经纬度正常，地名为空 | 采集时间、定位结果地址字段、网络条件 | 地址解析可能暂时不可用。保留原坐标和精度，不猜地名 |
| 地图和定位同时不可用 | 是否为清空 Key 的面试包，包名、签名、隐私同意、系统授权 | 先检查构建和 SDK 错误信息，再分别排查地图加载与定位 |
| 事件变化但手机没响 | 对应事件的铃声与振动开关、系统音量、勿扰模式 | 初次同步和重复消息可能不会提醒，用真正的新事件测试 |
| 断网后待发一直不降 | 当前连接、地址和身份、ACK 或 ERROR 日志 | 恢复原来的目标和身份再观察。不要为了重连就清除应用数据，未发求助和本机记录可能一起丢失 |

### 14.3 哪些材料能证明什么

| 要核对的内容 | 可以从这些地方看 |
| --- | --- |
| 消息重试、去重、调度状态 | [待发测试](../app/src/androidTest/java/com/zj/linkrescue/OutboxTest.kt)、[服务端流程测试](../server/test_flow.py)、[双端调度测试](../app/src/androidTest/java/com/zj/linkrescue/DualDispatchTest.kt) |
| 位置信息和轨迹存储 | [位置显示测试](../app/src/test/java/com/zj/linkrescue/LocationDetailsTest.kt)、[轨迹数据库测试](../app/src/androidTest/java/com/zj/linkrescue/TrailStoreTest.kt)、[阶段八记录](Stage8.md) |
| 比例、首帧、媒体链路、弱网策略 | [比例计算](../app/src/test/java/com/zj/linkrescue/VideoGeometryTest.kt)、[视频画面](../app/src/androidTest/java/com/zj/linkrescue/VideoFrameTest.kt)、[媒体回环](../app/src/androidTest/java/com/zj/linkrescue/MediaLoopTest.kt)、[码率策略](../app/src/test/java/com/zj/linkrescue/BitratePolicyTest.kt) |
| 对讲、提醒 | [手机对讲测试](../app/src/androidTest/java/com/zj/linkrescue/RadioTest.kt)、[服务端话权测试](../server/test_radio.py)、[提醒规则测试](../app/src/test/java/com/zj/linkrescue/MessageAlertsTest.kt) |
| 面试用双机流程 | [演示测试](../app/src/androidTest/java/com/zj/linkrescue/InterviewDemoTest.kt)、[阶段十五说明](Stage15.md) |

测试文件说明工程设计了哪些验证场景。实际通过情况应结合当次测试报告和设备记录判断。[阶段十五](Stage15.md) 里 48 秒的双真机录屏使用 USB 转发、独立测试数据和 K40S 临时内存库，只断开应用控制连接。它展示了待发、重连、接警、回复和解除，没有模拟杀进程或打开飞行模式，也没有录制相机、麦克风、定位。面试说到纯热点运行和媒体效果时，应分别展示相应实测结果。

### 14.4 面试时怎么概括这个项目

> 我把同一个 Android 应用做成现场端和指挥端。两台手机通过热点互通，其中一台用 Termux 跑调度服务和视频转发服务。现场发求助时，先存进手机，服务端记下来以后再回执。即使回执丢了，重发也能靠编号去重。直播用 RootEncoder 推到 MediaMTX，指挥端用 Media3 播放。对讲由服务器控制谁能说话，语音过期就丢掉。地图和地名用高德，轨迹保存在本机。没有公网时，只要两台手机还能互访，就能继续做本地调度。连热点也断了，就只能先把求助留在手机上，等重新连接。

**交付边界。** 当前方案适合在受控局域网中演示。正式部署前还要补足设备身份核验、角色授权、传输保护、正式包配置、位置和录像的数据管理，并验证长时间锁屏、热点切换、服务重启和多机并发。演示时不要把设备编号登记说成实名登录，也不要把应用内提醒描述为进程被终止后仍能到达的系统推送。
