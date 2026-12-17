# 双屏手势 · DuoGestures

为双屏掌机（如 **Retroid Pocket Duo Lite Plus**）的下屏补齐与上屏一致的独立手势，并用机身返回键实现跨屏操作的 Android 应用。

**免 root**：通过 Shizuku（adb / 无线调试 级别权限）+ 无障碍服务实现，上屏完全保留系统原生手势，下屏由本应用独立接管。

## 功能

### 下屏独立手势
- **底部手势条**：上滑松手 → 回桌面；上滑并停顿 → 打开最近任务。手势区高度、停顿判定时长可调，也可关闭底部提示条（小白条）。
- **顶部下拉面板**：从下屏顶部向下滑，打开与上屏下拉功能一致的快捷面板：
  - 时钟与日期
  - 磁贴开关（**每行 4 项**，可自定义显示内容与顺序）：Wi-Fi、蓝牙、勿扰模式、飞行模式、自动旋转、深色模式、定位、充电常亮
  - 亮度滑块
  - 通知列表：点按通知在下屏打开对应应用，支持单条清除、全部清除
  - 在应用主界面「下拉菜单磁贴 → 自定义」里可以开关每个磁贴，并用 ↑ ↓ 调整顺序（也可一键恢复默认）
- **上屏不受影响**：上下屏手势互不干扰，上屏仍由系统原生处理。

### 最近任务面板
- 点按应用行 → 把该应用切到前台（它原来在哪块屏就在哪块屏显示）。
- 每行右侧可选 **「移到上屏 / 移到下屏」** 按钮 → 把应用整屏移到另一块屏；不需要时可在主界面关闭该按钮（关闭后仍可点按整行切前台）。

### 返回键手势
- **长按返回键**（默认 550 ms，达到时长**立刻生效，无需松手**）：把当前焦点屏上正在运行的应用整屏切到另一块屏。
- **点按两次返回键**（默认间隔 300 ms）：把输入焦点切到另一块屏（上屏 ⇄ 下屏），目标屏会闪现蓝色发光边框与「焦点已切到下屏 / 上屏」提示胶囊，一眼看清焦点在哪块屏。
- **单次点按**：等待双击判定间隔后，作为普通「返回」发送到当前焦点屏，避免误触发。

## 环境要求
- Android 11+（minSdk 30），targetSdk / compileSdk 36
- 已在 **Retroid Pocket Duo Lite Plus（Android 16）** 上实测：上屏 display 0（1920×1080）、下屏 display 2（1280×960）
- 已安装 **Shizuku** 并启动服务（无线调试或 adb 方式均可）
- 无需 root

## 安装与使用

