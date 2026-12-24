# 阶段十 · K40S 承载调度和流媒体

## 面试前排练

K40S 已安装 Termux 和服务。服务无登录验证，默认监听所有 IPv4 接口，只在自己设密码的独立热点上运行。使用测试数据，演示结束及时关闭。

1. 两机关闭移动数据。K80 Pro 开启个人热点，K40S 连接，遇到无互联网提示选择保持连接。也可以由 K40S 开热点。
2. K40S 打开 Termux，在主目录运行 `bash ~/start.sh`。看到 `LinkRescue READY` 后切到 LinkRescue，保留 Termux 会话。建议把 Termux 的后台省电策略设为无限制，保持两机解锁。
3. K40S 选指挥端 B01，K80 Pro 选现场端 A01。进入右上角设置，点“自动发现服务器”，如系统提示则允许访问局域网。单个可达服务会自动填入地址及端口，多个服务需选择。核对后点“保存并进入终端”。更换热点后重新发现，注意原地址下的待发消息不会自动迁移。
4. 现场端长按 SOS，指挥端接警并下发指令，现场端确认。对准无隐私的物品回传视频。保持现场端在前台。停止视频后可断开现场端 Wi-Fi，发起另一条测试 SOS，再连回热点检查补发。
5. 回到 Termux，按辅助键 CTRL 再按 C。SQLite 保留在 ~/linkrescue/linkrescue.sqlite3，下次启动仍有历史记录。

发现使用 UDP 38554，发送本机和局域网查询，按响应来源取 IPv4，再检查 HTTP /health。仅新版 Termux 启动脚本启用该功能。发现不验证服务器身份，也不验证 RTSP 是否可播放。请使用可信热点。

热点屏蔽广播时可以手动填写。K40S 本机填 127.0.0.1。K80 Pro 开热点时，现场端填 K40S 的 Wi-Fi IP。K40S 开热点时，现场端填热点网关。默认控制端口 8000、媒体端口 8554。在现场端浏览器访问 http://服务器地址:8000/health 应显示 {"ok":true}。

双机配置页实测时先输入错误的地址与端口，再点击自动发现。K40S 填回 127.0.0.1，K80 Pro 填回 10.85.1.39，两端端口均为 8000 和 8554。未保存测试输入，重开后 A01 和 B01 均在线。

## 部署与更新

电脑端使用 FastAPI，手机端使用 Starlette 避免安装需要原生编译的 Pydantic 依赖。两端共用 server/dispatch.py 和 server/radio.py。手机仅启用 /health、/devices、/events 和 /ws。媒体使用项目的 MediaMTX 配置，仅 RTSP TCP。

在项目根目录运行 PowerShell 命令 `powershell -File termux/package.ps1`，将 build/linkrescue.tar.gz 复制到手机下载目录。首次安装需要联网。安装 Termux 后运行 termux-setup-storage 并允许访问下载目录。停止旧服务后执行以下命令，解压不会覆盖数据库。

```bash
mkdir -p ~/linkrescue
tar -xzf ~/storage/downloads/linkrescue.tar.gz -C ~/linkrescue
bash ~/linkrescue/termux/install.sh
bash ~/linkrescue/termux/start.sh
```

本次 K40S 已额外放置 ~/start.sh 快捷脚本。其他设备直接用上面的完整路径即可。指定监听地址时可用 `bash ~/linkrescue/termux/start.sh 127.0.0.1 8000 8554` 做本机自测，此时其他手机无法连接。

## 2026-12-24 实测

- K40S 使用 Termux GitHub v0.118.3 arm64、Python 3.14.11、MediaMTX 1.23.0。手机端从 Termux Bash 启动。默认端口下 K80 Pro 请求 /health 返回 200，向启动脚本发送 TERM 后两项服务均退出。
- 两机接入同一现有 Wi-Fi，K40S 10.85.1.39，K80 Pro 10.85.1.92。电脑仅用于部署、启动和测试控制。临时使用内存库与端口 18009、18555。LanPairTest 增加可选 originalHost 参数核对测试前配置，缺省仍为 127.0.0.1。
- M10A 双端测试通过，SOS CLOSED、指令 CONFIRMED。合成画面和静音 AAC，指挥端三次累计视频帧 56、132、180，音频缓冲区 150、322、431。现场端切后台后流中断，切回前台后测试完成。两机原配置均恢复。
- 尚未验证本次 K40S 自开热点、两机完全断公网、拔线手动启动、真实相机与麦克风、长时间后台运行。不能用本轮结果宣称已完成这些验证。
