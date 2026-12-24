# 阶段一 · 可靠通信演示

仅用于受控测试。Debug 包使用明文 HTTP 和 WebSocket，服务无身份认证，设备和事件接口可读位置。请使用测试编号和可信网络，演示结束后停止服务。Release 未配置生产服务和高德 Key。

## 在工程根目录启动

已在当前电脑创建 .venv。换电脑时先运行以下 PowerShell 命令。

```powershell
python -m venv .venv
.venv/Scripts/python -m pip install -r server/requirements.txt
```

双 USB 演示优先选用回环地址。在一个终端运行单进程服务。

```powershell
.venv/Scripts/python -m uvicorn server.main:app --host 127.0.0.1 --port 8000
```

在另一个终端为每台设备执行以下命令，将 SERIAL 替换为实际序列号。

```powershell
adb devices
adb -s SERIAL shell getprop ro.build.version.sdk
adb -s SERIAL install -r app/build/outputs/apk/debug/app-debug.apk
adb -s SERIAL reverse tcp:8000 tcp:8000
```

手机要求 API 33 及以上。服务器填 127.0.0.1，端口 8000。拔插 USB 后可能需要重新转发。完成后使用 `adb -s SERIAL reverse --remove tcp:8000` 清理。

使用同一可信 Wi-Fi 时，改用电脑在该网络的 IPv4 地址作为 --host 和手机服务器地址，允许专用网络访问对应端口。Android 17 需允许局域网访问。测试连接只验证 /health，实际注册成功后终端显示在线。

## 双机验收

1. 选择现场 A01、指挥 B01。每个编号绑定一个角色。修改配置后原身份待发记录仍在原服务器地址、端口、角色和编号下。保持两端前台，指挥端打开调度页。
2. 现场端开启定位，阅读高德隐私说明后自行决定授权。拒绝后仍可求助。授权后检查指挥端人员列表的坐标、精度和时间。普通定位在离开前台后停止。持续定位需在现场端[单独开启](Stage5.md)。30 秒后旧位置应标为最后已知位置。
3. 从指挥端下发确认现场情况，现场端确认，检查回执。指令有效期 5 分钟，请同步设备时钟。视频请求同意后进入[图传页](Stage2.md)，由现场人员主动开启采集。
4. 按住 SOS 不足两秒取消。完整按住两秒应显示服务端已接收。指挥端人工接警后检查现场状态，再解除告警。
5. 停止服务，现场长按求助，确认本地保存后强制停止并重新启动应用。恢复同一服务，检查待发归零和单条告警。重启服务并确认接警状态仍在。诊断页可查看重连、探测耗时和日志。
6. 服务端在工作目录的 linkrescue.sqlite3 保存设备、事件、求助位置和去重记录。普通位置仅在内存保留最新一条。切勿使用真实应急数据。

## 回归

```powershell
.venv/Scripts/python -m unittest server.test_flow
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

真机可在 Android Studio 运行 OutboxTest，验证待发记录重开恢复、身份与地址隔离和回执删除。
