# LinkRescue · 局域网应急调度演示

在有局域网、外网不可用的场景，两台 Android 手机如何完成一次求助？现场端提交 SOS，指挥端接警并下发指令，现场端回复后可回传视频。控制服务和流媒体服务都能运行在指挥端手机的 Termux 中。

**面试入口**　[四分钟演示、简历和问答](docs/Stage15.md) · [双机安装](docs/Stage10.md) · [双真机验收记录](docs/DualDevice-20261223.md)

> 演示原型，使用可信且设有密码的热点。设备编号不提供身份认证，控制消息、位置和音视频未经加密。请使用测试数据，避免展示真实人员位置。不能作为紧急救援保障系统。

## 双机快速开始

| 设备 | 操作 | 服务地址 |
| --- | --- | --- |
| K40S · B01 指挥端 | 连接热点，在 Termux 执行 `bash ~/start.sh`，看到 READY 后打开应用 | 127.0.0.1 |
| K80 Pro · A01 现场端 | 开个人热点，在应用设置点击「自动发现服务器」 | K40S 的 Wi-Fi IPv4 |

控制端口 8000，媒体端口 8554。首次部署见[阶段十](docs/Stage10.md)。确认两端在线后再发起演示。更换热点前先清空待发队列。没有地名时保留坐标与采集时间，地图不可用时用人员列表。

## 系统架构

```mermaid
flowchart LR
    A["现场端 A01<br/>Compose · Room · RootEncoder"]
    subgraph phone["K40S 指挥手机"]
        B["指挥端 B01<br/>Compose · Media3"]
        S["Termux · Uvicorn / Starlette<br/>调度与对讲"]
        DB[("SQLite<br/>事件和去重记录")]
        M["MediaMTX"]
        S <--> DB
        B <-->|WebSocket| S
        M -->|RTSP| B
    end
    A <-->|"WebSocket · TCP 8000"| S
    A <-->|"发现 · UDP 38554"| S
    A -->|"RTSP · TCP 8554"| M
```

手机端和桌面 FastAPI 入口共用 [dispatch.py](server/dispatch.py)。控制链路处理注册、心跳、位置、告警和回执。半双工对讲复用 WebSocket，媒体服务单独转发直播。自动发现后还会检查 HTTP /health，可回退手动设置。

## SOS 的可靠性

```mermaid
sequenceDiagram
    participant A as A01 现场端
    participant R as 本机 Room
    participant S as 调度服务
    participant B as B01 指挥端
    A->>R: 写入待发消息和事件编号
    loop 在线且待发记录仍存在
        A->>S: SOS，重试沿用原消息编号
        S->>S: SQLite 事务去重并保存事件
        S-->>A: ACK，引用原消息编号
        A->>R: 收到 ACK 后删除对应记录
    end
    S-->>B: 同步 RECEIVED
    B->>S: 人工接警 SOS_ACCEPT
    S-->>A: ACCEPTED
    B->>S: 解除 SOS_CLOSE
    S-->>A: CLOSED
```

目标是至少一次投递和服务端幂等。消息按服务器地址、角色和设备编号隔离。同一服务器换 IP 后，旧队列不会自动迁移。指令有有效期，历史快照不会逐条触发新消息提醒。

## 音视频路径

```mermaid
flowchart LR
    C["相机"] --> G["RootEncoder · GL"]
    G --> V["TextureView 预览"]
    G --> H["H.264"]
    MIC["可选麦克风"] --> AAC["AAC"]
    H --> T["RTSP / TCP"]
    AAC --> T
    T --> M["MediaMTX"]
    M --> E["Media3 解码"]
    E --> P["PlayerView 等比显示"]
    H --> F["可选本地 MP4"]
    AAC --> F
```

高清 1280×720、标准 854×480、窄带 320×240。预览按采集旋转方向计算尺寸，播放按解码尺寸和像素宽高比调整。观察连续渲染帧和音频缓冲区才能判断播放是否持续。离开图传页会释放采集与播放资源。

## 构建与复测

Android Studio、Android SDK 37、项目 Gradle Wrapper，最低 Android 13（API 33）。Debug 版从本机 local.properties 读取可选的 AMAP_ANDROID_KEY。请勿提交密钥、数据库、真实轨迹或签名材料。

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest
python -m venv .venv
.\.venv\Scripts\python.exe -m pip install -r server/requirements.txt
.\.venv\Scripts\python.exe -m unittest discover -s server
powershell -File termux/package.ps1
```

生成 app/build/outputs/apk/debug/app-debug.apk 和 build/linkrescue.tar.gz。桌面复测可运行 `.\.venv\Scripts\python.exe -m uvicorn server.main:app --host 127.0.0.1 --port 8000`，另开 PowerShell 执行 `.\mediamtx\start.ps1`。回环地址只供本机或配置了 ADB 反向转发的设备使用。

## 验收依据

- [阶段七](docs/Stage7.md) · 控制链路异常、指令回执与对讲
- [阶段八](docs/Stage8.md) · 轨迹、录像、锁屏采样缺口
- [阶段九](docs/Stage9.md) · 受控限速、断线补发与真机热点
- [阶段十](docs/Stage10.md) · 手机服务与发现
- [阶段十五](docs/Stage15.md) · 面试演示与证据边界

阶段十一至十四尚未全部验收。控制连接可以重连，[阶段十一](docs/Stage11.md) 已接入前台 RTSP 自动重连，双机效果待验收，后台持续图传没有承诺。
