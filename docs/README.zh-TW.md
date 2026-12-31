# Rain Compatibility Tools

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · 繁體中文 · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

一款用於診斷 Rain 啟動時不定期當機的 Root 應用程式。當 Android 在啟動階段未回傳資源時，僅會重試一次資源取得，並在 Rain 於背景閒置期間回收記憶體。

## 系統需求

- Android 16（API 36）以上，僅支援 `arm64-v8a`（含 Android 17 QPR2 以上）。需具備主使用者的 Root 權限，未設定固定 SDK 上限。
- 目標為內建 LSPatch 模組的 Rain（`dev.raincord.app`）。不限定特定版本或 APK 雜湊值，會直接從已安裝 APK 辨識並驗證內建模組與對應快取。

**請勿在 Vector 中啟用對 Rain 的注入。** 本應用程式使用 Rain 內建的 LSPatch；實機測試已確認雙重注入會導致啟動時反覆發生原生當機。

## 安裝與更新

可從 [GitHub Releases](https://github.com/Android-Mods-Tools/rain-compatibility-tools/releases) 或 [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager) 安裝與更新簽署 APK。釋出檔案不包含 Rain 本體或其模組。

1. 先開啟一次 Rain，讓它建立內建模組快取。
2. 開啟 Rain Compatibility Tools，開啟 **修補缺失資源**，並在提示時授予 Root 權限。
3. 修補將於 Rain 下一次自然啟動時生效，不需強制停止 Rain 或重啟裝置。

**更新本應用程式後**，請開啟一次 Rain Compatibility Tools。若修補為開啟狀態且已套用的 Hook 為舊版，應用程式會嘗試套用最新 Hook；若失敗，請點選 **重試** 或重新開啟應用程式。

**解除安裝本應用程式前**，請先關閉修補或清除 Rain 快取。關閉修補會從已安裝的 Rain APK 還原原始模組快取，還原同樣於下一次自然啟動時生效。

清除 Rain 快取會一併移除修補 Hook；若要繼續使用，請先啟動一次 Rain 後再重新套用。

## 當機保護

若偵測到 Rain 啟動時在 **2 分鐘內當機 3 次**，應用程式會自動暫停資源修補與記憶體回收 Hook，確保 Rain 得以正常啟動。透過 `ApplicationExitInfo` 檢查可避免將正常程序結束誤判為當機。

- **手動解除** — 當主畫面顯示 **因當機保護而暫停** 時，點選 **重設當機保護**。解除會在 Rain 下一次自然啟動時生效；若僅儲存了重設要求，在 Rain 讀取前暫停狀態會持續顯示。
- **自動解除** — 偵測到本應用程式模組更新、Rain 本體更新或作業系統組建指紋（`Build.FINGERPRINT`）變更時，亦會自動解除暫停。

## 修補與記憶體回收範圍

- **啟動時資源修補** — 僅當建立 Activity 的 `Context` 期間 Android 回傳 `null` 作為 `Resources` 時，**以相同引數重新呼叫同一方法一次**。不會取代正常結果、不將例外視為成功，也不以系統共用 `Resources` 替代。
- **背景記憶體回收** — 在 Rain 轉入背景 8 秒後確認無任何可見畫面或視窗時，才嘗試縮減 GPU 快取並將 Scudo 管理的未使用原生堆積歸還系統。設計上維持通話、連線與捲動位置等狀態。

## 診斷與隱私

點選 **檢視診斷** 可查看目前診斷紀錄中最新 30 筆資料。診斷檔存放於 Rain 的私有目錄 `files/raincompat/`，以目前與前次共 2 個檔案（各約 32 KB）輪替保存。

- 記錄啟動階段、資源重試結果、背景記憶體回收、當機保護啟動（`crash_guard_blocked`）與重設（`crash_guard_reset`），並附帶時間戳與 PID。
- 同時保存 Android 記錄之先前 Rain 程序的結束原因、狀態碼、時間與 PID。
- 不保存訊息、權杖、畫面內容、音訊或堆疊追蹤本文。

## 支援語言

本應用程式支援全部 10 種語言，可透過 Android 13 以上的系統「應用程式語言」設定（`android:localeConfig`）單獨切換顯示語言：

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

## 外觀與授權畫面

- **Material You** — 採用 Material 3（DayNight），支援的裝置上預設開啟隨桌布配色的 Material You（Dynamic Color），可於主畫面切換；關閉或不支援時使用標準藍色主題。
- **開放原始碼授權** — 全螢幕清單將應用程式本體與程式庫分開列出，支援依名稱、授權或 ID 搜尋；附有歸屬聲明的項目可於 **授權本文** 與 **歸屬與聲明** 間切換並複製內容。

## 對 Rain 的變更內容

本應用程式會在 Rain 解壓縮於 `cache/lspatch/dev.raincord.xposed/` 下的模組快取中加入輕量 Kotlin Hook。套用時會依功能動態解析 Android 框架 Hook 目標，將結果永久快取於裝置並嵌入酬載。

替換前會驗證 Rain APK、內建模組與現行快取的完整性及擁有者，並以原子重新命名方式取代，絕不覆寫含未知變更的快取。

不會修改已安裝的 Rain APK、登入資訊、訊息或系統服務，也不會新增常駐服務或定期輪詢。

## 目前限制

- 原本的不定期當機並非每次啟動都會重現，長期改善比例尚未確認。
- 先前觀測到的 LSPatch / ART 原生當機不在 Java 側資源重試的範圍內。
- 包含以 Root 權限套用／還原快取與動態解析 Hook 目標在內，無法保證於所有裝置、系統更新或 Rain 版本皆正常運作。

## 釋出版 APK 與建置設定

- **SDK 設定** — `minSdk 36`、`targetSdk 37`、`compileSdk 37.2`、Android SDK Build Tools `37.0.0`。
- **體積最佳化** — NDK 與 CMake 僅限 `arm64-v8a`，語系資源僅保留支援的 10 種語言（`en`、`ja`、`ko`、`zh-rCN`、`zh-rTW`、`ru`、`pt-rBR`、`in`、`tr`、`es`）；啟用 R8 程式碼與資源縮減並排除無用的建置與程式庫中繼資料。
- **JNI** — 為讓 Rain 程序可直接載入，JNI 程式庫在 APK 內以未壓縮方式存放（`useLegacyPackaging = false`）。

## 授權與開發資料

本應用程式依 [MIT License](../LICENSE) 釋出。

[開發者文件](development.md) · [驗證紀錄](validation.md) · [建置環境](build-environment.md)

## 支持開發

如果這個專案對你有幫助，歡迎透過 [GitHub Sponsors](https://github.com/sponsors/ryuya0124) 支持我的開發工作。

[![支持開發](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
