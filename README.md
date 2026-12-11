# AirPords

在安卓手机上像 iPhone 一样管理 AirPods：看电量、切换噪声控制模式、调均衡器、改手势设置。

免费、开源、没有广告，不需要 root。

**[⬇️ 下载最新版 APK](https://github.com/yinvoke/airpords/releases/latest)**

> **需要 Android 17 或更高版本。** 更早的系统不允许普通 App 连接 AirPods 的控制通道，App 能打开，但会一直连不上。

<table>
  <tr>
    <td align="center"><img src="docs/screenshots/main.jpg" alt="主页" width="300"><br>主页：电量、噪声控制</td>
    <td align="center"><img src="docs/screenshots/audio.jpg" alt="音频与路径" width="300"><br>音频与路径</td>
  </tr>
  <tr>
    <td align="center"><img src="docs/screenshots/gestures.jpg" alt="控制与手势" width="300"><br>控制与手势</td>
    <td align="center"><img src="docs/screenshots/popup.jpg" alt="连接弹窗" width="300"><br>连接弹窗，以及「弹窗与通知」设置</td>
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

以后有新版本，App 里「其他 → 检查更新」会提示。

第一次打开：

1. 先在系统的蓝牙设置里配对并连上 AirPods
2. 打开 AirPords，允许「附近的设备」权限
3. 想要连接弹窗和常驻电量的话，到「弹窗与通知」里开启悬浮窗权限和自启动，并且不限制电池用量（小米上叫省电策略）

## 已测试的设备

| 手机 | 系统 | 耳机 | 结果 |
|---|---|---|---|
| 小米 14 | HyperOS 4（Android 17） | AirPods 5（A3441，固件 9B47） | 以上功能可用 |

其他手机和耳机型号还没有测过，欢迎在 Issues 里反馈。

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
- 联网只有两处：向 Apple 的公开固件清单查询最新固件（请求里只带型号），以及检查本仓库的 Release。不上传任何个人信息

## 从源码构建

需要 JDK 17 和 Android SDK。

普通开发不需要发布密钥：

```bash
./gradlew testDebugUnitTest assembleDebug
```

这样打出来的是测试包：名字叫 AirPords Alpha，包名 `com.yin.podsdroid.alpha`，版本号带 `-alpha`。
它和正式版互不覆盖，可以同时装在一台手机上；两个同时开着会抢耳机的控制通道，测试时先把正式版停掉。

正式发布使用独立的 PKCS#12 密钥库（别名 `airpords`）。在本地安全地设置
`AIRPORDS_KEYSTORE`（文件绝对路径）和 `AIRPORDS_KEYSTORE_PASSWORD`，再运行
`./gradlew assembleRelease`。缺少签名配置时发布构建会失败，不会改用调试证书。
不要把密钥库或密码提交到 Git。维护者发布前请用 `apksigner verify --print-certs`
核对 APK 签名，并确认后续版本使用同一证书。

产物在 `app/build/outputs/apk/release/app-release.apk`。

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

## 开源协议

本项目以 [GPL-3.0](LICENSE) 协议开源，并附加一条署名条款（见 [NOTICE](NOTICE)）：

- 可以自由使用、修改和分发，包括商用
- 基于本项目修改后再发布的，必须同样以 GPL-3.0 公开全部源码
- 分发本项目或修改版时，必须在显著位置（如应用的关于页面、说明文档或发布页）注明「基于 AirPords（https://github.com/yinvoke/airpords）」
