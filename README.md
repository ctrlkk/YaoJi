# 药记 · YaoJi

一款用 Kotlin 编写的离线 Android 服药提醒应用。无需注册，无网络权限，支持 Android 8.0 及以上版本。

[下载最新 APK](https://github.com/ctrlkk/YaoJi/releases/latest) · [反馈问题](https://github.com/ctrlkk/YaoJi/issues) · [MIT 许可证](LICENSE)

应用包名：`io.github.ctrlkk.yaoji`。安装包文件名为 `YaoJi-版本号.apk`。

## 使用

支持简体中文和英文，默认跟随系统，未匹配到支持的语言时使用英文。Android 13 及以上可在「设置 → 应用外观 → 应用语言」单独切换。日期和星期随语言变化，时间使用 24 小时制。切换语言不会翻译你填写的药名、剂量和备注。

**English:** YaoJi is an offline medication reminder for Android 8.0 and later. No account or internet access is required. On Android 13 and later, go to **Settings → Appearance → App language** to change the language. Earlier versions follow the system language. Times use the 24-hour clock.

1. 在「计划」中添加药品，填写每次用量和备注，选择重复的星期和一个或多个提醒时间。
2. 允许通知，在「设置 → 桌面小组件」选择卡片。上下滑动可查看当天其他安排。
3. 暂时不方便时，点「稍后提醒」选择稍晚的时间。划掉通知后，桌面仍显示待服。实际服药后再点「已服」。
4. 在「今日」可撤销当天的误操作，在「记录」查看近七天的已服记录。

同一种药每天的多次提醒独立记录。推迟只影响当天这一次，不会改变后续计划。提醒时间以手机本地时间为准，跨日后显示新一天的安排。

<p>
  <img src="docs/screenshots/widgets.png" width="30%" alt="多种尺寸的桌面小组件">
  <img src="docs/screenshots/background.png" width="30%" alt="后台运行保障页面">
  <img src="docs/screenshots/background-dark.png" width="30%" alt="深色模式下的后台运行保障页面">
</p>

截图来自 Android 模拟器。

## 提醒与兼容性

- **桌面小组件**：提供 2×1、2×2、3×2、4×2、4×3 五种预设。可显示的内容和按钮取决于桌面分配的空间。
- **深色模式**：应用可跟随系统或手动切换。桌面小组件和通知跟随系统外观。
- **后台运行**：通过 `AlarmManager` 安排非精确提醒，省电策略可能导致延迟。「设置 → 后台运行保障」可检查通知、电池优化并发送测试提醒。自启动与最近任务锁定需按机型手动确认。强行停止应用后请重新打开。
- **待服提醒**：Android 16 及以上默认在到点后请求实时更新。状态栏胶囊只显示「待服」或待服次数，展开通知可查看药名、剂量和备注。多次同时到点时优先展示最早的一次，其他提醒仍可单独操作。选择「取消置顶」可将本次恢复为普通通知。
- **推迟与测试**：推迟会暂时移除本次待服提醒，重新到点后再提醒。可选倒计时使用普通通知。「设置 → 灵动岛 · 待服提醒」可关闭自动请求，也可以单独运行 60 秒的模拟待服测试。系统和厂商决定是否展示胶囊，未获提升时保留普通通知。

以下是 Android 17 模拟器上单次待服、多次待服和展开通知的效果：

<p>
  <img src="docs/screenshots/due.png" width="30%" alt="状态栏显示待服">
  <img src="docs/screenshots/multiple.png" width="30%" alt="状态栏显示待服两次">
  <img src="docs/screenshots/notifications.png" width="30%" alt="待服提醒和普通倒计时分别显示">
</p>

药记只提供提醒和记录，不判断服药剂量、间隔或漏服后的处理方式。请遵循医嘱，重要用药建议另设备用提醒。

## 数据与权限

药品、计划和记录保存在应用私有的 `SharedPreferences` 中，没有云同步或导出功能。记录页展示近七天，较早的数据不会自动删除。清除应用数据或卸载会丢失本地记录。通知和桌面卡片可能显示药名、剂量和备注，请留意锁屏与桌面隐私设置。

| 权限 | 用途 |
| --- | --- |
| `POST_NOTIFICATIONS` | 发送提醒与测试通知 |
| `POST_PROMOTED_NOTIFICATIONS` | 请求系统将待服提醒显示为实时通知 |
| `RECEIVE_BOOT_COMPLETED` | 重启后恢复提醒安排 |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | 用户主动选择后，打开系统电池优化豁免授权框 |

## 本地构建

使用 JDK 17 和 Android SDK 36，安装 Android SDK Build-Tools 36.0.0。将 `ANDROID_HOME` 指向 SDK 目录，或用 Android Studio 打开仓库根目录。项目使用 Gradle Wrapper，首次构建需要联网下载构建依赖。

```bash
# Linux / macOS
./gradlew assembleDebug
```

```powershell
# Windows
.\gradlew.bat assembleDebug
```

调试包位于 `build/outputs/apk/debug/YaoJi-debug.apk`。`assembleRelease` 生成未签名的发布包。仓库不包含签名密钥，自行签名的构建无法直接覆盖官方发布包。请勿为安装调试版而卸载有重要记录的版本。

## 代码结构

项目使用单一 Android 应用模块，源码在 [`src/main/kotlin/io/github/ctrlkk/yaoji`](src/main/kotlin/io/github/ctrlkk/yaoji)。

| 文件 | 职责 |
| --- | --- |
| `MainActivity.kt` | 今日、计划、记录、设置与通用界面组件 |
| `Plans.kt` | 服药计划、按次记录与推迟 |
| `Reminder.kt` | 定时调度、通知、倒计时与广播处理 |
| `Widget.kt`、`DoseList.kt` | 桌面卡片、滚动列表与单次操作 |
| `BackgroundActivity.kt` | 权限状态、后台运行指引与通知测试 |

提交问题时请附上 Android 版本、设备型号和复现步骤。截图请先遮挡个人用药信息。

## 许可证

本项目采用 [MIT License](LICENSE)。复制或分发时请保留版权声明和许可文本。
