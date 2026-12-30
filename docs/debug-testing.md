# 调试包真机测试流程

改了界面或文案后，用这套流程把调试包装到手机上，逐页截图检查。全程只用 `adb`，不需要 Android Studio。
命令都在项目根目录执行。

## 调试包和正式包的区别

| | 正式包 | 调试包 |
|---|---|---|
| 包名 | `com.yin.podsdroid` | `com.yin.podsdroid.alpha` |
| 名字 | AirPords | AirPords Dev |
| 图标 | 正常 | 琥珀色背景，底部有 DEV 标识 |
| 版本号 | `0.9.1` | `0.9.1-557038a`（示例） |

两个包可以同时装在一台手机上，测试不会动到正式包的数据和设置。
调试包的桌面入口是 `com.yin.podsdroid.alpha/.DevLauncher`，指向 `com.yin.podsdroid.MainActivity`。检查图标时，在手机桌面确认正式版为白底 AirPords，调试版为琥珀底 AirPords Dev。

Debug 版本号由 Gradle 自动拼成 `<版本号>-<Git 短提交 ID>`。后缀只标识 HEAD，不能体现未提交的修改。给维护者安装时，先将改动合入 `develop`，再从该分支构建。没有 Git 元数据的源码包使用 `-unknown`。

## 1. 构建

```bash
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

报 `Unable to locate a Java Runtime` 时先指定 JDK 17（Homebrew 装的在这里）：

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@17
```

安装包在 `app/build/outputs/apk/debug/app-debug.apk`。

## 2. 确认手机状态

```bash
adb devices -l
adb shell dumpsys power | grep -m1 mWakefulness=
```

- 第二条要是 `Awake`。`Dozing` / `Asleep` 说明息屏或锁屏了，截图会是全黑，点击也没用。
  这时请手机的主人解锁，不要自己去解。
- 手机可能正有人在用：截图里出现控制中心、别的 App 时，重新确认前台再继续。

```bash
adb shell dumpsys activity activities | grep -m1 topResumedActivity
```

## 3. 安装

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

在「其他」页查看版本号，或用下面两条命令核对手机上的版本后缀和本地提交 ID。

```bash
adb shell dumpsys package com.yin.podsdroid.alpha | grep versionName
git rev-parse --short=7 HEAD
```

小米 / HyperOS 会在手机上弹「USB 安装」确认框，十秒左右没点就报
`INSTALL_FAILED_USER_RESTRICTED: Install canceled by user`。保持手机亮屏，再装一次并在手机上点允许。

## 4. 授权并启动

第一次装要给权限，用命令给可以跳过引导页：

```bash
P=com.yin.podsdroid.alpha
for perm in BLUETOOTH_CONNECT BLUETOOTH_SCAN ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION; do
  adb shell pm grant $P android.permission.$perm
done
adb shell am force-stop $P
adb shell am start -n "$P/.DevLauncher"
```

想看权限引导页本身，就不要执行 `pm grant`。
重新安装后先 `force-stop` 再启动，否则可能还停在旧界面上。

## 5. 切换语言

应用支持中文和英文，默认跟随系统。测试时用命令切最快：

```bash
adb shell cmd locale set-app-locales com.yin.podsdroid.alpha --locales en      # 英文
adb shell cmd locale set-app-locales com.yin.podsdroid.alpha --locales zh-CN   # 中文
adb shell cmd locale set-app-locales com.yin.podsdroid.alpha --locales ""      # 跟随系统
adb shell cmd locale get-app-locales com.yin.podsdroid.alpha
```

应用开着时切换，界面会自己重建；等两秒再截图，太早会截到切换前的画面。
也可以在应用里切：「其他」>「语言 / Language」，和上面的命令是同一个开关。

## 6. 截图和操作

```bash
D=/tmp/airpords-shots; mkdir -p $D
adb exec-out screencap -p > $D/main.png
sips -Z 1100 $D/main.png        # 长边缩到 1100 像素，方便看
```

截图不要放进项目目录。

```bash
adb shell input tap 600 1650            # 点击
adb shell input keyevent 4              # 返回
adb shell input swipe 600 2000 600 800 300   # 向上滑（看主页下半部分）
```

