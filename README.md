# 掌温 WarmPalm

适配小米 14 Ultra 的 Android 离线演示。打开后默认进入控温模拟。应用不主动加热手机，不修改系统温控，不申请联网、唤醒锁、后台服务或 Root 权限。

## 体验

- 在电脑上直接用现代浏览器打开 [assets/index.html](assets/index.html)。点刻度或加减键选择 32–50°C，挑选 1、5、10、15 分钟或输入 1–60 的整数分钟。点击「开始模拟」查看预设曲线、倒计时、暂停和结束。
- 在 Android 版中打开「电池实测」，设置 25–42°C 的提醒值，再点「开始监测」。应用显示系统上报的当前、起始和最高电池温度，到达提醒值、读数丢失、系统热状态达到严重等级或倒计时结束时，在前台给出提示并停止监测。开始时已达到提醒值会立即提示。
- 计时仅在前台运行，锁屏和切出应用时暂停，回来后可手动继续。进程被系统终止后不恢复正在运行的计时。仅保留本机设置。
- 电脑预览版没有硬件读数。温度模拟固定从 26°C 开始，前 1/3 时长内完成升温，最长 35 秒。模拟曲线仅展示交互，不能用于预测手机实际发热。
- 电池温度与手握位置的温度可能相差很大。系统上报可能延迟或缺失。请勿把手机当暖手宝贴肤使用，不能依赖这个 Demo 做过热保护。

## 资源占用

电池读数来自 Android 的电池变化广播，Android 10 起同时监听系统热状态。前台每 5 秒以主进程 CPU 时间增量除以经过的时间，按单核百分比显示，不包括独立 WebView 渲染进程。首个周期可能含启动开销。使用中的倒计时每秒更新一次，退出前台即停止采样，不持有唤醒锁。

## Windows 构建和安装

使用 PowerShell 5.1、JDK 21、Android SDK Platform 37.0 和 Build Tools 37.0.0。将 JAVA_HOME 和 ANDROID_HOME 指向 JDK 和 SDK，或给 build.ps1 传入 -JdkBin 与 -SdkRoot。目标 API 35，最低 API 28。建议使用已更新的 Android System WebView。

```powershell
.\build.ps1
.\install-14u.ps1 -Launch
```

构建脚本输出 output/WarmPalm.apk 并校验签名和对齐。首次构建在 .local-signing 下创建仅本地使用的签名，随机密码由 Windows DPAPI 保护。若要在原安装上更新，请保留签名目录和 Windows 用户环境。不要将签名文件上传。

安装脚本只选择 ADB 已授权且在线、设备代号为 aurora 的小米 14 Ultra。多个连接时用 -Serial 指定，ADB 位置可用 -Adb 指定。省略 -Launch 只安装，不打开应用。也可在手机上直接打开 APK 安装。

## 回归测试

安装 Python 的 playwright 包及其 Chromium 浏览器后运行 `python tests/preview.py`。测试通过浏览器虚拟时钟和合成读数验证交互与提醒逻辑，截图保存在 output 中。脚本不操作手机。真机温度、CPU、WebView 兼容性及厂商系统行为需要在设备上另行验证。
