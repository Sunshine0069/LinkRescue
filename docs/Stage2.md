# 阶段二 · 实时图传

沿用[阶段一控制服务和设备配置](Stage1.md)。同一 APK 切换角色。控制服务负责视频请求和推流状态，MediaMTX 单独转发 RTSP。仅用于可信测试网络，编号和路径不提供身份认证，传输未加密。

## 启动

Windows x64，在工程根目录打开两个 PowerShell 窗口，各运行一条命令。

```powershell
.venv/Scripts/python -m uvicorn server.main:app --host 127.0.0.1 --port 8000
.\mediamtx\start.ps1
```

启动脚本使用本机缓存的 MediaMTX v1.23.0，缺少时从官方发布页下载，校验 SHA-256 后解压。默认仅监听 127.0.0.1:8554，关闭其他媒体协议。两个终端均用 Ctrl+C 停止。

USB 测试时对每台设备执行以下命令，把 SERIAL 换成实际序列号，手机服务器填 127.0.0.1。

```powershell
adb -s SERIAL reverse tcp:8000 tcp:8000
adb -s SERIAL reverse tcp:8554 tcp:8554
```

局域网测试时把控制服务 --host 和 [mediamtx.yml](../mediamtx/mediamtx.yml) 的 rtspAddress 中的回环地址改为电脑当前私网 IPv4，保留端口。手机填写相同 IP。仅向可信设备开放 TCP 8000、8554。Android 17 需同意局域网权限。不要暴露到公网。

## 操作与判断

1. A01 选现场端，B01 选指挥端。调度页向 A01 下发“请求现场视频”。现场端可拒绝，同意后只跳转图传页。
2. 现场端选择预设，按需授权麦克风和相机。默认纯视频。预览仅在本地显示，点击“开始推流”后才发送。离开图传页、进入设置、退后台都会释放采集。
3. 观察 RTSP 连接状态、音视频 RTP 包计数与 SDK 发送码率。调码按钮仅修改视频目标码率。实际吞吐量受画面内容和网络影响。切换分辨率前先停止。
4. 指挥端在图传页选择 A01，点击播放。首帧回调确认渲染，选择音轨不代表扬声器已正常发声。可在 VLC 打开 rtsp://127.0.0.1:8554/live/A01 交叉验证。局域网模式替换为电脑 IP。建议使用耳机避免回授。
5. 诊断页查询系统声明的 AVC、AAC 能力。指挥端调度页按需同意高德地图隐私说明，地图只展示 GCJ-02 坐标。未加载或没有可用坐标时保留人员列表。
6. 双机验收时核对真实画面和声音、连续播放 5 分钟、启停 3 次、横竖屏方向、两档以上切换、拒绝权限、控制服务重启与无公网局域网恢复。

## 单机合成回环

只启动 MediaMTX，连接一台手机并转发 TCP 8554。测试使用单色画面与合成静音 PCM，不调用相机和麦克风。新版回环使用离屏解码输出，测试同时检查推流录像和独立纯视频录像。

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb reverse tcp:8554 tcp:8554
adb shell am instrument -w -e rtspLoop true com.zj.linkrescue.test/androidx.test.runner.AndroidJUnitRunner
adb reverse --remove tcp:8554
```

常规设备测试默认跳过回环。启用后按高清、标准、窄带依次建立发布与播放会话，检查视频渲染、音频输出缓冲区、动态码率设置后的继续发送和资源释放。

### 连续播放检查

在上方回环流程中，将启动设备测试的命令替换为以下命令。保持 USB 连接，测试结束后再移除端口转发。

```powershell
adb shell am instrument -w -e rtspLoop true -e soak true com.zj.linkrescue.test/androidx.test.runner.AndroidJUnitRunner
adb logcat -d -s LoopResult
```

标准档从首帧后开始，每 4 秒检查一次，共 75 次。每个窗口至少新增 20 帧渲染视频和 40 个音频输出缓冲区，任一窗口不满足即失败。该阈值用于发现持续停播，不能证明每秒达到目标帧率，也不能验证麦克风、声音可听性或真实弱网。高清和窄带仍各检查一个窗口。

### 界面演示要点

- 指挥端在调度页切换人员、告警、指令。待接警事件优先展示。切换到告警页会离开图传页并停止播放。
- 控制链路断开后，人员在线数和推流状态标记为未知。保留上次同步的位置及采集时间。地图蓝圈半径采用位置提供方返回的精度米数，缺失或非正数时不画圈。
- 图传页显示当前运行数据。停止或离开后，在诊断页查看最近一次图传摘要。现场端显示预设和停止前的发送统计，指挥端显示首帧耗时及音视频输出计数。记录只保存在当前应用会话内，切换配置会清空。

## 直播时序与相机恢复（双机复测更新）

- 指挥端仅对本项目的实时 RTSP/TCP 播放忽略 PLAY 响应中的 RTP-Info 预估起点。Media3 使用各轨道实际首包建立时间基准，避免先到的包被解释为跨越整个 32 位时间戳周期。这种处理不适用于需要精确定位或拖动进度的点播。不同轨道的初始偏差和主观口型同步仍需单独检查。
- 播放时每秒刷新一次解码器输出统计。首帧提示只表示曾渲染成功。
- 现场端发生相机异常时默认停止。若要在当前页的直播中尝试恢复，可在推流前打开「推流中自动恢复相机」。直播连接建立后如遇相机异常，等待 2 秒重建视频源，保持原有推流连接，麦克风开启时继续传输。每次推流最多尝试 3 次，新相机 5 秒内未打开则停止。系统相机故障期间可能短暂丢帧。
- 预览、本地录像、同步录像及连接建立前不自动恢复。停止、离页或应用进入后台后，旧会话回调失效。离开图传页后再次进入，恢复选项默认关闭。

### 仅直播的合成回环

本机启动 MediaMTX，K40S 转发 8554，安装匹配的 Debug 应用和测试 APK。用以下方法单独检查标准档收发稳定性，不采集真实画面、声音，不启动录像。以 4 秒为窗口，共 75 次，沿用上述视频和音频输出阈值。此模式不替代双机采集验收。

```powershell
adb -s <指挥端序列号> shell am instrument -w -e class 'com.zj.linkrescue.MediaLoopTest#syntheticLiveOnly' -e liveOnly true com.zj.linkrescue.test/androidx.test.runner.AndroidJUnitRunner
```
