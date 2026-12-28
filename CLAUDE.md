# AirPords

- 改了界面或文案后要在真机上验证：按 [docs/debug-testing.md](docs/debug-testing.md) 的流程装调试包、切换中英文、逐页截图检查。
- 界面文案不要写死在 Kotlin 里：英文放 `app/src/main/res/values/strings.xml`，中文放 `values-zh/strings.xml`，两边同时加。调试日志（`log(...)`）保持中文。

## 分支

- 新建的分支都以 `feature/` 开头，命名为 `feature/<英文短名>`，从 `develop` 开。不用 `claude/` 前缀。
- `develop` 是长期保留的测试分支。需求做完、测试通过并提交后合进来，再删掉它的 `feature/` 分支。给维护者日常体验的调试包从 `develop` 打。
- Debug 版本号统一为 `<版本号>-<Git 短提交 ID>`，由 Gradle 自动读取当前 HEAD。给维护者安装前先合入 `develop` 并重新打包，安装后核对手机上的版本后缀与 `git rev-parse --short=7 HEAD` 一致。正式版只用版本号。
- 维护者体验一两天、确认没问题后，把 `develop` 合进 `main`。`main` 只放确认可以发布的内容，发版在 `main` 上进行。

## 文件存放与提交

- `docs/` 只提交公开的 Markdown 文档。发布笔记、配置说明等内部资料放 `docs/private/`，只留本机。
- `design/readme/` 存放中英文 README 共用的图标、标题和下载徽章。正式截图放 `screenshots/`，英文版放其下的 `en/`。已有相同的应用资源直接引用，例如赞赏码。移动文件时同步检查两份 README、生成脚本和 Android 测试资源路径。
- 图标源文件是 `design/icons/make_icons.py`。运行 `python3 design/icons/make_icons.py` 只在 `design/build/` 生成本地 SVG 和预览。加 `android` 才更新需要提交的应用矢量图和 README 图标。界面规范以 `Theme.kt` 为准。
- 用 `python3 -B scripts/downloads.py --write` 更新下载统计，成对提交 `docs/downloads.md` 和 `design/readme/downloads.svg`。
- 草稿、备选方案、临时导出放 `design/build/`，调试截图放系统临时目录。宣传素材放 `promo/`，发布产物放 `dist/`，均不提交。
- `docs/` 和 `design/` 默认忽略新增文件。确需公开时，在 `.gitignore` 放行具体路径，按文件执行 `git add`。提交前用 `git status --short` 和 `git diff --cached --stat` 核对清单，避免整仓暂存或强制添加。
- 发版前用 `git diff --name-status <上一个发布标签> HEAD` 逐项核对待发布文件，尤其是新增目录、二进制文件和本地工具。再检查 `git ls-files -ci --exclude-standard`，排查已被跟踪的忽略项。删除文件前核对文档、代码、构建和发布脚本的引用，删除后从干净副本验证测试和打包。
