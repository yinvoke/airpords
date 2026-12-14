# AirPords 问题反馈

通过 GitHub 提交的 Issue 会公开。应用只打开新建 Issue 页面，不会带入反馈内容。请勿公开上传日志或个人信息。

使用应用内反馈时，无需登录。你可以选填联系邮箱，分别勾选设备信息和诊断日志，并添加最多 3 张图片。提交前可预览内容。复制反馈文字时不会复制联系邮箱。

## 反馈内容如何处理

- 点「提交反馈」后，邮件转发服务会将反馈发送到开发者邮箱。转发服务保留文字 30 天，不存档附件。开发者邮箱会保留邮件副本。
- 应用会将图片重新编码为 JPEG，去掉原始文件名和 EXIF 信息。图片里的文字和人物仍然可见，请先遮挡个人信息。
- 有图时，所选图片和勾选的日志会随同一封邮件发送。无图时，日志放在邮件正文。请保留反馈编号，方便后续查询。
- 如果看不到上传选项，可以复制反馈文字，私下发给开发者。

## 如何看诊断日志

复现后及时打开「问题反馈」。此时应用会截取当前进程内最近 120 条事件，时间为相对毫秒数。离开反馈页再进入可重新截取。清空日志或重启进程会丢失之前的记录。诊断日志不包含蓝牙地址、设备名称、序列号、原始包或异常文本。

| 现象 | 先看什么 |
|---|---|
| 手机能播放音乐，应用显示未连接 | 对照 `A2DP_STATE` 和 `PAIRED_MATCHES`。前者为 2 仅表示系统有蓝牙音频设备连接，不能确认是哪一副。后者为 0 表示没有匹配到已配对的 AirPods。`MATCH_UUID` 和 `MATCH_NAME` 表示匹配依据。 |
| 已匹配却没有连接 | `LINK_DOWN` 表示系统返回未连接，`LINK_UNKNOWN` 表示无法读取。`CONNECT_SKIPPED` 表示本次未发起控制连接。`MANUAL_RETRY` 是用户手动重试。 |
| 控制通道连不上 | `ENCRYPTION_UNKNOWN` 表示加密状态不可读。`SOCKET_SECURE`、`SOCKET_INSECURE`、`SOCKET_CONSTRUCTOR` 后是尝试序号。区分 `NO_SOCKET`、`SOCKET_DENIED`、`SOCKET_TIMEOUT` 和 `SOCKET_IO_ERROR`。 |
| 首次模式识别慢 | 从 `SOCKET_CONNECTED` 看首次回包 `FIRST_PACKET`、握手或订阅重试。`MODE_FIRST_MS` 是连通到首个有效模式的耗时，仍未收到时看 `MODE_WAIT_MS`。 |
| 点了模式没变化 | `MODE_TAP_BUSY` 表示仍在等待上一次确认，`MODE_TAP_SELECTED` 表示点了已选模式。对照 `MODE_REQUEST`、`MODE_WRITTEN` 和 `MODE_REPORTED`。1 关闭，2 降噪，3 通透，4 自适应。`MODE_MISMATCH` 是回报了其他模式，之后仍可能确认。`MODE_INTERRUPTED` 表示等待期间断连。 |
| 自适应强度没变化 | 对照 `STRENGTH_REQUEST`、`STRENGTH_WRITTEN` 和 `STRENGTH_REPORTED`。摘要中 `strength` 只取耳机回报值。模式或强度的 `UNCONFIRMED` 表示没有收到匹配回报，不能据此判断耳机实际听感。 |
