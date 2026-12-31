# Rain Compatibility Tools

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · 简体中文 · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

一款用于诊断 Rain 启动时间歇性崩溃的 Root 应用。当 Android 在启动阶段未能返回资源时，应用会仅重试一次资源获取，并在 Rain 处于后台空闲时回收内存。

## 运行要求

- Android 16（API 36）及以上，仅限 `arm64-v8a`（支持 Android 17 QPR2 及以上）。需要主用户的 Root 权限，未固定 SDK 上限。
- 目标为内置 LSPatch 模块的 Rain（`dev.raincord.app`）。不限定特定版本或 APK 哈希，直接依据已安装 APK 定位并校验内置模块与对应缓存。

**请勿在 Vector 中对 Rain 启用注入。** 本应用复用 Rain 内置的 LSPatch；实机测试已确认双重注入会在启动时反复引发原生崩溃。

## 安装与更新

可通过 [GitHub Releases](https://github.com/Android-Mods-Tools/rain-compatibility-tools/releases) 或 [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager) 安装和更新签名 APK。分发包不包含 Rain 本体或其模块。

1. 先打开一次 Rain，生成内置模块缓存。
2. 打开 Rain Compatibility Tools，开启 **修补资源缺失**，并在提示时授予 Root 权限。
3. 修补会在 Rain 下一次自然启动时生效，无需强行停止 Rain 或重启设备。

**更新本应用后**，请打开一次 Rain Compatibility Tools。若修补处于开启状态且已应用的 Hook 版本较旧，应用会尝试应用最新 Hook；如失败，请点击 **重试** 或重新打开应用。

**卸载本应用前**，请先关闭修补或清除 Rain 的缓存。关闭修补会从已安装的 Rain APK 还原原始模块缓存，还原同样在下一次自然启动时生效。

清除 Rain 缓存会一并移除修补 Hook；如需继续使用，请先启动一次 Rain 再重新启用修补。

## 崩溃保护

当检测到 Rain 启动时在 **2 分钟内发生 3 次崩溃**，应用会自动暂停资源修补与内存回收 Hook，以确保 Rain 能够正常启动。通过 `ApplicationExitInfo` 检查可避免将正常进程退出误判为崩溃。

- **手动解除** — 当主界面显示 **因崩溃保护已暂停** 时，点击 **重置崩溃保护**。解除会在 Rain 下一次自然启动时生效；若仅保存了重置请求，在 Rain 读取该请求前仍会显示暂停状态。
- **自动解除** — 检测到本应用模块更新、Rain 本体更新或系统构建指纹（`Build.FINGERPRINT`）变化时，也会自动解除暂停。

## 修补与内存回收范围

- **启动时资源修补** — 仅当创建 Activity 的 `Context` 期间 Android 将 `Resources` 返回为 `null` 时，**以相同参数将同一方法重新调用一次**。不会替换正常结果、不会将异常当作成功，也不会以系统通用 `Resources` 替代。
- **后台内存回收** — 在 Rain 转入后台 8 秒后确认没有可见界面或窗口时，才尝试缩减 GPU 缓存并将 Scudo 管理的未使用原生堆内存归还系统。设计上保持通话、连接与滚动位置等状态不受影响。

## 诊断与隐私

点击 **查看诊断** 可查看当前诊断文件中最多 30 条最新记录。诊断记录保存在 Rain 私有目录 `files/raincompat/` 下，以当前与上一份共 2 个文件（各约 32 KB）轮转存储。

- 记录启动阶段、资源重试结果、后台内存回收、崩溃保护触发（`crash_guard_blocked`）与重置（`crash_guard_reset`），附带时间戳与 PID。
- 同时记录 Android 上报的既往 Rain 进程退出原因、状态码、时间与 PID。
- 不保存消息、令牌、屏幕内容、音频或堆栈跟踪正文。

## 支持语言

本应用支持全部 10 种语言，并支持在 Android 13 及以上系统的“应用语言”设置（`android:localeConfig`）中单独切换语言：

- 日本語（`ja`）
- English（`en`）
- 한국어（`ko`）
- 简体中文（`zh-CN`）
- 繁體中文（`zh-TW`）
- Русский（`ru`）
- Português (Brasil)（`pt-BR`）
- Bahasa Indonesia（`id`）
- Türkçe（`tr`）
- Español（`es`）

## 外观与许可证页面

- **Material You** — 采用 Material 3（DayNight），在支持的设备上默认开启跟随壁纸配色的 Material You（Dynamic Color），可在主界面切换；关闭或不支持时使用标准蓝色主题。
- **开源许可证** — 全屏列表将应用本体与依赖库分开展示，支持按名称、许可证或 ID 搜索；含归属信息的条目可在 **许可证正文** 与 **归属与声明** 间切换并复制当前文本。

## 对 Rain 的修改内容

本应用向 Rain 解压在 `cache/lspatch/dev.raincord.xposed/` 下的模块缓存追加一个轻量 Kotlin Hook。应用修补时会按功能动态解析 Android 框架的 Hook 目标，将结果持久化缓存于设备并嵌入载荷中。

替换前会校验 Rain APK、内置模块与当前缓存的完整性及缓存所有者，并以原子重命名方式完成替换，绝不覆盖包含未知修改的缓存。

不会修改已安装的 Rain APK、登录信息、消息或系统服务，也不添加常驻服务或定时轮询。

## 当前限制

- 原有的间歇性崩溃并非每次启动都会复现，长期改善率尚未确认。
- 既往观测到的 LSPatch / ART 原生崩溃不在 Java 侧资源重试的处理范围内。
- 包括 Root 权限下的缓存应用/还原与动态 Hook 解析在内，无法保证兼容所有设备、系统更新或 Rain 版本。

## 发布版 APK 与构建配置

- **SDK 配置** — `minSdk 36`、`targetSdk 37`、`compileSdk 37.2`、Android SDK Build Tools `37.0.0`。
- **体积优化** — NDK 与 CMake 仅面向 `arm64-v8a`，语言资源仅保留支持的 10 种语言（`en`、`ja`、`ko`、`zh-rCN`、`zh-rTW`、`ru`、`pt-rBR`、`in`、`tr`、`es`）；启用 R8 代码与资源缩减并剔除无用构建和库元数据。
- **JNI** — 为使 Rain 进程可直接加载，JNI 库在 APK 内采用非压缩存储（`useLegacyPackaging = false`）。

## 许可证与开发资料

本应用基于 [MIT License](../LICENSE) 发布。

[开发者文档](development.md) · [验证记录](validation.md) · [构建环境](build-environment.md)

## 支持开发

如果这个项目对你有帮助，欢迎通过 [GitHub Sponsors](https://github.com/sponsors/ryuya0124) 支持我的开发工作。

[![支持开发](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