点击坐标用的是屏幕的真实像素（`adb shell wm size`，小米 14 是 1200x2670）。
从缩小后的截图上量坐标时要换算：真实坐标 = 图上坐标 × 屏幕高度 ÷ 图片高度。
每次操作后等一秒左右再截图。页面内容会随连接状态变高变矮，坐标不要照抄上一次的，先截图再量。

## 7. 要检查哪些页面

不连耳机能看到的：

- 权限引导页（没授权时）
- 主页的未连接状态
- 弹窗与通知、支持作者、其他、常见问题

要耳机连着手机才能进的：

- 主页的电量、降噪模式那一排
- 主页的「预计可用」：左右耳分开显示，摘下的那只写「未佩戴」，戴上后显示时间，换模式后马上变；第一次用写「使用一段时间后可预估」，掉 6% 左右后才有时间；刚有时间时详细页提示「预估会逐渐变准」，大约完整用过两次后提示消失。点进去是详细页，里面各模式的时间和真换过去后主页显示的一致。调试日志里搜「预计可用」能看到每掉 1% 时的预估
- 音频与路径、均衡器、控制与手势，点主页名称打开的「关于耳机」

耳机被附近的 Apple 设备接走时连不上手机，在手机蓝牙列表里点一下耳机拉回来。
正式包和调试包同时开着会抢耳机的控制通道，连接异常时先把正式包停掉：`adb shell am force-stop com.yin.podsdroid`。

英文比中文长，重点看这几处有没有截断或贴边：

- 主页三个电量下面的标签（如 `Case · Not connected`）
- 降噪模式四格、「按住来回切换」四格里的 `Transparency`
- 「关于耳机」里序列号、固件版本这几行
- 各页右侧的状态文字（如 `Overlay off`）

中英文都要看一遍：改英文排版时容易把中文的样子也改了。

## 兼容模式（模拟 Android 17 以下）

Android 17 以下打不开控制通道，App 进入兼容模式：只显示电量，状态卡写「仅提供部分功能」。手头没有旧系统手机时，调试包可以模拟：

```bash
adb shell setprop debug.airpords.legacy 1
adb shell am force-stop com.yin.podsdroid.alpha
```

重新打开调试包，戴上耳机后检查主页、连接弹窗、常驻通知、小组件和「查找」。兼容模式要一直扫描广播，所以「其他」页只有「兼容模式」，没有「电量优化」。
这个开关只对调试包有效，模拟期间不会去连控制通道。测完关掉：

```bash
adb shell setprop debug.airpords.legacy 0
adb shell am force-stop com.yin.podsdroid.alpha
```

## 直接给耳机发指令、触发连接

调试包多两个广播入口，正式包里没有。App 要在运行中，日志里以「调试：」开头。

给耳机写一个控制项（`id`、`value` 都是 0–255 的十进制数；耳机要已经连上）：

```bash
adb shell am broadcast -a com.yin.podsdroid.alpha.DEBUG_CONTROL -p com.yin.podsdroid.alpha --ei id 49 --ei value 2
```

上面这条是把充电盒声音（`0x31`）关掉。需要第二个字节时再加 `--ei value2 <数>`。写进去的设置留在耳机里，测完记得写回原来的值。

耳机没连着手机时，触发一次和界面上点「连接」一样的连接：

```bash
adb shell am broadcast -a com.yin.podsdroid.alpha.DEBUG_CONNECT -p com.yin.podsdroid.alpha
```

正常会先请系统连音频，日志里有「请系统连接 … 的音频」。加 `--es how aap` 则跳过这一步、直接拨控制通道，用来对比两种方式从发起到读到模式各要多久。

控制通道每次接通约半秒后，App 会核对一次这副耳机的音频有没有连上，没连上就请系统补连一次，日志里有「已连接但音频没连上，请系统连接音频」和「音频已连上」。`--es how aap` 正好能造出「控制通道通了、音频没连」的状态，用来验证这次补连。

## 关联启动

「弹窗与通知 → 保持后台运行 → 关联启动」打开后，耳机连上手机时由系统在后台启动 App。它不需要自启动权限，把 App 从最近任务划掉后也有效。打开开关时系统会弹一次确认框，要在手机上点「允许」。

不用反复戴耳机，可以让系统模拟一次连接：

