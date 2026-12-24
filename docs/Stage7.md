# 阶段七 · 调度、地图、对讲与恢复验收

## 双真机复测 · 2026-12-24

使用 K80 Pro（A01）和 K40S（B01）分别通过 USB 转发到 127.0.0.1:18007，独立数据库。未启动图传或录像，未保存对讲音频。

- 指挥端接警后下发「请确认现场情况」，现场确认。重启独立服务期间两端进入重连流程，服务恢复后两台自动注册，已接警及确认状态保留。指挥端解除告警后现场同步显示已解除。「请返回集合点」由现场拒绝，指挥端收到拒绝回执。数据库最终为 CLOSED、CONFIRMED、DECLINED。
- 现场端实际定位有多次更新时间及精度变化。指挥端在用户确认隐私说明后加载高德地图，SDK 可见标记中包含 A01，使用者确认蓝色精度圈。未单独测量移动距离或标记跟随误差。按用户要求停止定位，核对前台服务已退出，手机保留原有 1 段轨迹。
- K40S 发言约 4 秒，K80 Pro 显示已写入 99 个语音包。反向按住约 3 秒，K40S 检测到语音包并恢复空闲。输出计数不评价主观音质。
- K80 Pro 持麦时，K40S 在「频道占用」上长按未抢走话权。首次长按被系统 ACTION_CANCEL 中断。重试按住 33.3 秒，系统记录麦克风使用 30.08 秒，指挥端从检测到语音包到空闲约 29.8 秒。
- 另一次发言中重启独立服务，指挥端检测到连接中断后自动恢复为两人接入且频道空闲。现场端麦克风使用约 2.5 秒，恢复后没有自动发言。
- K40S 诊断页通过注册日志、往返耗时标签、编解码查询、日志筛选及取消清空测试。下表为系统可查询的编解码器数量，括号内为标记硬件加速的数量，不代表实测吞吐率。

| 设备 | AVC 编码 | AVC 解码 | AAC 编码 |
|---|---:|---:|---:|
| K80 Pro | 2（1） | 3（2） | 2（0） |
| K40S | 2（1） | 2（1） | 1（0） |

[DualDispatchTest.kt](../app/src/androidTest/java/com/zj/linkrescue/DualDispatchTest.kt) 新增模式仅供独立测试环境使用。closeAndDecline 解除已接警 SOS 并发送返回集合点指令，现场选择拒绝。liveMap 要求 A01 有位置，由用户确认高德隐私说明。talkBoth 使用真实麦克风，指挥端发言 4 秒后现场按住说话。busyLease 需现场按住超过 30 秒，radioReconnect 需发言时重启服务。

已关闭本次服务并移除双机临时 USB 转发，原 8000 服务未改动。两台手机保留测试 APK。电脑 build/stage7-20261224-103939.sqlite3 的 SOS 关联真实位置，勿公开分发。

## 仍待单独验证

- K40S 解锁后前台注册成功，先前锁屏连接超时的原因仍未定位。
- 未验证户外移动时标记跟随、真实地图加载失败降级、双方同一瞬间发起抢麦、耳机切换与主观听感。断线通过重启服务触发，实际网络切换留待网络专项。
- 前次连续图传未达 5 分钟，本阶段按计划跳过相机问题。

## 首轮测试环境（双机接入前）

2026-12-24 部分通过。K80 Pro 未接入 ADB，K40S 锁屏。使用 K40S、只读 Android 36.1 模拟器和 Python 模拟现场端 FIELD7 分项验证。电脑使用 127.0.0.1:18007 和独立 SQLite 库，未改动原 8000 服务。未启用真实位置、相机、麦克风、录像或高德地图 SDK。相机稳定性按计划暂缓。

### 首轮结果

| 项目 | 实际环境和结论 |
|---|---|
| 服务端 | 4 项 unittest 通过。新测试在两个独立 Uvicorn 进程之间复用同一临时数据库，检查接警、确认、拒绝定位和视频请求、过期回执拒绝、重启后同一 SOS 重发去重及解除。过期指令在库内仍为 PENDING，客户端根据 expires 判断过期。 |
| 指挥端调度 | 模拟器使用应用的 TerminalModel 接收模拟 SOS、接警、下发确认和视频请求，收到 CONFIRMED、DECLINED，未进行图传。K40S 的两项告警分组及排序测试通过。 |
| 地图降级 | 模拟器选择「仅看列表」后仍可查看 FIELD7、坐标系和精度。独立的客户端测试收到两次合成位置更新，精度依次为 10、20 米。未验证地图实际渲染。 |
| 对讲 | K40S 与模拟器分别通过 2 项 RadioTest，覆盖迟到授权、忙时按压及有效 PCM 处理。服务端测试覆盖话权互斥、释放和租约过期。模拟现场端持麦掉线后指挥端回到空闲，未使用真人语音。 |
| 实际重启 | 模拟器首次探测往返 3 ms，等待队列归零。终止并重启独立服务后，客户端自动重新注册，重新加入对讲频道，保留 ACCEPTED，随后发送解除，数据库确认 CLOSED。首次断言早于注册日志写入，修正测试等待条件后完整重跑通过。 |
| 诊断 | 模拟器验证注册日志、往返耗时标签、编解码查询、无匹配筛选、忽略大小写筛选、取消清空。K40S 查询到 AVC 编码器与解码器各 2 个，其中各 1 个硬件加速，AAC 编码器 1 个，系统未标为硬件加速。仅为系统声明的能力。 |

## 模拟复测入口

服务端独立回归和 Android 构建可从工程根目录执行。

```powershell
.\.venv\Scripts\python.exe -m unittest -v server.test_flow server.test_radio server.test_stage7
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
```

模拟调度需使用专用测试设备和空数据库。安装匹配的调试包及测试 APK，设备配置 B01 指挥端、127.0.0.1:8000，确保没有待发消息。仅在无现有 8000 转发时执行。下列命令假定仅连接一台测试设备。

```powershell
# 终端一。重启时保留当前环境变量，仅重新执行 uvicorn 命令。
$env:LINK_DB="build/stage7-$(Get-Date -Format yyyyMMdd-HHmmss).sqlite3"
.\.venv\Scripts\python.exe -m uvicorn server.main:app --host 127.0.0.1 --port 18007

# 终端二
adb reverse tcp:8000 tcp:18007
adb shell am instrument -w -e stage7 dispatch -e class 'com.zj.linkrescue.Stage7Test#dispatchAndReconnect' com.zj.linkrescue.test/androidx.test.runner.AndroidJUnitRunner

# 终端三，在 B01 在线后运行
.\.venv\Scripts\python.exe -m server.stage7_field
adb logcat -d -s Stage7
```

看到本次进程的 restart-ready 后，在 60 秒内重启终端一的服务。以终端二输出 OK 为准。结束后移除本次 adb reverse 转发。地图列表降级和诊断界面验证分别使用 [DualDispatchTest](../app/src/androidTest/java/com/zj/linkrescue/DualDispatchTest.kt) 的 mapList、diagnostics 模式，前者需在服务内预先上报 FIELD7 的 GCJ02 位置。

首轮已停止临时服务和只读模拟器，移除临时转发。K40S 保留测试 APK，电脑 build 目录保留仅含模拟数据的阶段七数据库。