1. 下载 [Releases](https://github.com/sicmomo/DuoGestures/releases) 中的 `DuoGestures-debug.apk` 并安装；或按下方「构建」自行编译。
2. 安装并启动 **Shizuku**（按 Shizuku 应用内指引：无线调试配对 / adb 启动）。
3. 打开「双屏手势」：
   - 点击 Shizuku 授权，弹窗选择始终允许；
   - 开启无障碍服务「双屏手势 · 下屏手势条」；
   - 在主界面点击「启用全部功能」一键开启各项。
4. 首次打开下屏下拉面板时会提示授予通知读取权限，点击提示条即可一键授权（也可用 adb 命令）：
   ```bash
   adb shell cmd notification allow_listener com.duo.gestures/com.duo.gestures.NotificationCollector
   ```

## 设置项

| 设置 | 默认值 | 说明 |
| --- | --- | --- |
| 启用下屏手势条 | 开 | 下屏底部手势区与小白条 |
| 手势区高度 | 30 dp | 下屏底部可触发上滑的区域高度 |
| 停顿判定时长 | 420 ms | 上滑后停顿多久打开最近任务 |
| 显示底部提示条（小白条） | 开 | 关闭后手势区仍然可用，只是不可见 |
| 启用下屏下拉菜单 | 开 | 下屏顶部下拉面板 |
| 显示顶部下拉提示条 | 开 | 顶部 24 dp 的下拉热区提示 |
| 下拉菜单磁贴 | 全部 8 项启用 | 自定义面板显示的磁贴及顺序（↑ ↓ 排序、可恢复默认），面板每行显示 4 项 |
| 最近任务显示「移到上屏/下屏」按钮 | 开 | 关闭后仅保留点按切前台 |
| 启动指定应用 | 未选择 | 上滑/上滑停顿可改为启动指定应用 |
| 长按返回键切换应用所在屏幕 | 开 | 长按达标即切屏，无需松手 |
| 长按判定时长 | 550 ms | 长按触发阈值 |
| 点按两次切换屏幕焦点 | 开 | 双击返回键切焦点并显示特效 |
| 双击判定间隔 | 300 ms（180–500） | 两次短按的最大间隔；也是单次返回的延迟 |

## 权限与隐私
- **无障碍服务**：仅用于在下屏绘制手势条 / 下拉面板 / 最近任务 / 焦点特效，以及监听机身返回键。不读取屏幕上的文字，也不采集其他应用的内容。
- **Shizuku**：用于执行 `input`、`am`、`cmd statusbar`、`settings` 等 shell 命令，实现跨屏启动 / 移动应用、切换系统开关与焦点。
- **通知读取**：仅用于在本地下屏下拉面板中展示通知、点击打开对应应用。
- **无网络权限**：应用未申请 `INTERNET` 权限，不联网、无统计、无遥测，所有设置与日志仅保存在本地。

## 构建

- JDK 17
- Android SDK：Platform 36、Build-Tools
- Gradle 8.13（仓库自带 Wrapper）

```bash
./gradlew assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

也可以直接用 Android Studio 打开工程同步构建。

## 调试（可选，仅 adb）
应用内置了一个仅用于 adb 调试的广播入口（需带 `-f 0x01000000`）：

```bash
# 查看状态
adb shell am broadcast -f 0x01000000 -a com.duo.gestures.CMD --es cmd state
# 下屏模拟上滑 / 上滑停顿
adb shell am broadcast -f 0x01000000 -a com.duo.gestures.CMD --es cmd pad --es g swipe
adb shell am broadcast -f 0x01000000 -a com.duo.gestures.CMD --es cmd pad --es g hold
# 模拟返回键手势
adb shell am broadcast -f 0x01000000 -a com.duo.gestures.CMD --es cmd backtap
adb shell am broadcast -f 0x01000000 -a com.duo.gestures.CMD --es cmd dbltap
# 打开下屏下拉面板
adb shell am broadcast -f 0x01000000 -a com.duo.gestures.CMD --es cmd shade
# 诊断：设置下拉菜单磁贴顺序 / 启用项 / 恢复默认
adb shell am broadcast -f 0x01000000 -a com.duo.gestures.CMD --es cmd tiles --es order wifi,bt,dark --es enabled wifi,dark
adb shell am broadcast -f 0x01000000 -a com.duo.gestures.CMD --es cmd tiles --es reset 1
```

运行日志保存在 `/sdcard/Android/data/com.duo.gestures/files/duo.log`，也可在主界面「运行日志」卡片查看与清空。

## 已知限制
- 目前仅针对 Retroid Pocket Duo Lite Plus 的双屏布局（display 0 = 上屏，display 2 = 下屏）做了适配与实测，其他双屏设备的屏幕 ID 与分辨率可能需要调整。
- 单次返回会等待一个双击判定间隔（默认 300 ms）才发出，这是为了区分单按与双击。
- 长按返回键切屏使用系统 `am display move-stack`，适用于整屏显示的普通任务。
- 磁贴里的「深色模式」「定位」「充电常亮」分别依赖系统 `cmd uimode night`、`cmd location set-location-enabled`、`settings put global stay_on_while_plugged_in`；个别机型若不支持，切换失败后会自动回弹为真实状态，不影响其他磁贴。
- 发布包为 debug 签名，适合个人使用与测试。

## License

[MIT](LICENSE)
