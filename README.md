<p align="right">简体中文 · <a href="README.en.md">English</a></p>

<img src="design/readme/logo.svg" alt="AirPords 图标" width="150" align="left" hspace="20">

<img src="design/readme/title.svg" alt="AirPords" height="56"><br>
**在安卓手机上像 iPhone 一样管理 AirPods：看电量、切换噪声控制、调均衡器、改手势**<br>
免费、开源、没有广告，不需要 root<br>
[![Release](https://img.shields.io/github/v/release/yinvoke/airpords?label=release&color=blue)](https://github.com/yinvoke/airpords/releases/latest)
[![GitHub Stars](https://img.shields.io/github/stars/yinvoke/airpords?label=stars&color=e3a008)](https://github.com/yinvoke/airpords)
[![GitHub 和蓝奏云 APK 下载总数](design/readme/downloads.svg)](docs/downloads.md)
[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-blue.svg)](LICENSE)
[![Android 17+](https://img.shields.io/badge/Android-17%2B-3DDC84?logo=android&logoColor=white)](#已测试的设备)

<br clear="left">

| 下载 | 地址 | 说明 |
|---|---|---|
| GitHub | **[⬇️ 下载最新版 APK](https://github.com/yinvoke/airpords/releases/latest)** | 在页面下方的 Assets 里 |
| 蓝奏云 | [国内下载](https://wwbou.lanzouq.com/b00oeeydyf) | 密码 `4z4x`，GitHub 打不开时用 |

> **完整功能需要 Android 17 或更高版本。** 更早的系统打不开 AirPods 的控制通道，App 只显示系统能读到的电量，不能切换降噪模式和修改耳机设置。

<table>
  <tr>
    <td align="center" width="25%"><img src="design/readme/screenshots/main.jpg" alt="主页"><br>主页</td>
    <td align="center" width="25%"><img src="design/readme/screenshots/audio.jpg" alt="音频与路径"><br>音频与路径</td>
    <td align="center" width="25%"><img src="design/readme/screenshots/gestures.jpg" alt="控制与手势"><br>控制与手势</td>
    <td align="center" width="25%"><img src="design/readme/screenshots/popup.jpg" alt="连接弹窗"><br>连接弹窗</td>
  </tr>
</table>

## 功能

- 通知栏显示电量和当前降噪模式
- 低电量提醒
- 降噪模式调整
- 调整均衡器、通话手势等耳机设置
- 查找耳机
- 连接弹窗
- 桌面小组件：三种尺寸的电量小组件，2×1 和 3×1 两种降噪模式小组件，可在桌面直接切换降噪模式，纯色和玻璃两种样式
- 电量优化（实验性）：减少后台耗电，默认开启，遇到问题可在「其他」里关闭
- 设备信息
- 中英文界面，可在「其他 → 语言」选择中文、英文或跟随系统
- 通过 GitHub Issue 或应用内表单反馈问题

### 不支持的功能

- 空间音频、头部追踪
- 耳机固件更新
- 苹果「查找」网络的地图定位

## 安装

1. 用手机浏览器打开 [最新版本页面](https://github.com/yinvoke/airpords/releases/latest)
2. 在页面下方的 **Assets** 里点 `AirPords-x.x.x.apk` 下载
3. 下载完点开安装包；如果系统提示「禁止安装未知来源应用」，按提示允许浏览器安装即可

GitHub 打不开或下载很慢的话，用[蓝奏云](https://wwbou.lanzouq.com/b00oeeydyf)（密码 `4z4x`）：打开后选版本号最大的那个 `AirPords-x.x.x.apk`。两边是同一个安装包。

打开 AirPords 时会自动检查更新。发现新版本后，首页「其他」旁会显示提示。也可以在「其他 → 检查更新」手动检查。

### 首次使用

1. 先在系统的蓝牙设置里配对并连上 AirPods
2. 打开 AirPords，允许「附近的设备」权限
3. 想要连接弹窗和常驻电量的话，到「弹窗与通知」里开启悬浮窗权限和自启动，并且不限制电池用量（小米上叫省电策略）。弹窗或电量仍然不出现时，再打开同一页的「关联启动」
4. 想在桌面上看电量或切换降噪模式的话，到「其他 → 桌面小组件」里点一下想要的小组件即可添加。连接支持多种模式的耳机后，可在同一页为这副耳机的所有 2×2 小组件选择两个切换模式，默认是降噪和通透。耳机允许关闭噪声控制时，组合里还可以选「关闭」。

## 已测试的设备

| 手机 | 系统 | 耳机 | 结果 |
|---|---|---|---|
| 小米 14 | HyperOS 4（Android 17） | AirPods 5（A3441，固件 9B47） | 以上功能可用 |

Android 12 到 16 的手机可以安装，大多只能显示电量，见页面顶部的说明。其他手机和耳机型号还没有测过，欢迎反馈。

## 问题反馈

遇到问题后打开「其他 → 问题反馈」。未连接、尚未授予蓝牙权限或模式切换未获确认时，也可以直接在对应页面点「问题反馈」。

- **[在 GitHub 提交 Issue](https://github.com/yinvoke/airpords/issues/new)**。通常处理更快，还能跟踪进度。请写明手机型号、系统版本、耳机型号、应用版本和复现步骤。内容公开，请勿贴出原始日志、序列号或个人信息。
- **应用内反馈**无需登录。可以选填联系邮箱，方便我们跟进问题或在修复后通知你。复制文字时不包含该邮箱。点击「提交反馈」后，邮件转发服务 会将反馈发至开发者邮箱，文字保留 30 天。可附上最多 3 张图片，分别勾选设备信息和诊断日志，提交前可以预览。有图时，图片和勾选的诊断日志（TXT）随同一封邮件发送。无图时，勾选的日志放在正文。请先遮挡个人信息。

## 常见问题

App 里「其他 → 常见问题」有更完整的说明，这里列几条最常见的：

- **一直显示「未连接」**：先在系统蓝牙里配对并连上耳机，再打开充电盒盖或戴上耳机，回到主页下拉刷新。
- **耳机不会自动连手机**：耳机也在 Mac、iPhone 或 iPad 上用过的话，多半是被附近的 Apple 设备先接走了。在主页点「立即连接」，或在手机蓝牙列表里点一下耳机，可以把它拉回手机。
- **小米手机无法自动连接耳机**：可以尝试关闭小米快连。打开手机的「设置 → 蓝牙 → 高级设置」，关掉「小米快连」。
- **切换降噪模式没反应**：同一时间只能有一个 App 控制耳机。用过手机自带的耳机功能或其他 AirPods App 后，控制权会被它们拿走。在主页点「重试」或下拉刷新，就能切回 AirPords。
- **戴上耳机没有弹窗，或通知栏的电量不见了**：多半是系统没让 AirPords 在后台启动，或者把它清理掉了。按「首次使用」第 3 步设置；把 AirPords 从最近任务里划掉后也想照常显示的话，打开「关联启动」。
- **充电盒电量显示「—」**：充电盒的电量由耳机代报，盒盖打开并且至少有一只耳机在盒里时才有。
- **手机提示有未知的 AirPods 跟着我**：耳机绑定过 Apple 账户后会加入「查找」网络，安卓会把它当成陌生追踪器。先确认提醒对应的是自己的耳机，再决定是否忽略。

## 工作原理

AirPods 和 Apple 设备之间用一套私有协议（AAP）通信，跑在经典蓝牙的 L2CAP 通道（PSM 0x1001）上。AirPords 通过系统的隐藏接口建立这条通道，然后收发协议包。

- 协议字节参考了社区的逆向文档（[LibrePods](https://github.com/kavishdevar/librepods)），代码为独立实现
- 均衡器（opcode `0x63`）和固件构建号的解码（如 `9503472` → `9B47`）是本项目自己对照出来的，见 `aap/AapProtocol.kt`
- 自动联网仅用于查询 Apple 公开固件清单和检查本仓库的 Release。反馈表单只在你点提交后发送，诊断日志不含蓝牙地址、设备名称、序列号和原始数据包，平时只存在手机里，App 重启后仍会保留最近的记录。打开 GitHub 不会携带表单内容。

## 支持作者

觉得好用的话，欢迎点个 Star ⭐，或者用微信扫下面的赞赏码请作者喝杯咖啡。

<img src="app/src/main/res/drawable-nodpi/reward_code.jpg" alt="微信赞赏码" width="320">

### Star 历史

[![Star History Chart](https://api.star-history.com/svg?repos=yinvoke/airpords&type=Date)](https://www.star-history.com/#yinvoke/airpords&Date)

## 开源协议

本项目以 [GPL-3.0](LICENSE) 协议开源，并附加一条署名条款（见 [NOTICE](NOTICE)）：

- 可以自由使用、修改和分发，包括商用
- 基于本项目修改后再发布的，必须同样以 GPL-3.0 公开全部源码
- 分发本项目或修改版时，必须在显著位置（如应用的关于页面、说明文档或发布页）注明「基于 AirPords（https://github.com/yinvoke/airpords）」
