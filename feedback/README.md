# AirPords 问题反馈

## FormSubmit 免登录反馈

调试包和正式包均可通过 [FormSubmit](https://formsubmit.co/documentation) 转发反馈。手机无需安装邮件应用，开发者无需运行自己的服务器。用户主动点「提交反馈」才会发送。公开的 GitHub Issue 入口不会携带表单内容。

- 在发布者电脑的 `~/.config/airpords/feedback-formsubmit` 中存放收件邮箱激活信里的 32 位随机表单标识，可用 `-PairpordsFormId=表单标识` 覆盖。它只能用于投递，可能被他人提取并滥用。切勿填入归档 API 密钥、邮箱授权码或密码。
- 显式设置的 `airpordsFeedbackUrl` 优先使用自建收件箱。未配置接收地址或表单标识时，调试包连接电脑的本地服务，正式包保留 GitHub 和复制报告。若已配置表单，使用 `./gradlew assembleDebug -PairpordsFormId=` 可单独构建本地联调包。
- 应用使用项目公开主页作为表单来源。每次提交发送一个请求，邮件主题如 `[AirPords][降噪模式] #ABCDEF01`。正文包含问题描述、选填的联系邮箱和勾选的设备信息。无图时使用 AJAX 接口，勾选的诊断日志直接放入正文。
- 有图时使用普通 `multipart/form-data` 表单，把 1 至 3 张 JPEG 与勾选的诊断日志（TXT）附在同一封邮件里。文件字段从 `attachment1` 开始连续编号，最多到 `attachment4`。所有文件名均包含反馈编号，方便归档。关闭网页验证码后服务可能限制投递。提交成功不代表邮件已送达。应用不会自动重发，避免产生重复邮件。
- FormSubmit 会处理反馈内容并保留文字记录 30 天。附件不在其查询归档中。开发者邮箱有独立副本。请遮挡图片中的个人信息，不要在描述中输入密码等敏感内容。
- 真机测试使用单独的 Android 测试包，只有传入 `-e sendExample yes` 才会向已配置的收件人提交模拟报告。额外传入 `-e images yes` 会上传项目自带的三张示例图，不读取用户相册。传入 `-e contact yes` 可加上示例联系邮箱。该测试不覆盖界面操作。验证完整流程时，请从调试包「问题反馈」页面选图、预览、提交，并在收件箱按反馈编号核对正文和附件。日常单元测试不联网提交。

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

下文是可选的本地收件箱测试流程。使用 FormSubmit 时无需执行，也不会写入本地数据库。

## 本地收件箱联调

在仓库根目录执行。需要 Python 3.9 或更高版本及 Pillow（校验上传的 JPEG）。第一个终端保持运行，按 Ctrl+C 停止。

```sh
python3 -m pip install -r feedback/requirements.txt
python3 feedback/inbox.py serve
```

在另一个终端连接测试手机或模拟器。如有多台设备，先用 `adb devices` 查序列号，用 `adb -s 序列号` 指定目标。真机测试请先停掉正式版，避免两个版本争用控制通道。

```sh
./gradlew assembleDebug -PairpordsFormId=
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb reverse tcp:8765 tcp:8765
```

在 AirPords Dev 复现问题后，进「其他 → 问题反馈」。点「预览反馈内容」检查后提交。报告在进入页面时截取，若要包含后续操作，请退出再进入。未连接时读不到耳机型号或固件会标为 `?`，请在描述里补充耳机型号。

```sh
python3 feedback/inbox.py list
python3 feedback/inbox.py show 1234ABCD
adb reverse --remove tcp:8765
```

将示例编号换成应用回执上的 8 位编号。列表显示最近 100 条，时间为 UTC。数据库默认保存在 `~/.local/share/airpords/feedback.sqlite3`，也可以给每条命令传相同的 `--db 路径`。数据保存在本机，未加密，不会自动删除。请限制文件访问，测试可用临时数据库。

## 图片与归档

用户可从系统选择器添加最多 3 张图，点缩略图全屏查看，左右滑动切换，双击或双指缩放。点缩略图右上角的叉号移除。应用会重新编码为 JPEG，最长边 1600 像素，单张最大 1 MiB，不提交原文件名或 EXIF。画面里的个人信息仍可见，请先遮挡。预览按问题描述、联系邮箱、附件图片、设备信息和诊断日志分区，未提供的可选项会隐藏。复制报告文字不包含联系邮箱。图片随报告保存到本机数据库，发信时按选择顺序附上。

邮件主题示例为 `[AirPords][连接识别] #1234ABCD`。优先根据中英文描述分类，描述不明确时参考失败事件。规则可能误判，不能作为故障结论。类别包括连接识别、降噪模式、电量显示、弹窗通知、闪退卡顿、功能建议及其他。

[Outlook 收件箱规则](https://support.microsoft.com/en-us/outlook/mail/manage-email-messages-by-using-rules-in-outlook)可以按「主题包含」将新邮件移动到指定文件夹。用 `[AirPords]` 归集全部反馈，或用 `[AirPords][降噪模式]` 匹配单个分类。若同时设置两种规则，单个分类放在前面。建议同时限制发件人为实际配置的发信地址。规则需要在收件人账户里单独配置。

本地状态独立于 Outlook。新反馈初始为「待处理」，可以标成「跟进中」或「已归档」。归档保留正文和附件，可用同一命令改回「待处理」。导出图片时指定尚不存在的新目录。

```sh
python3 feedback/inbox.py list --group 连接识别 --status 待处理
python3 feedback/inbox.py mark 1234ABCD --status 跟进中
python3 feedback/inbox.py show 1234ABCD --export-images ~/Downloads/AirPords-1234ABCD
python3 feedback/inbox.py mark 1234ABCD --status 已归档
```

## 本地收件箱自动转发到开发者邮箱

用户不需要注册、登录或安装邮件客户端。应用只提交到反馈服务。服务先把报告和邮件任务一起存入 SQLite，随后用维护者配置的发信账号发邮件。GitHub Issue 仍由用户在 GitHub 上登录后提交。

联系邮箱由用户选填。填了就保存在私密报告中，并在转发时写入正文和 `Reply-To`。用户不用提供邮箱密码。发件人始终由服务端的 `AIRPORDS_MAIL_FROM` 指定，默认使用发信账号，收件人固定为开发者。地址未经验证，回复前请核对，避免转发原始日志、图片或其他敏感信息。维护者可在邮件里点「回复」联系用户或通知修复，归档不会自动发信。留空时邮件没有 `Reply-To`，无法通过此途径联系用户。

默认关闭邮件转发。启用时，在运行服务的机器上配置以下环境变量。收件地址和 SMTP 凭据不放进 APK 或仓库。可以把发件人和收件人设为同一个邮箱，也可以分开设置。

| 环境变量 | 内容 |
|---|---|
| `AIRPORDS_MAIL_TO` | 一个固定的开发者收件地址。未设置时读取 `~/.config/airpords/feedback-recipient` 中的单行地址 |
| `AIRPORDS_SMTP_HOST` | 发信服务的 SMTP 主机名 |
| `AIRPORDS_SMTP_PORT` | 465（默认，TLS）或 587（STARTTLS） |
| `AIRPORDS_SMTP_USER` | 发信账号 |
| `AIRPORDS_SMTP_PASSWORD` | 发信服务的专用凭据，由服务运行环境注入 |
| `AIRPORDS_MAIL_FROM` | 可选，发信服务允许的发件地址，默认使用发信账号 |

配置后将启动命令换为 `python3 feedback/inbox.py serve --mail`。这会将之后收到的真实反馈发往指定邮箱。单纯在本机测试时使用不带 `--mail` 的命令。提交方不能指定收件人。

- 邮件主题包含反馈编号，正文是问题描述和可选设备信息，诊断日志以 TXT 附件发送，选中的图片以 JPEG 附件发送。未勾选的内容不会附上。转发后邮箱会保留一份独立副本。
- 用户的回执代表反馈已保存。SMTP 失败后一分钟首次重试，之后间隔翻倍，最长一小时。重启后以同一数据库、收件地址和 `--mail` 恢复。关闭转发期间提交的反馈不会补发。
- 重复提交同一编号和内容只排队一次。邮件服务接受后若进程恰好在删除任务前中断，重试可能产生重复邮件，可按反馈编号识别。
- 邮件转发不提供公网接入。让外部用户直接提交仍需可访问的 HTTPS 接收端。

## 怎样看报告

系统可以通过 [Android 蓝牙音频配置文件](https://developer.android.com/develop/connectivity/bluetooth/profiles) 播放音乐。AirPords 还需要单独建立 AAP 控制通道才能读模式和发送指令。项目验证过小米 14 的一种系统和固件组合，不能凭手机型号或「最新系统」确定另一台设备的 Android 版本和蓝牙行为。

| 现象或事件 | 下一步 |
|---|---|
| 手机能听歌，应用未连接 | 核对系统版本、API 级别、附近设备权限和 `PAIRED_MATCHES`。匹配数量为零时先检查配对记录、耳机名称和服务 UUID。 |
| `LINK_UNKNOWN` 或 `LINK_DOWN` | 前者表示系统查询不可用，后者表示查询结果为断开。只有一副候选时前者会尝试连接。确认用户是否手动重试，找 `MANUAL_RETRY`。 |
| `NO_SOCKET`、`SOCKET_TIMEOUT` 或多次 `SOCKET_FAILED` | 分别检查接口可用性、连接等待和竞争连接。确认是否同时运行了两个版本或其他控制应用。 |
| 模式首次出现慢 | 比较 `ACL_CONNECTED`、`SOCKET_CONNECTED`、`SUBSCRIBE`、首个 `MODE_REPORTED` 的相对时间。拿到设备信息或电量后仍无模式，支持降噪的型号会在首次订阅约 1.5 秒后补订阅一次。 |
| 切换后耳机没反应 | 对照 `MODE_REQUEST`、`MODE_WRITTEN`、`MODE_REPORTED`。写入成功只能证明本机完成写入。3 秒没收到目标模式或写入失败时会出现 `MODE_UNCONFIRMED`。1 为关闭，2 为降噪，3 为通透，4 为自适应。自适应强度另看 `STRENGTH_REQUEST` 和 `STRENGTH_REPORTED`。 |

诊断日志只保留本次进程最近 120 个事件及相对毫秒数，清空调试日志会一起清空。它不读取系统日志或原始蓝牙包。设备信息与日志可分开关闭。用户填写的描述会原样提交（去掉首尾空白），请勿填写敏感信息。

## 接口和上线边界

- GitHub 入口只打开新建 Issue 页面，用户在 GitHub 自行填写并发布。不会将表单内容拼入链接。
- 本地服务仅监听 `127.0.0.1:8765`，只接收 `POST /v1/feedback`。JSON 上限 5 MiB，字段为随机 UUID v4 的 `id`、必填 `description`、可为空字符串的 `device` 和 `logs`，以及可选的 `contact`（单个邮箱地址，最多 254 个字符）和 `images`（按顺序排列的 Base64 JPEG 数组）。首次落库返回 201，同一编号和内容重试返回 200，均通过 `X-Feedback-Id` 回传编号。同一编号内容不同返回 409。没有对外读取接口。
- 本地测试使用调试版的回环地址明文例外。正式版未配置表单标识或接收地址时只提供 GitHub 和复制报告。未来可用 Gradle 属性 `-PairpordsFeedbackUrl=https://主机名或公网IPv4/v1/feedback` 指向兼容接口。应用不跟随重定向。
- 这是本地联调服务。公网部署前要准备 HTTPS、请求限流、访问控制和数据清理策略，验证国内网络可达性。请勿直接将 Python 测试服务暴露在公网。

## 测试

```sh
python3 -B -m unittest discover -s feedback -v
./gradlew testDebugUnitTest assembleDebug lintDebug
```
