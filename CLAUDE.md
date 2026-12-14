# AirPords

- 改了界面或文案后要在真机上验证：按 [docs/debug-testing.md](docs/debug-testing.md) 的流程装调试包、切换中英文、逐页截图检查。
- 界面文案不要写死在 Kotlin 里：英文放 `app/src/main/res/values/strings.xml`，中文放 `values-zh/strings.xml`，两边同时加。调试日志（`log(...)`）保持中文。
