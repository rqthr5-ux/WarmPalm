# 掌温 1.4

适用于小米 14 Ultra 的 Android 离线应用。主界面提供「CPU 微暖」和「温度监测」。应用只显示 Android 报告的电池读数，温度上限用来停止本次运行。手机没有可供应用精确控温的加热器，手握位置的温度可能与电池读数差别很大。

## CPU 微暖

断开有线和无线电源，全屏打开应用。点刻度或加减键选择电池温度上限（30–50°C），可用 1–5 分钟快捷键，也可点「自定」输入 1–30 分钟的整数。默认 35°C、2 分钟、标准档。上限只用于停止运行，单次升温达到 2°C 时即使未到所选上限也会停止。点击「开启微暖」后，应用保持屏幕亮起，沿用系统亮度。由低优先级的 CPU 线程绘制流动的琥珀色背景。可以随时点击「停止微暖」。

「CPU 绘图」可选择以下档位。每轮绘图最多约 20 毫秒，同一帧内各线程分工绘制不同的行。完成一帧后等待下一轮，未完成的帧会接着画，全部绘制完成后才显示。

| 档位 | 绘图尺寸 | 最多绘图线程 | 每秒绘图轮数上限 |
| --- | --- | --- | --- |
| 轻量 | 360 × 720 | 1 | 5 |
| 标准 | 360 × 720 | 1 | 10 |
| 增强 | 360 × 720 | 1 | 20 |
| 性能 | 720 × 1440 | 4 | 约 30 |

性能档只在前 60 秒生效，之后切到增强档并释放辅助线程。性能档和增强档在电池读数达到 35°C 时自动降至标准，启动时也会检查。电池读数较开始上升 1°C 后，每轮最多约 10 毫秒，轻量每秒最多 5 轮，其余每秒最多 10 轮。本次运行中降档后不会自动调高。

线程独立检查截止时间，超过 8.5 秒未收到主线程状态更新也会退出。时间预算只适用于绘图线程，不能作为应用总 CPU 占用的上限。运行满 5 秒后，结束时会显示本次主进程平均 CPU 占用。

CPU 绘图会消耗电量和产生余热。机身可能没有明显升温。应用不修改全局设置或系统温控。请勿遮盖设备或贴肤取暖，感觉烫手请立即停止使用。

出现以下任一情况，应用会拒绝启动或结束当前微暖，并在结束时释放绘图线程和常亮请求。

- 计时结束，电池读数达到上限，或比本次开始时上升至少 2°C。
- 电池低于 10°C，剩余电量低于 20%，接通电源，或电池状态异常。
- 系统报告任何级别的热压力，或应用无法取得所需的温度、电量和热状态数据。
- 锁屏、切到后台、窗口失去焦点或进入分屏。

电池读数可能延迟。应用无法保证机身表面温度，不能替代硬件过热保护。微暖仅适用于支持热状态接口的 Android 10 及以上设备。

## 温度监测

该模式不改变亮度，可以在充电时使用。设置 25–42°C 的提醒值，使用预设时长或输入 1–60 整数分钟。应用在前台展示当前、起始和最高电池温度。计时结束、达到提醒值、读数丢失或系统热状态严重时给出页面提示。切到后台时暂停，返回后可以继续。

CPU 数字按应用主进程的 CPU 时间增量除以经过时间计算，每 5 秒更新，按单核百分比显示，不包含独立的 WebView 渲染进程。多线程同时运行时可以超过 100%。例如显示 150% 代表平均用掉相当于 1.5 个 CPU 核心的时间，全机 8 核合计占用另需从系统层测量。运行记录仅在本次会话内显示，设置保存在本机。没有联网权限、后台服务或 Root 依赖。

## 构建和安装

在 Windows PowerShell 5.1 下使用 JDK 21、Android SDK Platform 37.0 与 Build Tools 37.0.0。将 JAVA_HOME 与 ANDROID_HOME 指向 JDK 和 SDK，或给 build.ps1 传入 -JdkBin 与 -SdkRoot。最低 API 28，目标 API 35。建议使用已更新的 Android System WebView。

```powershell
.\build.ps1
.\install-14u.ps1 -Launch
```

构建脚本输出 output/WarmPalm.apk，校验签名和对齐。首次构建在 .local-signing 下创建仅本地使用的签名，随机密码由 Windows DPAPI 保护。后续更新请保留同一签名目录和 Windows 用户环境。签名材料和安装包不会提交到仓库。

安装脚本只选择 ADB 已授权且在线、设备代号为 aurora 的小米 14 Ultra。多个连接时用 -Serial 指定，ADB 位置可用 -Adb 指定。省略 -Launch 只安装，不打开应用。也可以在手机上直接打开 APK 安装。

## 测试

```powershell
New-Item -ItemType Directory -Force output/session-tests | Out-Null
javac -encoding UTF-8 --release 8 -d output/session-tests src/cn/rq/warmpalm/FramePainter.java src/cn/rq/warmpalm/DrawingPace.java src/cn/rq/warmpalm/DisplaySession.java src/cn/rq/warmpalm/AmberField.java tests/DisplaySessionTest.java tests/AmberFieldTest.java
java -cp output/session-tests cn.rq.warmpalm.DisplaySessionTest
java -cp output/session-tests cn.rq.warmpalm.AmberFieldTest
python tests/preview.py
```

Java 测试覆盖温度、电量、接电、热状态、1–30 分钟计时边界、绘图降档以及并行、分段绘图与单线程结果的一致性。界面回归测试使用 Python Playwright 与 Chromium，需要提前安装。测试中的合成数据和虚拟时钟只供验证交互使用，均不打入 APK。真实温升、线程退出和 CPU 占用需在手机上实测。
