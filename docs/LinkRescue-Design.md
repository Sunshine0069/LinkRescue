# LinkRescue 应急通信助手｜产品与技术设计方案 V1.0

> 设计稿 · 2026-12-23 · Android 面试演示原型  
> 开发预算为一人使用 Android Studio 和 Codex ACP 辅助开发 1～2 天，每天约 9 小时。本文记录设计与验收目标，尚未接入 SDK、编译或进行双机实测。原型仅供演示，不能用于真实应急救援保障。

**现场可见，通信可达，求助可追踪。**

第一天跑通定位、调度、离线 SOS 补发和人工接警。第二天优先跑通真实音视频回传，再完善编解码诊断、低码率模式和地图。用同一个 APK 切换角色，Windows 电脑运行本地服务，无需购买云服务器。

## 1. 产品定位与业务场景

[云天智能天通应急指挥系统](https://www.yuntianzn.com/products_detail/22.html)涉及单兵视频回传、实时定位、移动指挥、集群对讲和低带宽视频传输。参考其[应急救援场景](https://www.yuntianzn.com/yjjy.html)，本项目围绕一名巡查人员发现险情后的通信过程展开。

| 设备 | 角色 | 主要任务 |
|---|---|---|
| 红米 K80P | A01 现场终端 | 采集位置、求助、确认指令、回传现场音视频 |
| 红米 K40S | B01 移动指挥终端 | 查看人员、接警、下发指令、观看现场画面 |
| Windows 电脑 | 本地通信服务器 | 设备注册、事件持久化、消息路由、媒体转发 |
| 任一手机的诊断页 | 开发与调试 | 查看 SDK 状态、错误、日志和参数来源 |

```mermaid
sequenceDiagram
    participant A as 现场终端 A01
    participant S as FastAPI
    participant M as MediaMTX
    participant B as 指挥终端 B01
    A->>S: 注册并周期上报位置
    B->>S: 注册并同步未处理事件
    S->>B: 更新现场人员位置
    A->>S: SOS 求助
    S->>S: 去重并保存告警
    S-->>A: 服务端已接收
    S->>B: 推送告警
    B->>S: 人工确认接警
    S-->>A: 指挥端已接警
    B->>S: 请求现场视频
    S->>A: 下发请求
    A-->>S: 用户同意执行
    A->>M: 发布 H.264 和 AAC
    A->>S: 推流连接已建立
    S->>B: 通知可尝试观看
    B->>M: 请求拉流
    M-->>B: 返回实时媒体
```

### 能力边界

- 真实实现目标包括手机定位、WebSocket、事件持久化、断线补发、摄像头与麦克风采集、编码、RTSP 推拉流和设备能力查询。
- 窄带模式调整真实编码目标。只有实际施加网络限速并验证后，才能标注“模拟限速 384 kbps”。人工延迟和模拟轨迹也须单独标识。
- 不宣称天通卫星接入、北斗短报文、RTK 厘米级定位或真实卫星链路性能。普通手机融合定位不能证明使用了某一卫星系统。
- 缺失参数显示“--”或“暂不可用”。配置值、设备能力、实际运行结果分开展示。

## 2. 现有项目基线

| 检查项 | 当前状态 | 设计决策 |
|---|---|---|
| [应用配置](../app/build.gradle.kts) | 单模块 `:app`，包名 `com.zj.linkrescue`，minSdk 33，compileSdk / targetSdk 37，Java 11 | 保留，先确认 K40S 系统版本。若为 Android 12，再评估 minSdk 31 |
| [版本目录](../gradle/libs.versions.toml) | AGP 9.5.3，Kotlin 声明 2.2.10，Compose BOM 2026.02.01 | 暂不升级，实际编译验证插件和 SDK 兼容性 |
| [Gradle Wrapper](../gradle/wrapper/gradle-wrapper.properties) 与 [Daemon JVM](../gradle/gradle-daemon-jvm.properties) | Gradle 9.6.0，Daemon JVM 25 | 保留，区分构建用 JVM 与应用 Java 兼容级别 |
| [仓库配置](../settings.gradle.kts) | 集中使用 Google、Maven Central，禁止模块自行声明仓库 | RootEncoder 接入时评估 JitPack |
| [入口](../app/src/main/java/com/zj/linkrescue/MainActivity.kt) 与 [主题](../app/src/main/java/com/zj/linkrescue/ui/theme/Theme.kt) | Compose、Material 3、默认示例与动态取色 | 保留技术栈，规划固定深色主题 |
| [Manifest](../app/src/main/AndroidManifest.xml) | 尚未声明网络、定位和采集权限 | 实施阶段按需添加，测试仍为模板示例 |

## 3. 功能优先级

P0 为两天版核心，P1 为增强项，P2 留待后续。一天版优先交付可独立演示的通信流程。

| 功能 | 优先级 | 一天版 | 两天版 |
|---|---|---|---|
| 角色、设备编号、服务器地址、连接测试 | P0 | 完成 | 保留 |
| WebSocket 双向通信、心跳、重连 | P0 | 完成 | 保留 |
| 消息 ID、ACK、SOS 持久化、去重和补发 | P0 | 完成 | 保留 |
| 高德定位、精度、时间、位置上报及指挥端列表 | P0 | 完成 | 保留 |
| 长按求助、告警、人工接警、调度指令与确认 | P0 | 完成 | 保留 |
| SDK 状态、网络信息、运行日志 | P0 | 基础版 | 增加媒体状态 |
| 采集、H.264 / AAC 编码、实时推拉流 | P0 | 验证依赖 | 完成 |
| 地图、人员标记、精度圆 | P1 | 选做 | 争取完成 |
| MediaCodec 能力、实际传输参数 | P1 | 暂缓 | 完成 |
| 三档传输配置、运行中调整目标码率 | P1 | 暂缓 | 预设优先，动态调整需验证 |
| 自动带宽适配、真实网络整形测试 | P2 | 暂缓 | 暂缓 |
| PTT 半双工、抢麦、回声处理、音频路由 | P2 | 暂缓 | 暂缓 |
| 锁屏推流、后台持续定位、轨迹回放、录像 | P2 | 暂缓 | 暂缓 |

首版省去独立 Web 后台、账号注册、大规模多用户调度、自研完整编解码和传输协议栈。第二台手机承担指挥角色。

## 4. 信息架构与交互

```mermaid
flowchart TD
    App["LinkRescue"] --> Home["终端"]
    App --> Dispatch["调度"]
    App --> Video["图传"]
    App --> Diag["诊断"]
    Home --> H["通信状态 / 实时位置 / 最近指令 / SOS"]
    Dispatch --> D["人员地图与列表 / 告警 / 调度回执"]
    Video --> V["现场预览与推流 / 指挥端拉流 / 参数"]
    Diag --> G["SDK / 网络 / 编解码 / 日志"]
    App --> Settings["右上角设置"]
```

### 4.1 首次配置与设置

首次启动选择现场或指挥角色，填写设备编号、服务器地址、控制端口 8000、流媒体端口 8554。提供“测试连接”和“进入终端”。配置保存至 DataStore，失败仍可进入诊断。使用高德前展示隐私说明并取得同意，定位、摄像头和麦克风按功能申请权限。

### 4.2 终端首页

从上至下放置设备编号与设置、网络类型与控制链路状态、图传状态、定位地图或坐标卡、最近调度、SOS 大按钮、底部导航。指挥端首页显示在线设备、活动告警和待确认任务。

- 点通信状态打开诊断，点定位卡刷新或进入地图，点最近指令查看详情。
- 长按 SOS 2 秒，显示进度，提前松开取消，成功触发后震动反馈。
- 无定位也可求助。离线显示“已保存在本地，等待补发”。写入失败须明确告知用户。
- 服务端落库与指挥人员接警分别展示。接警后保留事件，直到解除。

```mermaid
stateDiagram-v2
    [*] --> 待命
    待命 --> 长按确认: 按下
    长按确认 --> 待命: 提前松开
    长按确认 --> 本地已保存: 满两秒且写入成功
    本地已保存 --> 等待补发: 离线
    本地已保存 --> 发送中: 在线
    等待补发 --> 发送中: 恢复连接
    发送中 --> 等待补发: 超时或连接中断
    发送中 --> 服务端已接收: ACK
    服务端已接收 --> 指挥端已接警: 人工确认
    指挥端已接警 --> 待命: 事件解除
```

### 4.3 调度中心

顶部统计在线数、活动告警和待确认数，中间显示人员地图，下方切换人员、告警和指令。每行提供设备编号、在线状态、位置精度、更新时间、告警与推流状态。地图不可用时保留列表。位置过期标记为“最后已知位置”。

| 预设指令 | 现场端行为 |
|---|---|
| 上报当前位置 | 请求新定位并回传 |
| 请求现场视频 | 由现场人员确认，禁止远程静默开启采集 |
| 请确认现场情况 / 请返回集合点 | 显示内容并允许回复已收到 |
| 解除告警 | 按事件 ID 更新状态 |

### 4.4 实时图传

上方视频画面，中间传输模式和参数，下方操作区。现场端提供预览、开始或停止推流、静音和可选镜头切换。指挥端选择设备、播放、停止、静音和全屏。分别呈现推流连接、服务端媒体可用性、播放器首帧、缓冲和错误。只在有对应证据时标记成功。

### 4.5 SDK 诊断中心

| 区域 | 数据来源与交互 |
|---|---|
| SDK 状态 | 定位、WebSocket、RootEncoder、Media3 初始化与运行回调 |
| 网络 | ConnectivityManager、重连计数、待发队列、应用层探测往返耗时 |
| 编解码 | 点击查看 AVC 编解码器、AAC 编码器能力与运行参数 |
| 图传 | 目标码率、实际发送速率、首帧、播放状态及错误 |
| 日志 | 时间、模块、级别、事件和错误码，内存保留最近 200 条，可清空，导出选做 |

### 4.6 视觉规范

深色工业终端风格，固定配色保证双机一致。状态使用图标、文字和色彩共同表达。避免装饰性雷达动画、霓虹和过多渐变。

| 用途 | 色值 |
|---|---|
| 主背景 / 一级卡片 / 二级卡片 | `#0B1118` / `#141E2A` / `#1C2938` |
| 主操作 / 次操作 | `#38BDF8` / `#22D3A7` |
| 在线 / 警告 / SOS | `#34D399` / `#FBBF24` / `#F04452` |
| 主文字 / 次文字 / 分割线 | `#F1F5F9` / `#9CAFC3` / `#29394B` |

页面水平边距 16dp，卡片间距 12dp，圆角 12～16dp。普通按钮高 48～56dp，SOS 高 72～88dp。标题 22～24sp，数据主值 20～28sp，说明 12～14sp。坐标、数字和日志优先用等宽字体。

## 5. 技术选型与兼容性

除高德需要账号、认证和 Key 外，其余核心组件可在本地使用，无需购买云服务。下列版本和参数均需在实施阶段验证。

| 领域 | 选型 | 难度 | 优势与限制 |
|---|---|---|---|
| 客户端 | Kotlin、Compose、Material 3、MVVM、Repository | 低 | 延用单模块工程，四个入口使用轻量导航 |
| 异步与状态 | Coroutines、Flow、StateFlow | 低 | 统一回调和 UI 状态，注意作用域与取消 |
| 定位与地图 | 高德定位、可选 3D 地图 | 中 | 国内场景适用，受鉴权、网络和坐标系影响 |
| 控制通信 | OkHttp WebSocket、JSON | 中 | 双向且协议透明，需自建可靠消息机制 |
| 序列化 | Kotlin Serialization 或兼容 JSON 库 | 低 | 验证编译插件与项目版本 |
| 本地存储 | Preferences DataStore、Room | 中 | 配置与可靠消息分开，Room 需验证 KSP |
| 音视频发布 | RootEncoder、Camera2、MediaCodec | 高 | 集成采集、编码和推流，需验证设备与仓库兼容性 |
| 实时播放 | AndroidX Media3 ExoPlayer RTSP | 中 | Android 原生集成，SDP 与音频封装需联调 |
| 诊断 | MediaCodecList、ConnectivityManager | 低 | 获取能力与网络变化，实际运行数据另取回调 |
| 业务服务 | FastAPI、Uvicorn、SQLite | 低 | 单进程管理少量连接，服务重启后恢复事件 |
| 媒体服务 | MediaMTX | 低 | Windows 独立程序，转发媒体，首版不依赖转码 |

### 5.1 高德接入准备

注册个人开发者账号，按要求认证，创建 Android 应用，以 `com.zj.linkrescue` 和实际调试签名 SHA1 申请 Key。配额以控制台和服务条款为准。初始化前完成隐私告知和同意流程，区分近似与精确定位。地图组合包若已含定位模块，应避免重复依赖。国内高德地图通常使用 GCJ-02，系统 GNSS 结果须标注坐标系，未经转换不可混用。

参考 [Key 申请](https://lbs.amap.com/api/android-location-sdk/guide/create-project/get-key)、[依赖配置](https://lbs.amap.com/api/android-sdk/guide/create-project/android-studio-create-project/)、[隐私合规](https://lbs.amap.com/api/compliance-center/check-and-reference/sdkhgsy)、[服务协议](https://lbs.amap.com/pages/terms)。

### 5.2 推流和播放验证

[RootEncoder](https://github.com/pedroSG94/RootEncoder) 使用 Apache 2.0 许可证，支持 Camera2、麦克风、H.264、AAC 和 RTSP。首版交由同一套采集管线管理相机，避免额外 CameraX 会话争用。暂缓自行实现时间戳、缓冲区、音视频同步和 RTP 分包。

| RootEncoder 候选版本 | 上游 Kotlin 声明 | 验证策略 |
|---|---|---|
| [2.6.5](https://github.com/pedroSG94/RootEncoder/blob/2.6.5/gradle/libs.versions.toml) | 2.2.20 | 优先验证 |
| [2.6.3](https://github.com/pedroSG94/RootEncoder/blob/2.6.3/gradle/libs.versions.toml) | 2.2.0 | 兼容性备选 |
| [2.7.3](https://github.com/pedroSG94/RootEncoder/blob/2.7.3/gradle/libs.versions.toml) | 2.3.21 | 备选 |
| [2.8.2](https://github.com/pedroSG94/RootEncoder/blob/2.8.2/gradle/libs.versions.toml) | 2.4.10 | 先核对编译器兼容性 |

结合 [AGP 内置 Kotlin](https://developer.android.com/build/migrate-to-built-in-kotlin)，以实际依赖解析、编译和真机推流决定版本。上游版本号不能单独证明兼容性。

[Media3 RTSP](https://developer.android.com/media/media3/exoplayer/rtsp) 对 H.264 的 SDP 中 SPS/PPS 和 AAC 码流格式有要求。优先验证视频发布 → VLC 拉流 → K40S 首帧 → AAC 播放 → 反复启停 → 断线恢复。使用 [MediaMTX Windows 独立程序](https://mediamtx.org/docs/kickoff/install)和 [RTSP 客户端支持列表](https://mediamtx.org/docs/read/rtsp)核对能力。MediaMTX 采用 [MIT 许可证](https://github.com/bluenviron/mediamtx)。

### 5.3 方案取舍

- 控制消息优先 [OkHttp WebSocket](https://github.com/square/okhttp)。MQTT 可用于后续物联网扩展，需额外 Broker，仍要处理人工确认。Socket.IO 需匹配协议，原生 TCP 需自行处理消息边界。
- 媒体优先 RTSP/RTP over TCP，便于防火墙和 USB 转发。丢包重传可能积累延迟，不承诺固定时延。RTMP 可作发布备选，HLS 可作播放备选。WebRTC 用于后续低延迟对讲，SRT 留作弱网研究。
- 视频不经 WebSocket 传 Base64，避免媒体负载挤占业务队列。

## 6. 软件架构

```mermaid
flowchart TB
    UI["Compose 终端 / 调度 / 图传 / 诊断"] --> VM["各页面 ViewModel 与 StateFlow"]
    VM --> Repo["定位 / 通信 / 求助 / 媒体 / 诊断 Repository"]
    Repo --> Store["Room 与 DataStore"]
    Repo --> Loc["LocationProvider"]
    Repo --> WS["WebSocketClient"]
    Repo --> Media["StreamPublisher / StreamPlayer"]
    Repo --> Diag["CodecInspector / NetworkMonitor"]
    Loc --> Amap["高德或系统定位"]
    WS <-->|JSON| Server["FastAPI 注册、路由、事件管理"]
    Server <--> DB["SQLite"]
    Media <-->|RTSP over TCP| MTX["MediaMTX"]
```

### 6.1 客户端职责

Compose 发出操作，ViewModel 调用 Repository，SDK 适配器将回调转换为 Flow，Repository 合并业务状态，页面按生命周期收集。统一诊断状态、错误码、日志和时间戳，保留各 SDK 独立操作接口。使用简单应用级依赖容器，暂不引入 Hilt、多模块或逐操作 UseCase。

| 组件 | 职责 |
|---|---|
| LocationProvider | 初始化、启停、输出位置或错误 |
| WebSocketClient | 连接、断开、收发、回调和连接状态 |
| StreamPublisher / StreamPlayer | 分别管理预览推流与拉流播放 |
| CodecInspector / NetworkMonitor | 枚举设备能力、跟踪网络变化 |
| DiagnosticsStore | 汇总未初始化、初始化中、就绪、运行中、恢复中、错误和已释放状态 |

DataStore 保存设备编号、角色、服务器地址及默认模式。Room 保存未确认 SOS、关键指令和待发记录。位置与 SDK 当前状态放入 StateFlow。日志保留在内存。

### 6.2 建议目录

以下为待实施的目录规划。

```text
LinkRescue/
├── app/src/main/java/com/zj/linkrescue/
│   ├── MainActivity.kt
│   ├── LinkRescueApplication.kt
│   ├── core/              # AppContainer、model、network、logging
│   ├── sdk/               # location、websocket、publisher、player、codec
│   ├── data/              # repository、local/database、local/preferences、protocol
│   └── ui/                # theme、components、navigation、home、dispatch、
│                          # video、diagnostics、settings
├── server/
│   ├── main.py
│   ├── protocol.py
│   ├── connection_manager.py
│   ├── database.py
│   └── requirements.txt
├── mediamtx/
│   └── mediamtx.yml
└── docs/
    └── LinkRescue-Design.md
```

### 6.3 生命周期

| 资源 | 创建与释放策略 |
|---|---|
| OkHttpClient、Room | 进程内共享，避免 Compose 重组重复创建 |
| WebSocket、网络监听 | 前台且配置完成后启动，退出或退后台按策略停止，恢复后重新注册并同步 |
| 定位与地图 | 同意并授权后初始化，停止定位或退后台时停止采集，地图 View 跟随页面生命周期销毁 |
| RootEncoder、Media3 | 用户操作后启动，停止、离页或退后台释放采集与播放资源 |
| ViewModel | 页面作用域管理，不长期持有 Activity、Surface 或地图 View |

首版仅保证前台演示。后台持续采集、锁屏传输和前台服务留待后续单独设计。

### 6.4 服务端

[FastAPI WebSocket](https://fastapi.tiangolo.com/advanced/websockets/) 使用单进程维护活动连接，SQLite 保存告警和关键事件。MediaMTX 独立运行，仅处理媒体。暂不引入 Redis、Docker 或微服务。

| 接口 | 用途 |
|---|---|
| `GET /health` | 连接测试 |
| `GET /devices` | 查询设备与在线状态 |
| `GET /events` | 同步告警及未处理事件 |
| `WS /ws` | 设备注册、实时双向控制与回执 |
| `rtsp://<电脑地址>:8554/live/A01` | 现场端发布，指挥端读取 |

## 7. 通信协议

### 7.1 JSON 消息

公共字段包括协议版本 version、唯一消息 ID messageId、类型 type、来源 from、目标 to、发送时间 timestamp、是否要求确认 needAck、可选关联 ID refId 和业务对象 payload。时间使用 Unix 毫秒。服务端校验注册身份与角色，限制来源和路由。

以下仅为未取得位置时的协议示例，ID 与时间为占位值。

```json
{
  "version": 1,
  "messageId": "example-message-001",
  "type": "SOS",
  "from": "A01",
  "to": "COMMAND",
  "timestamp": 0,
  "needAck": true,
  "payload": {
    "eventId": "example-event-001",
    "latitude": null,
    "longitude": null,
    "accuracyMeters": null,
    "coordinateSystem": null,
    "locationTime": null,
    "locationAvailable": false,
    "reason": "MANUAL_SOS"
  }
}
```

| 消息 | 方向及确认策略 |
|---|---|
| REGISTER / REGISTERED | 客户端注册，服务端确认 |
| PROBE / PROBE_REPLY | 应用层耗时探测，独立于协议 Ping |
| LOCATION_REPORT / DEVICE_STATUS | 现场上报，服务端更新指挥端，不逐条 ACK |
| SOS / SOS_ALERT | 现场发起、服务端向指挥端转发，两段分别确认 |
| SOS_ACCEPT / SOS_STATUS | 人工接警需确认，接警状态可重新同步 |
| COMMAND / COMMAND_RESULT | 指令和执行结果分别确认 |
| STREAM_STATUS | 推流状态变更，恢复后刷新 |
| ACK / ERROR | 通过 refId 关联请求，不循环确认 |

### 7.2 心跳与重连

初始建议为连接超时 8 秒、[OkHttp Ping](https://github.com/square/okhttp/blob/master/okhttp/src/commonJvmAndroid/kotlin/okhttp3/OkHttpClient.kt) 间隔 15 秒、可选应用层探测间隔 10 秒。重连依次等待 1、2、4、8、16 秒，加入 ±20% 抖动，最终上限 30 秒。稳定在线 30 秒后重置退避。

```mermaid
stateDiagram-v2
    [*] --> 未连接
    未连接 --> 连接中: 启动会话
    连接中 --> 注册中: 建连成功
    注册中 --> 在线: 注册成功
    连接中 --> 等待重连: 连接失败
    注册中 --> 等待重连: 暂时性错误
    在线 --> 等待重连: 断线或心跳失败
    等待重连 --> 连接中: 退避结束
    等待重连 --> 等待网络: 网络不可用
    等待网络 --> 连接中: 网络恢复
    在线 --> 未连接: 用户主动断开
    等待重连 --> 未连接: 用户主动断开
```

每个设备只维护一个活动会话和一个重连任务，忽略旧连接迟到回调。主动断开后取消重连。网络恢复立即尝试连接，重新注册后先同步事件再补发。无公网时仍须探测本地服务器。

### 7.3 可靠消息

目标为**至少一次投递、服务端幂等、独立人工确认**。网络长期不可达、应用未运行或存储损坏时无法保证送达。

```mermaid
sequenceDiagram
    participant A as 现场端
    participant R as Room
    participant S as FastAPI
    participant D as SQLite
    participant B as 指挥端
    A->>R: 本地保存待发事件
    R-->>A: 写入成功
    A->>S: SOS
    S->>D: 唯一事件 ID 去重并持久化
    D-->>S: 返回新记录或已有状态
    alt 收到 ACK
        S-->>A: 服务端已接收
        A->>R: 更新发送状态
    else ACK 丢失
        A->>R: 保留待发
        A->>S: 退避后沿用原 ID 重发
        S-->>A: 返回已有状态
    end
    S->>B: 推送或同步未处理告警
    B->>S: 人工接警
    S->>D: 保存接警状态
    S-->>A: 同步已接警状态
```

SOS 与接警持久化补发，关键指令仅在有效期内补发。客户端重启恢复待发记录，指挥端重新上线同步未处理告警。位置仅保留最新有效值，心跳丢弃，媒体重新建会话。

### 7.4 位置策略

前台每 3～5 秒请求定位，默认每 5 秒上报，静止可延长至 15 秒。超过 30 秒标为最后已知位置。上报设备、经纬度、精度（米）、采集时间、坐标系和定位来源，速度与方向仅在有效时展示。SOS 立即附带可用位置，缺失时先发事件再补位置。恢复网络时上报最新有效位置。

## 8. 音视频与弱网

```mermaid
flowchart LR
    Camera["Camera2"] --> AVC["H.264 编码"]
    Mic["麦克风"] --> AAC["AAC 编码"]
    AVC --> Push["RootEncoder"]
    AAC --> Push
    Push -->|RTSP TCP| MTX["MediaMTX"]
    MTX -->|RTSP TCP| Player["Media3"]
    Player --> V["解码与 Surface 显示"]
    Player --> A["音频解码与输出"]
```

### 8.1 传输预设

下表均为初始目标，默认标准档，分辨率、帧率和码率按设备能力实测调整。

| 参数 | 高清 | 标准 | 窄带 |
|---|---:|---:|---:|
| 分辨率 | 1280×720 | 854×480 或邻近支持尺寸 | 320×240 |
| 视频帧率 | 25 fps | 20 fps | 10 fps |
| H.264 目标码率 | 1800 kbps | 700 kbps | 180 kbps |
| AAC 目标码率 | 64 kbps | 48 kbps | 24 kbps |
| 关键帧间隔 | 2 秒 | 2 秒 | 2 秒 |

同分辨率下尝试 [RootEncoder 运行中调整码率](https://github.com/pedroSG94/RootEncoder/blob/2.6.5/library/src/main/java/com/pedro/library/base/StreamBase.kt)，验证实际发送统计。切换分辨率或帧率可停止、重配再推流。RTP/TCP 封装、关键帧、重传与码率波动均占用带宽，不能从目标值推断实际链路能力。

### 8.2 编解码诊断

通过 [MediaCodecInfo](https://developer.android.com/reference/android/media/MediaCodecInfo) 和 MediaCodecList 枚举名称、编码或解码方向、硬件加速、纯软件、厂商实现、媒体类型、Profile、Level 和分辨率、帧率、码率能力。分栏展示设备支持能力、请求配置、SDK 实际运行结果。无法获取当前编码器实例名时明确显示未知。

### 8.3 弱网演示

1. 手动切换窄带档，对比目标码率和实际输出，注明当前使用普通 IP 网络。
2. 关闭现场端 Wi-Fi 或暂停控制服务，离线触发 SOS，恢复后验证自动补发与去重。
3. 后续在真实测试链路施加限速、丢包或延迟并测量效果。明确标记“模拟受限带宽环境”。
4. 自动策略留至 P2，结合发送缓存、传输错误、网络反馈和持续时间判断拥塞。持续拥塞则降低码率，稳定且有余量时小幅提升，调整后留观察窗口。静态画面输出低不能单独证明网络拥塞。

## 9. 权限、隐私与异常处理

| 需求 | 规划 |
|---|---|
| 通信与网络监测 | INTERNET、ACCESS_NETWORK_STATE |
| Android 17 直连局域网 | 当前 targetSdk 37，按系统版本声明、检查及运行时申请 ACCESS_LOCAL_NETWORK |
| 定位 | ACCESS_COARSE_LOCATION、ACCESS_FINE_LOCATION，允许近似位置 |
| 现场采集 | CAMERA、RECORD_AUDIO，使用时分别申请 |
| SOS 震动 | VIBRATE，可选 |
| 后续功能 | 暂不申请后台定位、通知或前台服务相关权限 |

参考 [Android 局域网权限](https://developer.android.com/privacy-and-security/local-network-permission)与[网络安全配置](https://developer.android.com/privacy-and-security/security-config)。高德额外权限按选定版本和合并 Manifest 核查。设备编号不依赖 IMEI。

仅在受控调试环境按需配置明文 ws:// 连接。限制电脑监听和防火墙访问范围，使用测试编号与非敏感画面。日志隐藏完整坐标与 Key。正式产品另需 WSS、媒体加密、设备鉴权、角色权限、审计和敏感数据保护。

| 失败场景 | 用户反馈与恢复 |
|---|---|
| 定位拒绝或室内无信号 | 显示不可用或最后有效时间，仍能求助 |
| 摄像头拒绝或占用 | 禁用采集，提示授权或释放后重试，保留调度 |
| 麦克风拒绝 | 支持时转为纯视频，明确标记无音频 |
| 服务重启、网络切换 | 重新注册、同步、退避补发 |
| 持久化失败、重复事件 | 明确显示保存失败，服务端按事件 ID 去重 |
| 编码初始化失败 | 回退实测可用配置 |
| 推流中断、拉流黑屏 | 显示错误，可重新发布，检查发布状态、SDP 和首帧 |
| 小米后台限制 | 保持前台演示，返回后恢复状态 |

## 10. 开发计划与验收

预算以环境和依赖可用为前提，合计约 18 小时。A～R 为任务编号，耗时为估算。

### 第一天 · 可靠通信 MVP

| 阶段 | 任务与技术 | 依赖 | 小时 | 验收 |
|---|---|---|---:|---|
| A | 真机版本、高德 Key、Gradle 和媒体依赖预检 | 无 | 0.5 | 确认双机安装条件、仓库可用性与备选 |
| B | Compose 主题、导航、DataStore 配置 | A | 1 | 角色、编号、地址重启可恢复 |
| C | FastAPI、SQLite、设备注册和路由 | A | 1 | 两端可注册，服务可查询状态 |
| D | OkHttp、Flow、心跳与重连 | B、C | 1.5 | 双向收发，断线自动恢复且无重复会话 |
| E | 高德权限、坐标展示和上报 | D | 1 | 指挥端显示真机位置、精度与时间 |
| F | SOS、Room、ACK、幂等与补发 | D | 1.5 | 离线事件可跨重启恢复，重发不重复告警 |
| G | 人员、告警、人工接警、预设指令 | E、F | 1 | 现场端可区分接收与接警，指令可确认 |
| H | StateFlow 诊断与日志 | D | 0.5 | 可追踪连接、定位和求助 |
| I | 双机联调、断网与重启修复 | A～H | 1 | 完整流程可重复演示 |
| **合计** | | | **9** | |

- [ ] 两台手机可安装运行，切换身份后分别注册。
- [ ] 验证真实定位上报和拒绝权限两条路径。
- [ ] 下发指令、现场确认、长按求助、人工接警均在对端可见。
- [ ] 离线求助后重启客户端，再恢复服务，验证补发和告警去重。
- [ ] 日志能还原上述流程。余时优先预验推流。

### 第二天 · 实时音视频终端

| 阶段 | 任务与技术 | 依赖 | 小时 | 验收 |
|---|---|---|---:|---|
| J | MediaMTX、VLC、端口与路径 | A | 0.5 | 电脑服务可达，测试地址一致 |
| K | RootEncoder、相机、麦克风、H.264 和 AAC | J | 2 | 本机预览，服务收到媒体，VLC 能播放 |
| L | Media3 拉流、首帧和资源释放 | K | 1.5 | 指挥端看到真实视频并验证音频 |
| M | WebSocket 视频请求和状态同步 | D、L | 0.5 | 用户同意后启动，状态可追踪 |
| N | MediaCodec 与实际统计 | K、L | 0.75 | 能力、配置、实测分开显示 |
| O | 手动预设和动态码率 | K | 0.75 | 至少两档实测可用，动态效果另记 |
| P | 高德地图与人员标记 | E | 0.75 | 标记随位置更新，加载失败保留列表 |
| Q | Compose 状态、错误与诊断完善 | K～P | 0.75 | 双机主题一致，错误可理解 |
| R | 双机、无公网、恢复、演练和备份 | 前述任务 | 1.5 | 完成 4 分钟演示和备用链路测试 |
| **合计** | | | **9** | |

- [ ] K80P 真实采集并推送，K40S 可观看，验证 AAC 音频，失败时记录未通过项。
- [ ] 连续播放至少 5 分钟，连续启停 3 次无崩溃，离页释放相机。
- [ ] 查看设备真实编解码能力并切换至少两档配置。
- [ ] 无公网时局域网消息与媒体可用，控制连接断开后自动恢复。

### 风险与止损

| 风险 | 可能性 / 影响 | 时间上限与备用方案 |
|---|---|---|
| K40S 低于 API 33 | 中 / 高 | 开工先查，必要时评估调低 minSdk |
| 高德认证、鉴权或地图失败 | 中高 / 高 | 定位 30 分钟后切系统 LocationManager，地图 45 分钟后保留列表 |
| Room 或 KSP 冲突 | 中 / 中 | 45 分钟后用应用私有原子文件保存少量待发事件 |
| JitPack、Kotlin 兼容问题 | 中高 / 高 | 60 分钟后换兼容版本或合法可用的本地构建产物 |
| 不支持特定分辨率 | 中 / 中 | 30 分钟后回退标准尺寸 |
| Media3 无画面或 AAC 不兼容 | 中 / 高 | VLC 独立验证，检查 H.264 参数，音频排查 45 分钟后先保视频 |
| 动态码率不生效 | 中 / 中 | 30 分钟后采用停止重配 |
| 防火墙、热点不可用 | 中高 / 高 | 私有网络提前验证，双 USB 转发备用 |
| 两天内时间不足 | 高 / 高 | 优先可靠控制链路与真实图传，舍弃 P1 特效和 P2 功能 |

## 11. 面试准备与演示

### 11.1 环境检查

- [ ] 确认双机系统、USB 调试、两根数据线和已安装 APK。
- [ ] 备好高德账号与 Key、Gradle 依赖、Python 环境、MediaMTX、VLC。
- [ ] 主方案采用 Windows 热点或自带路由器，验证无外网启动、客户端隔离、私有网络防火墙和 TCP 8000、8554。
- [ ] 备用方案通过两根 USB 线对每台手机分别使用 [ADB 反向端口转发](https://developer.android.com/develop/ui/views/layout/webapps/access-local-server)，客户端连接回环地址。提前验证 RTSP 媒体采用 TCP 交错传输。
- [ ] 保存双机真实录屏、测试日志和架构图。使用录屏时说明来源。近距离播放音频时使用耳机或降低音量。

### 11.2 四分钟演示脚本

| 时间 | 操作 | 技术重点 |
|---|---|---|
| 00:00～00:25 | 展示两台手机与电脑 | 同 APK 双角色、控制与媒体分离 |
| 00:25～00:55 | 上报现场位置，指挥端查看 | 高德回调、坐标、精度、时间 |
| 00:55～01:30 | 长按求助、人工接警、解除事件 | 业务回执与状态迁移 |
| 01:30～02:10 | 暂停控制服务，再次求助后恢复 | 本地持久化、重连、幂等 |
| 02:10～03:00 | 指挥端请求视频，现场授权开启 | H.264 / AAC、RTSP、首帧 |
| 03:00～03:30 | 切换低码率配置 | 对比编码目标与实测发送速率 |
| 03:30～04:00 | 打开诊断页 | 编解码能力、运行回调与异常日志 |

**开场参考**（按实测完成情况调整）

> 我结合移动应急调度场景，用两台 Android 手机分别承担现场和指挥角色，电脑提供本地消息与媒体服务。接下来演示定位、求助、断线恢复和现场视频回传。现场使用普通 IP 网络，低码率设置用于探索受限带宽条件下的传输策略。

### 11.3 面试问题速查

| 问题 | 讲解要点 |
|---|---|
| 为什么选 WebSocket，为什么没用 MQTT？ | 双向实时控制、自定义回执、部署成本，MQTT QoS 与业务确认的区别 |
| 如何恢复断开的连接？ | 网络监听、退避与抖动、单一重连任务、重新注册 |
| 发送成功是否等于送达？ACK 丢了怎么办？ | 发送入队、服务端落库、人工接警分开，同 ID 重试和幂等 |
| 为什么不补发全部位置？ | 当前态只关心最新位置，轨迹属于独立需求 |
| 为什么选 RTSP？与 RTP、H.264 有何区别？ | RTSP 管理会话，RTP 承载媒体，H.264 编码视频，TCP 便于局域网转发 |
| AAC、SPS/PPS、I/P/B 帧分别是什么？ | 音频压缩、H.264 解码参数、帧内与帧间预测及延迟 |
| 预览正常但远端黑屏如何排查？ | 编码输出、发布状态、独立播放器、SDP、关键帧与播放错误 |
| 硬件编码如何确认？ | 实际使用的 codec 名称与平台标识，候选列表只能说明支持能力 |
| 怎样降低带宽，码率调整一定生效吗？ | 码率、帧率、分辨率、音频和实际统计，设备实现有差异 |
| 如何排查音画不同步？ | 统一时间基准、时间戳、缓冲和播放器同步 |
| 如何避免 Compose 重组重复初始化和相机泄漏？ | 稳定作用域、生命周期收集、释放相机与 Surface |
| 如何接入天通设备，384 kbps 能否稳定传输？ | 厂商协议适配、有效吞吐、时延、丢包、封装开销及真实链路验证 |
| 为什么暂缓 PTT？ | 半双工抢麦、低延迟音频、回声处理、音频焦点需独立验证 |

---

**交付判断**　一天版以离线求助恢复后只产生一次业务告警为核心。两天版再验证真实双机视频、音频、资源释放和参数来源。未通过的功能在演示中明确说明，所有模拟条件均须标注。