```bash
adb shell cmd companiondevice list 0 | grep -B2 -A6 podsdroid.alpha   # 有输出说明已登记，记下其中的 mId
adb shell am force-stop com.yin.podsdroid.alpha                       # 等同于从最近任务划掉
adb shell cmd companiondevice simulate-device-event <mId> 2           # 模拟「蓝牙已连接」，3 是断开
adb shell pidof com.yin.podsdroid.alpha                               # 有进程号说明被拉起
adb logcat -d | grep -E "CDM_|Start proc.*podsdroid.alpha"            # 系统这一侧的记录
```

要看的几点：

- 被拉起后屏幕停在原来的页面，不会打开 App
- 模拟事件时耳机并没有连着手机，不应出现弹窗和通知栏电量；真的戴上耳机、并且开了「通知栏显示电量」时才出现
- 耳机连着时强行停止调试包，系统约 10 秒后把它拉回，通知栏电量恢复，不弹窗
- 自启动也开着时，同一次连接只处理一次：`PodsDroid` 日志里只有一条「检测到 … 已连接」
- 关掉开关后 `cmd companiondevice list 0` 里不再有调试包

## 8. 桌面小组件

「耳机电量」有 2×1、2×2、4×2 三种尺寸，只切模式的「降噪模式」有 2×1 和 3×1 两种。App 的「弹窗与通知 → 桌面小组件」里有所有小组件的实时预览和手动步骤；桌面支持时点一下预览就会弹出系统的添加确认框（Pixel 桌面、模拟器和小米都支持）。小米上还要先在应用权限的「其他权限」里打开「桌面快捷方式」，没开时点预览会先提示，再跳到权限页：

```bash
adb shell appops get com.yin.podsdroid.alpha 10017   # allow 才能从 App 里添加
```
HyperOS 上的添加路径：长按桌面空白处 →「小部件」→「全部应用」→ 列表最底下的「安卓小部件」→「AirPords Dev」。
小米自己的小部件列表和搜索里找不到它：那里只收小米审核过的小部件。所以清单里也不要加 `miuiWidget` 标记，加了反而会被整个藏起来。

```bash
adb shell dumpsys appwidget | sed -n '/^Widgets:/,/^Hosts:/p' | grep -B2 podsdroid.alpha   # 桌面上放了哪几个
```

要看的几种状态：

- 已连接：三个电量，不显示「已连接」字样；电量 20% 及以下变橙、10% 及以下变红
- 耳机连着手机、但 App 进程刚起来（比如刚装完）：显示「轻点连接」，点一下打开 App 后电量出来
- 耳机断开：「未连接」，名字还是上次连过的那副
- 两种样式（「桌面小组件」页里的「样式」）：纯色跟着系统深浅色；玻璃始终是深色半透明，放在亮壁纸和暗壁纸上都看一下
- 深色模式、英文：4×2 圆环下面的 `Left / Right / Case · Charging` 有没有截断（没有模式那一排时才有这行字）
- 连着、耳机支持降噪时的模式按钮：2×2 右下角在通透和降噪之间切（关闭、自适应时点一下到降噪）；4×2 底下一排四个模式；2×1「降噪模式」只有通透、自适应、降噪，处在关闭时上面写「关闭」、三个都不选中；3×1 是关闭、通透、自适应、降噪四个。每点一下，`PodsDroid` 日志里有「小组件：切换到 …」和耳机回报的 `← 控制 0x0D`，App 主页和其他小组件跟着变
- 没连上、或耳机不支持降噪（如 AirPods 4 普通版）：2×2 和 4×2 不显示模式按钮，「降噪模式」整块换成一行状态
- 英文：2×2 右下角的 `Transparency` 会自动缩小字号，看是否完整

HyperOS 的桌面会用自己的引擎重画小组件，不认的指令直接丢掉，丢了也不报错，只在桌面的日志里留一行。改了小组件后点一圈，再查：

```bash
adb logcat -d --pid=$(adb shell pidof com.miui.home) | grep -E "DROPPED|not implemented"   # 应该什么都没有
```

不要用 `./gradlew connectedDebugAndroidTest` 跑测试：跑完会把调试包卸载，桌面上的小组件跟着消失，还要重新给权限。
它还要另装一个测试包，小米会弹「USB 安装」确认框，没人点就失败。

## 9. 看日志

