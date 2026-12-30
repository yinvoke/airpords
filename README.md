<div align="center">

<img src="design/readme/logo.svg" width="112" height="112" alt="AirPords 图标"><br>

<img src="design/readme/title.svg" height="56" alt="AirPords">

**在安卓手机上像 iPhone 一样管理 AirPods**

免费、开源、没有广告，不需要 root

简体中文 · [English](README.en.md)

[![Release](https://img.shields.io/github/v/release/yinvoke/airpords?label=release&color=blue)](https://github.com/yinvoke/airpords/releases/latest)
[![GitHub 和蓝奏云 APK 下载总数](design/readme/downloads.svg)](docs/downloads.md)
[![GitHub Stars](https://img.shields.io/github/stars/yinvoke/airpords?label=stars&color=e3a008)](https://github.com/yinvoke/airpords)
[![Android 17+](https://img.shields.io/badge/Android-17%2B-3DDC84?logo=android&logoColor=white)](#下载)
[![License: GPL-3.0](https://img.shields.io/badge/License-GPL--3.0-blue.svg)](LICENSE)

[功能](#功能) · [下载](#下载) · [首次使用](#首次使用) · [常见问题](#常见问题) · [反馈](#问题反馈)

</div>

<table>
  <tr>
    <td align="center" width="25%"><img src="design/readme/screenshots/main.jpg" alt="主页显示左右耳电量、预计可用时间和四种降噪模式"><br>主页</td>
    <td align="center" width="25%"><img src="design/readme/screenshots/find.jpg" alt="查找：让耳机或充电盒响铃，查看上次使用的位置"><br>查找</td>
    <td align="center" width="25%"><img src="design/readme/screenshots/head.jpg" alt="头部姿势：跟着图里的人像学点头和摇头"><br>头部姿势</td>
    <td align="center" width="25%"><img src="design/readme/screenshots/popup.jpg" alt="连接弹窗：耳机连上手机时在屏幕顶部显示电量"><br>连接弹窗</td>
  </tr>
  <tr>
    <td align="center" width="25%"><img src="design/readme/screenshots/battery.jpg" alt="对比不同降噪模式下左右耳的剩余可用时间"><br>预计可用</td>
    <td align="center" width="25%"><img src="design/readme/screenshots/usage.jpg" alt="近 7 天的佩戴时长、平均音量和使用小结"><br>使用分析</td>
    <td align="center" width="25%"><img src="design/readme/screenshots/posture.jpg" alt="近 30 天低头、向左和向右歪头的时长占比及校准入口"><br>姿态监测</td>
    <td align="center" width="25%"><img src="design/readme/screenshots/home_custom.jpg" alt="选择主页布局，拖动排序或隐藏功能入口"><br>自定义主页</td>
  </tr>
</table>

> [!IMPORTANT]
> **完整功能需要 Android 17 或更高版本。** Android 12 到 16 可使用兼容模式，主要提供电量显示，无法切换降噪模式或修改耳机设置。

## 功能

<table>
  <tr>
    <td width="50%" valign="top"><b>电量与预估</b><br>左耳、右耳和充电盒分开显示，在通知栏和桌面上也能看；按实际耗电估算剩余可用时长，降到 10% 和 5% 时提醒充电。</td>
    <td width="50%" valign="top"><b>降噪模式</b><br>关闭、通透、自适应、降噪，点一下就切换。自适应的强度可以拖动调节。</td>
  </tr>
  <tr>
    <td width="50%" valign="top"><b>查找</b><br>让耳机响铃。部分型号的充电盒合盖也能响，走动时可查看信号强弱。开启位置记录后，还能在地图上查看上次使用的地点。</td>
    <td width="50%" valign="top"><b>头部姿势</b><br>运营商来电时，点头接听，摇头拒接。在「控制与手势 → 头部姿势」里跟着动画练习，再打开「来电时使用」。</td>
  </tr>
  <tr>
    <td width="50%" valign="top"><b>听歌和聊天</b><br>摘下耳机自动暂停，戴回继续播放。开口说话时音量渐渐降低，说完渐渐恢复。睡着后也能自动暂停。</td>
    <td width="50%" valign="top"><b>耳机设置</b><br>均衡器、麦克风、个性化音量、按住耳柄切换哪些模式，以及通话时怎么静音和挂断。</td>
  </tr>
  <tr>
    <td width="50%" valign="top"><b>桌面小组件</b><br>电量有 2×1、2×2、4×2 三种尺寸，降噪模式有 2×1 和 3×1 两种，可以在桌面上直接切换。样式分纯色和玻璃。</td>
    <td width="50%" valign="top"><b>连接弹窗</b><br>耳机一连上手机，屏幕顶部就弹出名称和电量。</td>
  </tr>
  <tr>
    <td width="50%" valign="top"><b>使用分析</b><br>查看今天、近 7 天或 30 天的佩戴时长与系统音量。点按或拖动图表查看明细，切到「30 天」还可以和前 30 天对比。</td>
    <td width="50%" valign="top"><b>电池健康</b><br>根据日常耗电估算各模式的满电续航。想隐藏主页的「预计可用」，可在这里关闭「电量预估」。</td>
  </tr>
  <tr>
    <td width="50%" valign="top"><b>姿态监测</b><br>在「使用分析」里开启并校准后，可查看低头和左右歪头的时长占比。持续低头或歪头约 10 分钟时，手机会提醒你调整姿势。</td>
    <td width="50%" valign="top"><b>自定义与外观</b><br>在「其他 → 自定义主页」选择三种布局，拖动排序或隐藏入口。支持中英文，外观可选浅色、深色或跟随系统。</td>
  </tr>
  <tr>
    <td width="50%" valign="top"><b>耳机信息</b><br>连接后点主页顶部的耳机名称，查看型号、序列号和固件版本，也可以给耳机改名。</td>
    <td width="50%" valign="top"><b>电量优化（实验性）</b><br>优化通信策略减少后台耗电，默认开启。遇到问题可以在「其他」里关闭。</td>
  </tr>
</table>

不同型号的 AirPods 支持的设置不一样，App 只显示你的耳机支持的那些。

**不支持**：空间音频（包括头部追踪）、耳机固件更新、苹果「查找」网络的地图定位。

<details>
<summary>更多截图</summary>
<br>
<table>
  <tr>
    <td align="center"><img src="design/readme/screenshots/audio.jpg" width="210" alt="音频与路径：个性化音量、对话感知、均衡器和麦克风"><br>音频与路径</td>
    <td align="center"><img src="design/readme/screenshots/gestures.jpg" width="210" alt="控制与手势：按住耳柄切换的模式和通话控制"><br>控制与手势</td>
  </tr>
</table>
</details>

## 下载

| 渠道 | 地址 | 说明 |
|---|---|---|
| GitHub | **[下载最新版 APK](https://github.com/yinvoke/airpords/releases/latest)** | 在页面下方的 Assets 里点 `AirPords-x.x.x.apk` |
| 蓝奏云 | [国内下载](https://wwbou.lanzouq.com/b00oeeydyf) | 密码 `4z4x`，选版本号最大的那个 |

两边是同一个安装包。用手机下载后点开就能安装，如果系统提示「禁止安装未知来源应用」，按提示允许浏览器安装。

以后打开 AirPords 会自动检查更新，有新版本时首页「其他」旁会显示提示。

## 首次使用

1. 在系统的蓝牙设置里配对并连上 AirPods。
2. 打开 AirPords，允许「附近的设备」权限。
3. 想要连接弹窗和常驻电量，就到「弹窗与通知」里开启悬浮窗权限和自启动，并且不限制电池用量（小米上叫省电策略）。弹窗或电量仍然不出现时，再打开同一页的「关联启动」。
4. 想在桌面上看电量或切换降噪模式，就到首页的「桌面小组件」里点一下想要的小组件。

主页上隐藏的入口会移到「其他」。截图中的主页使用了自定义布局，电量和使用记录为示例数据。

## 常见问题

App 里「其他 → 常见问题」有更完整的说明。

<details>
<summary><b>一直显示「未连接」</b></summary>

先在系统蓝牙里配对并连上耳机，再打开充电盒盖或戴上耳机，回到主页下拉刷新。

</details>

<details>
<summary><b>耳机不会自动连手机</b></summary>

耳机也在 Mac、iPhone 或 iPad 上用过的话，多半是被附近的 Apple 设备先接走了。在主页点「立即连接」，或在手机蓝牙列表里点一下耳机，可以把它拉回手机。

小米手机还可以试试关闭小米快连：打开手机的「设置 → 蓝牙 → 高级设置」，关掉「小米快连」。

</details>

<details>
<summary><b>切换降噪模式没反应</b></summary>

同一时间只能有一个 App 控制耳机。用过手机自带的耳机功能或其他 AirPods App 后，控制权会被它们拿走。在主页点「重试」或下拉刷新，就能切回 AirPords。

</details>

<details>
<summary><b>戴上耳机没有弹窗，或通知栏的电量不见了</b></summary>

多半是系统没让 AirPords 在后台启动，或者把它清理掉了。按[首次使用](#首次使用)第 3 步设置。把 AirPords 从最近任务里划掉后也想照常显示的话，打开「关联启动」。

</details>

<details>
<summary><b>充电盒电量显示「—」</b></summary>

充电盒的电量由耳机代报，盒盖打开并且至少有一只耳机在盒里时才有。

</details>

<details>
<summary><b>为什么刚戴上耳机看不到预计可用时间？</b></summary>

首次使用时，AirPords 需要先了解每只耳机的耗电速度。通常电量下降约 6% 后就能看到初步估算。点主页的「预计可用」可对比各模式的剩余时间。

</details>

<details>
<summary><b>怎么开启姿态监测？</b></summary>

连接并戴好支持的耳机，打开「使用分析 → 姿态监测」，跟着引导依次平视、低头、向左歪头。校准后每分钟检测约 6 秒。要收到提醒，还需允许 AirPords 发送通知。

</details>

<details>
<summary><b>点头、摇头接不了微信电话</b></summary>

头部姿势只对运营商电话有效。微信这类 App 自己的通话，系统不让别的 App 接听或拒接。

</details>

<details>
<summary><b>手机提示有未知的 AirPods 跟着我</b></summary>

耳机绑定过 Apple 账户后会加入「查找」网络，安卓会把它当成陌生追踪器。先确认提醒对应的是自己的耳机，再决定是否忽略。

</details>

## 问题反馈

- **[在 GitHub 提交 Issue](https://github.com/yinvoke/airpords/issues/new)**：通常处理更快，还能跟踪进度。请写明手机型号、系统版本、耳机型号、应用版本和复现步骤。内容是公开的，请勿贴出原始日志、序列号或个人信息。
- **应用内反馈**：打开「其他 → 问题反馈」，不用登录。可以附上最多 3 张图片，自己选择要不要带设备信息和诊断日志，提交前能预览。留下邮箱的话，修复后可以通知你。

## 隐私

- **联网**：App 只会自动查询 Apple 公开的固件清单和本仓库的新版本。没有广告，也不会上传任何使用统计数据。
- **使用分析**：记录佩戴时长、音量和主动开启监测后的姿态统计。播放内容和原始动作数据不会保存。记录仅保存在手机本地，超过 90 天会自动清理。不需要时可在「使用分析」页关闭并清除历史记录。
- **位置**默认不记录。在「查找」中开启「记住上次使用的位置」需允许后台定位。耳机连接或断开时，App 会尝试更新手机的位置，本机只保留最近一次成功定位的结果。关闭开关会删除记录。地名由系统服务查询，点开地图时会把坐标交给所选地图应用。
- **电话权限**用于识别运营商来电和接听、拒接电话。开启「来电时使用」时才会申请。
- **诊断日志**：平时只存在手机里，不含蓝牙地址、设备名称、序列号和原始数据包，只有你提交反馈并勾选时才会发送。
- **应用内反馈**：点「提交反馈」后，由邮件转发服务发到开发者邮箱，文字保留 30 天。

## 工作原理

AirPods 和 Apple 设备之间用一套私有协议（AAP）通信，跑在经典蓝牙的 L2CAP 通道（PSM 0x1001）上。AirPords 通过系统的隐藏接口建立这条通道，然后收发协议包。

- 协议字节参考了社区的逆向文档（[LibrePods](https://github.com/kavishdevar/librepods)），代码为独立实现。
- 均衡器（opcode `0x63`）和固件构建号的解码（如 `9503472` → `9B47`）是本项目自己对照出来的，见 [`AapProtocol.kt`](app/src/main/java/com/yin/podsdroid/aap/AapProtocol.kt)。

### 从源码构建

需要 JDK 17 和 Android SDK 36。

```bash
./gradlew :app:assembleDebug
```

安装包在 `app/build/outputs/apk/debug/` 里。调试包可以和正式版同时安装，测试方法见[调试包真机测试流程](docs/debug-testing.md)。

## 支持作者

觉得好用的话，欢迎点个 Star，或者用微信 / 支付宝扫下面的赞赏码请作者喝杯咖啡。

<table>
  <tr>
    <td align="center"><img src="app/src/main/res/drawable-nodpi/reward_code.jpg" alt="微信赞赏码" width="240"><br>微信</td>
    <td align="center"><img src="app/src/main/res/drawable-nodpi/reward_code_alipay.jpg" alt="支付宝收款码" width="240"><br>支付宝</td>
  </tr>
</table>

<a href="https://www.star-history.com/#yinvoke/airpords&Date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=yinvoke/airpords&type=Date&theme=dark">
    <img src="https://api.star-history.com/svg?repos=yinvoke/airpords&type=Date" alt="AirPords 的 Star 数量变化">
  </picture>
</a>

## 开源协议

本项目以 [GPL-3.0](LICENSE) 协议开源，并附加一条署名条款（见 [NOTICE](NOTICE)）：

- 可以自由使用、修改和分发，包括商用。
- 基于本项目修改后再发布的，必须同样以 GPL-3.0 公开全部源码。
- 分发本项目或修改版时，必须在显著位置（如应用的关于页面、说明文档或发布页）注明「基于 AirPords（https://github.com/yinvoke/airpords）」。
