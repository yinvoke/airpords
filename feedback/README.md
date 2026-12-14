# AirPords 问题反馈

通过 GitHub 提交的 Issue 会公开。应用只打开新建 Issue 页面，不会带入反馈内容。请勿公开上传日志或个人信息。

使用应用内反馈时，无需登录。你可以选填联系邮箱，分别勾选设备信息和诊断日志，并添加最多 3 张图片。提交前可预览内容。复制反馈文字时不会复制联系邮箱。

## 反馈内容如何处理

- 点「提交反馈」后，邮件转发服务会将反馈发送到开发者邮箱。转发服务保留文字 30 天，不存档附件。开发者邮箱会保留邮件副本。
- 应用会将图片重新编码为 JPEG，去掉原始文件名和 EXIF 信息。图片里的文字和人物仍然可见，请先遮挡个人信息。
- 有图时，所选图片和勾选的日志会随同一封邮件发送。无图时，日志放在邮件正文。请保留反馈编号，方便后续查询。
- 如果看不到上传选项，可以复制反馈文字，私下发给开发者。

## 如何看诊断日志

复现后尽快打开「问题反馈」。进入页面时，应用截取当前进程内最多 120 行记录。时间为相对毫秒数。记录过多时，会优先保留最近一次关键异常及其前后事件，再附上最新记录。`EVENTS_OMITTED` 表示中间省略的条数。离开反馈页再进入可重新截取。

- **诊断日志**包含操作、耳机回报、电量和入耳变化、权限结果、前后台和服务状态。清空日志或重启进程后，先前的事件会丢失。日志不包含蓝牙地址、自定义名称、序列号、原始包或异常文本。
- **设备信息**包含手机和系统版本、应用版本、耳机型号和固件、蓝牙状态、电量来源、相关权限和功能开关。断连后，`Last seen` 表示本次运行中上次识别到的耳机。系统若有上一次异常退出的记录，只附上崩溃、无响应或内存不足等类别，不读取堆栈或定位数据。
- 两项可分别取消勾选。只有主动提交后，开发者才能收到所选内容。

| 现象 | 先看什么 |
|---|---|
| 手机能播放音乐，应用显示未连接 | 对照 `A2DP_STATE` 和 `PAIRED_MATCHES`。前者为 2 仅表示系统有蓝牙音频设备连接，不能确认是哪一副。后者为 0 表示没有匹配到已配对的 AirPods。`MATCH_UUID` 和 `MATCH_NAME` 表示匹配依据。 |
| 连接从哪里发起 | `CONNECT_TAP` 是「立即连接」，`MANUAL_RETRY` 是失败后重试，`PULL_REFRESH` 是下拉刷新。`ACL_CONNECTED` 来自系统广播，`AUTO_RETRY` 是应用自动重连。 |
| 已匹配却没有连接 | `LINK_DOWN` 表示系统返回未连接，`LINK_UNKNOWN` 表示无法读取。`CONNECT_SKIPPED` 表示本次未发起控制连接，`ALREADY_CONNECTED` 表示控制通道已连接。 |
| 控制通道连不上 | `ENCRYPTION_UNKNOWN` 表示加密状态不可读。`SOCKET_SECURE`、`SOCKET_INSECURE`、`SOCKET_CONSTRUCTOR` 后是尝试序号。区分 `NO_SOCKET`、`SOCKET_DENIED`、`SOCKET_TIMEOUT` 和 `SOCKET_IO_ERROR`。 |
| 首次模式识别慢 | 从 `SOCKET_CONNECTED` 看首次回包 `FIRST_PACKET`、握手或订阅重试。`MODE_FIRST_MS` 是连通到首个有效模式的耗时，仍未收到时看 `MODE_WAIT_MS`。 |
| 模式跳动 | 1 关闭，2 降噪，3 通透，4 自适应。`MODE_TAP 3->4 pending=1` 表示界面高亮通透，关闭指令还在等确认，用户又点了自适应。对照耳机回报 `MODE_REPORTED` 和界面高亮 `MODE_SHOWN`，可以判断中间模式是否真的显示过。 |
| 点了模式没变化 | `MODE_TAP_BUSY` 表示重复点击了正在等待确认的模式，`MODE_TAP_SELECTED` 表示点了已选模式。连续切换时以最后一次选择为准。对照 `MODE_REQUEST`、`MODE_WRITTEN` 和 `MODE_REPORTED`。`MODE_MISMATCH` 是回报了其他模式，之后仍可能确认。`MODE_INTERRUPTED` 表示等待期间断连。 |
| 自适应强度没变化 | 对照 `STRENGTH_REQUEST`、`STRENGTH_WRITTEN` 和 `STRENGTH_REPORTED`。摘要中 `strength` 只取耳机回报值。模式或强度的 `UNCONFIRMED` 表示没有收到匹配回报，不能据此判断耳机实际听感。 |
| 连上后没有数据 | `NO_DEVICE_DATA` 表示重试握手后仍未收到设备信息和电量。`PACKET_COUNTS` 只统计未解析和未支持的数据包，正常握手也可能出现，不能单凭数量判断故障。 |
| 电量或佩戴状态异常 | `BATTERY` 的 L、R、C 依次为左耳、右耳和充电盒，+ 表示充电中，? 表示未知。`EAR` 按主副耳排列。设备信息列出各部件使用的 AAP 或 BLE 来源，BLE 广播可能来自附近其他耳机。 |
| 修改设置没反应 | 看同一个设置的 `CONTROL_REQUEST`、`CONTROL_WRITTEN` 和 `CONTROL_CONFIRMED`。`MISMATCH` 表示值不同，`REPLACED` 表示后续操作覆盖，`UNCONFIRMED` 表示 3 秒内未收到匹配回报。均衡器看 `EQ_REQUEST` 与 `EQ_REPORTED`。 |
| 后台断连、没有弹窗 | 对照 `UI_BACKGROUND`、`SERVICE_STARTED`、`SERVICE_BLOCKED` 和 `SERVICE_STOPPED`。`POPUP_DENIED` 表示缺少悬浮窗权限，`POPUP_INACTIVE` 表示锁屏或息屏。`CONNECT_NOTIFIED` 只表示应用调用了通知接口。 |
| 其他操作失败 | `FIND_NO_OUTPUT` 表示找不到蓝牙音频输出。改名看 `RENAME_FAILED` 和 `ALIAS_FAILED`，忽略耳机看 `FORGET_FAILED`，手动检查更新看 `UPDATE_NETWORK`、`UPDATE_HTTP` 和 `UPDATE_RATE_LIMITED`。 |
