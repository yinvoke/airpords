# 调试包真机测试流程

改了界面或文案后，用这套流程把调试包装到手机上，逐页截图检查。全程只用 `adb`，不需要 Android Studio。
命令都在项目根目录执行。

## 调试包和正式包的区别

| | 正式包 | 调试包 |
|---|---|---|
| 包名 | `com.yin.podsdroid` | `com.yin.podsdroid.alpha` |
| 名字 | AirPords | AirPords Dev |
| 图标 | 正常 | 琥珀色背景，底部有 DEV 标识 |
| 版本号 | `0.6.0` | `0.6.0-alpha` |

两个包可以同时装在一台手机上，测试不会动到正式包的数据和设置。
调试包的桌面入口是 `com.yin.podsdroid.alpha/.DevLauncher`，指向 `com.yin.podsdroid.MainActivity`。检查图标时，在手机桌面确认正式版为白底 AirPords，调试版为琥珀底 AirPords Dev。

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
- 音频与路径、均衡器、控制与手势、关于设备

耳机被附近的 Apple 设备接走时连不上手机，在手机蓝牙列表里点一下耳机拉回来。
正式包和调试包同时开着会抢耳机的控制通道，连接异常时先把正式包停掉：`adb shell am force-stop com.yin.podsdroid`。

英文比中文长，重点看这几处有没有截断或贴边：

- 主页三个电量下面的标签（如 `Case · Not connected`）
- 降噪模式四格、「按住来回切换」四格里的 `Transparency`
- 「关于设备」里序列号、固件版本这几行
- 各页右侧的状态文字（如 `Overlay off`）

中英文都要看一遍：改英文排版时容易把中文的样子也改了。

## 8. 看日志

应用里的调试日志同时会写到 logcat，标签是 `PodsDroid`（内容是中文）：

```bash
adb logcat -s PodsDroid
```

应用内的日志页要先打开调试模式：「其他」里连点五次「当前版本」。

## 9. 收尾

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
