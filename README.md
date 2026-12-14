<p align="right">简体中文 · <a href="README.en.md">English</a></p>

<img src="docs/logo.svg" alt="AirPords 图标" width="150" align="left" hspace="20">

<img src="docs/title.svg" alt="AirPords" height="56"><br>
**在安卓手机上像 iPhone 一样管理 AirPods：看电量、切换噪声控制、调均衡器、改手势**<br>
免费、开源、没有广告，不需要 root<br>
[![Release](https://img.shields.io/github/v/release/yinvoke/airpords?label=release&color=blue)](https://github.com/yinvoke/airpords/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/yinvoke/airpords/total?label=downloads&color=brightgreen)](https://github.com/yinvoke/airpords/releases)
[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-blue.svg)](LICENSE)
[![Android 17+](https://img.shields.io/badge/Android-17%2B-3DDC84?logo=android&logoColor=white)](#已测试的设备)

<br clear="left">

| 下载 | 地址 | 说明 |
|---|---|---|
| GitHub | **[⬇️ 下载最新版 APK](https://github.com/yinvoke/airpords/releases/latest)** | 在页面下方的 Assets 里 |
| 蓝奏云 | [国内下载](https://wwbou.lanzouq.com/b00oeeydyf) | 密码 `4z4x`，GitHub 打不开时用 |

> **需要 Android 17 或更高版本。** 更早的系统不允许普通 App 连接 AirPods 的控制通道，App 能打开，但会一直连不上。

<table>
  <tr>
    <td align="center" width="25%"><img src="docs/screenshots/main.jpg" alt="主页"><br>主页</td>
    <td align="center" width="25%"><img src="docs/screenshots/audio.jpg" alt="音频与路径"><br>音频与路径</td>
    <td align="center" width="25%"><img src="docs/screenshots/gestures.jpg" alt="控制与手势"><br>控制与手势</td>
    <td align="center" width="25%"><img src="docs/screenshots/popup.jpg" alt="连接弹窗"><br>连接弹窗</td>
  </tr>
</table>

## 功能

- 通知栏电量展示
- 低电量提醒
- 降噪模式调整
- 支持耳机原生功能设置
- 查找耳机
- 连接弹窗
- 设备信息

### 不支持的功能

- 空间音频、头部追踪
- 耳机固件更新
- 苹果「查找」网络的地图定位

## 安装

1. 用手机浏览器打开 [最新版本页面](https://github.com/yinvoke/airpords/releases/latest)
2. 在页面下方的 **Assets** 里点 `AirPords-x.x.x.apk` 下载
3. 下载完点开安装包；如果系统提示「禁止安装未知来源应用」，按提示允许浏览器安装即可

GitHub 打不开或下载很慢的话，用[蓝奏云](https://wwbou.lanzouq.com/b00oeeydyf)（密码 `4z4x`）：打开后选版本号最大的那个 `AirPords-x.x.x.apk`。两边是同一个安装包。

以后有新版本，App 里「其他 → 检查更新」会提示。

第一次打开：

1. 先在系统的蓝牙设置里配对并连上 AirPods
2. 打开 AirPords，允许「附近的设备」权限
3. 想要连接弹窗和常驻电量的话，到「弹窗与通知」里开启悬浮窗权限和自启动，并且不限制电池用量（小米上叫省电策略）

## 已测试的设备

| 手机 | 系统 | 耳机 | 结果 |
|---|---|---|---|
| 小米 14 | HyperOS 4（Android 17） | AirPods 5（A3441，固件 9B47） | 以上功能可用 |

其他手机和耳机型号还没有测过，欢迎反馈。

## 问题反馈

遇到问题后打开「其他 → 问题反馈」。未连接、尚未授予蓝牙权限或模式切换未获确认时，也可以直接在对应页面点「问题反馈」。

- **[在 GitHub 提交 Issue](https://github.com/yinvoke/airpords/issues/new)**。通常处理更快，还能跟踪进度。请写明手机型号、系统版本、耳机型号、应用版本和复现步骤。内容公开，请勿贴出原始日志、序列号或个人信息。
- **应用内反馈**无需登录。可以选填联系邮箱，方便我们跟进问题或在修复后通知你。复制文字时不包含该邮箱。点击「提交反馈」后，[邮件转发服务](feedback/README.md) 会将反馈发至开发者邮箱，文字保留 30 天。最多可选 3 张图片。有图时，图片和勾选的诊断日志（TXT）随同一封邮件发送。无图时，勾选的日志放在正文。请先遮挡个人信息。未配置表单或接收地址时，调试包仅连接本地收件箱，正式包可复制报告。

## 常见问题

App 里「其他 → 常见问题」有更完整的说明，这里列几条最常见的：

- **一直显示「未连接」**：先在系统蓝牙里连上耳机，再回到主页下拉刷新。耳机正在给 iPhone / Mac 用时可能连在那边，在手机蓝牙列表里点一下耳机切回来。
- **戴上耳机不会自动连手机**：耳机也在 Mac、iPhone 或 iPad 上用过的话，戴上时多半是被附近的 Apple 设备先接走了。在主页点「立即连接」，或在手机蓝牙列表里点一下耳机，可以把它拉回手机。
- **充电盒电量显示「—」**：充电盒的电量由耳机代报，盒盖打开并且至少有一只耳机在盒里时才有。
- **手机提示有未知的 AirPods 跟着我**：耳机绑定过 Apple 账户后会加入「查找」网络，安卓会把它当成陌生追踪器。这是你自己的耳机，在提醒里选择忽略即可。

## 工作原理

AirPods 和 Apple 设备之间用一套私有协议（AAP）通信，跑在经典蓝牙的 L2CAP 通道（PSM 0x1001）上。AirPords 通过系统的隐藏接口建立这条通道，然后收发协议包。

- 协议字节参考了社区的逆向文档（[LibrePods](https://github.com/kavishdevar/librepods)），代码为独立实现
- 均衡器（opcode `0x63`）和固件构建号的解码（如 `9503472` → `9B47`）是本项目自己对照出来的，见 `aap/AapProtocol.kt`
- 自动联网仅用于查询 Apple 公开固件清单和检查本仓库的 Release。反馈表单只在你点提交后发送，诊断日志不含蓝牙地址、设备名称、序列号和原始数据包。打开 GitHub 不会携带表单内容。

## 从源码构建

需要 JDK 17 和 Android SDK。

普通开发不需要发布密钥：

```bash
./gradlew testDebugUnitTest assembleDebug
```

这样打出来的是测试包：名字叫 AirPords Dev，包名 `com.yin.podsdroid.alpha`，版本号带 `-alpha`。
它和正式版互不覆盖，可以同时装在一台手机上；两个同时开着会抢耳机的控制通道，测试时先把正式版停掉。

把测试包装到手机上逐页检查的完整步骤见 [docs/debug-testing.md](docs/debug-testing.md)。

### 发布正式版

正式版用独立的 PKCS#12 密钥库签名（别名 `airpords`），每个版本都必须是同一张证书，否则用户没法覆盖安装。
密钥库和密码只放在维护者本机，不要提交到 Git。

发版步骤：

1. 改 `app/build.gradle.kts` 里的 `versionCode` 和 `versionName`，提交并推送到 `main`
2. 把更新说明写到 `dist/release-notes-<版本>.md`
3. 运行 `scripts/release.sh`

脚本会依次：跑单元测试并打正式包、核对签名证书和版本号、打标签并发 GitHub Release、把安装包传到蓝奏云。
证书不对、版本号对不上、工作区有没提交的改动时会直接停下，不会发出去。
`scripts/release.sh --dry-run` 只打包和核对，不对外发布。

本机需要准备：

- 密钥库：默认在 `~/.config/airpords/airpords-release.p12`，也可以用 `AIRPORDS_KEYSTORE` 指到别处
- 密钥库密码：macOS 钥匙串条目「AirPords Release Signing」，或环境变量 `AIRPORDS_KEYSTORE_PASSWORD`
- 登录好的 `gh`
- 蓝奏云（可选）：登录信息和文件夹的配置方法写在 `scripts/lanzou-upload.py` 开头；没配时只发 GitHub

只想手动打包的话，设好上面两个环境变量后运行 `./gradlew assembleRelease`，
产物在 `app/build/outputs/apk/release/app-release.apk`。缺少签名配置时构建会失败，不会改用调试证书。

从 v0.5.0 或更早的调试签名版换到正式签名版，需要先卸载旧版再安装。卸载会清除应用的本地设置。

代码结构：

- `aap/` 协议定义、L2CAP 连接、收发
- `ble/` 解析耳机的蓝牙广播
- `notify/` 常驻通知、低电量提醒、连接弹窗、连接唤醒
- `firmware/` `update/` 耳机固件和 App 版本的检查
- `ui/` 界面（Jetpack Compose），设计规范在 `ui/Theme.kt`

## 支持作者

觉得好用的话，欢迎点个 Star ⭐，或者用微信扫下面的赞赏码请作者喝杯咖啡。

<img src="docs/reward.jpg" alt="微信赞赏码" width="320">

### Star 历史

[![Star History Chart](https://api.star-history.com/svg?repos=yinvoke/airpords&type=Date)](https://www.star-history.com/#yinvoke/airpords&Date)

## 开源协议

本项目以 [GPL-3.0](LICENSE) 协议开源，并附加一条署名条款（见 [NOTICE](NOTICE)）：

- 可以自由使用、修改和分发，包括商用
- 基于本项目修改后再发布的，必须同样以 GPL-3.0 公开全部源码
- 分发本项目或修改版时，必须在显著位置（如应用的关于页面、说明文档或发布页）注明「基于 AirPords（https://github.com/yinvoke/airpords）」