应用里的调试日志同时会写到 logcat，标签是 `PodsDroid`（内容是中文）：

```bash
adb logcat -s PodsDroid
```

应用内的日志页要先打开调试模式：「其他」里连点五次「当前版本」。

### 模拟控制会话被别的程序接管

耳机对一台手机只认一个控制会话：后握手的程序会把先来的挤掉，先来的只收到一个 `02 00 04 00 00 00`，蓝牙通道不会断。
正式包和调试包正好能互相当「别的程序」：

1. 耳机连着手机，先打开调试包，等电量显示出来，并挂上 `adb logcat -s PodsDroid`。
2. 打开正式包，等它连上。调试包的日志应出现「控制会话被别的程序接管」，约 2 秒后自动接回，电量重新出现。
3. 让正式包再连一次（停掉再打开）。调试包这次不再抢回，日志出现「控制会话又被别的程序接管」。
4. 切回调试包，它会自动接回，约 1 秒内电量重新出现。所以这样测看不到「耳机正由其他应用控制」的提示，
   它只在应用停在前台时被接管才会出现，例如在下拉的控制中心里操作系统自带的耳机控制。
5. 反过来再测一次：两个包都停掉，先打开正式包等电量出现，再打开调试包。后到的一方收不到任何回应，
   日志应出现「耳机没有应答握手，换一条控制通道」，约 3 秒内恢复。
6. 两边同时连：两个包都留在后台，把耳机放回盒里合盖 10 秒，再取出，重复几次。耳机一连上，两个包会同时被唤醒，
   谁先接通不固定。后到的一方第一次换通道常会撞上对方的重试，日志连续出现两次「耳机没有应答握手」，第二次换完就有电量，
   从耳机连上算起约 5 秒。换两次都没有回应就显示「耳机正由其他应用控制」，不能停在「已连接」却没有电量。

调试包装着就会在耳机连上时自己启动，不打开也会抢。平时用正式包时把调试包卸载或停用。

反馈里对应的事件是 `SESSION_TAKEN`、`CHANNEL_RENEW`、`SESSION_YIELDED`，后到的情况是 `NO_REPLY`。`HANDSHAKE_REPLY 133`（0x85）出现在 `HANDSHAKE_REPLY 0` 之后，是同一条通道重复握手，属于正常；通道一上来就是它，说明握手被拒绝，目前只在几个程序抢着连时见过。`PACKETS` 行的 `idle` 是最后一次收到耳机数据到提交时隔了多久。

## 诊断日志在重启后保留

反馈里的诊断日志同时存在 App 私有目录的 `no_backup/diagnostics.log`，进程被清理后下次打开仍能看到。每次运行以 `RUN_START 月-日 时:分:秒 版本` 开头，`+…ms` 从这一刻算起。文件最多 64 KB，满了只留最近 200 条；反馈里附上重启前的最后 80 条。`PREVIOUS_EXIT` 是系统记录的上次退出原因，例如小米从最近任务划掉是 `USER_REQUESTED SwipeUpClean` 或 `SYSTEM_CLEANED SwipeUpClean`。

```bash
P=com.yin.podsdroid.alpha
adb shell run-as $P kill -9 $(adb shell pidof $P)              # 不打招呼直接杀掉，模拟系统清理
adb shell am start -n $P/.DevLauncher
adb shell run-as $P cat no_backup/diagnostics.log | tail -20   # 应有杀掉前的记录和新的 RUN_START
```

再打开「其他 → 问题反馈」，预览里的诊断日志应从上一次运行开始。设备信息里的 `fastConnect` 是小米快连的开关，`Since app start` 是这次启动以来各类关键事件的次数。

## 10. 收尾

```bash
adb shell cmd locale set-app-locales com.yin.podsdroid.alpha --locales ""
```

把语言恢复成跟随系统。调试包可以留在手机上；要删掉：

```bash
adb uninstall com.yin.podsdroid.alpha
```

## 还没覆盖的

下面这些没有现成的命令能触发，需要真的操作耳机才看得到：

- 连接弹窗：把耳机从盒里取出，或在「弹窗与通知」里点「预览弹窗」（要先给悬浮窗权限）
- 常驻电量通知、低电量提醒、连接提示通知
- 各个确认对话框和 Toast
