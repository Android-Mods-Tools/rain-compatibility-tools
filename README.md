# Rain Compatibility Tools

日本語 · [English](README.en.md) · [한국어](docs/README.ko.md) · [简体中文](docs/README.zh-CN.md) · [繁體中文](docs/README.zh-TW.md) · [Русский](docs/README.ru.md) · [Português (Brasil)](docs/README.pt-BR.md) · [Bahasa Indonesia](docs/README.id.md) · [Türkçe](docs/README.tr.md) · [Español](docs/README.es.md)

Rain の起動時に起きる不定期なクラッシュを診断する Root アプリです。起動時に Android がリソースを返さなかった場合に一度だけ再試行し、Rain がバックグラウンドで待機している間にメモリを回収します。

## 対応環境

- Android 16（API 36）以降、`arm64-v8a` 専用（Android 17 QPR2 以降にも対応）。メインユーザーでの Root 権限が必要です。SDK の上限は固定していません。
- LSPatch モジュールを内蔵した Rain（`dev.raincord.app`）が対象です。特定のバージョンや APK のハッシュに限定せず、インストール済みの APK から内蔵モジュールと対応するキャッシュを特定し、照合します。

**Vector から Rain への注入は有効にしないでください。** 本アプリは Rain 内蔵の LSPatch を使います。二重注入により、起動時にネイティブクラッシュが繰り返し発生することを実機で確認しています。

## インストールと更新

[GitHub Releases](https://github.com/Android-Mods-Tools/rain-compatibility-tools/releases) または [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager) から署名済み APK をインストール・更新できます。配布物に Rain 本体やそのモジュールは含みません。

1. Rain を一度起動し、内蔵モジュールのキャッシュを生成します。
2. Rain Compatibility Tools を開き、**「リソース不足を補修」** をオンにします。Root 権限を求められたら許可してください。
3. 補修は Rain の次の自然な起動から反映されます。Rain の強制終了や端末の再起動は不要です。

**本アプリの更新後**は、Rain Compatibility Tools を一度開いてください。補修がオンで、適用済みのフックが古い場合は、最新のフックの適用を試みます。失敗した場合は、ダイアログの **「再試行」** をタップするか、アプリを開き直してください。

**アンインストールする前**に、補修をオフにするか、Rain のキャッシュを消去してください。オフにすると、インストール済みの Rain APK から元のモジュールキャッシュを復元します。復元も Rain の次の自然な起動から反映されます。

Rain のキャッシュを消去すると補修も消えます。引き続き使う場合は、Rain を一度起動してから補修を再適用してください。

## クラッシュ保護

Rain の起動時に **2分以内に3回** のクラッシュを検知すると、起動を保護するために本アプリのリソース補修とメモリ回収のフックを自動で一時停止します。`ApplicationExitInfo` により通常のプロセス終了を誤検知しないよう判定します。

- **手動解除** — メイン画面に **「クラッシュ保護により一時停止中」** と表示されたら、**「クラッシュ保護をリセット」** をタップします。解除は Rain の次の自然な起動から反映されます。解除要求だけが保存された場合は、Rain が要求を読み取るまで一時停止の表示が残ります。
- **自動解除** — 本アプリのモジュール更新、Rain 本体の更新、OS のビルド識別子（`Build.FINGERPRINT`）の変更を検知した場合も、一時停止が解除されます。

## 補修とメモリ回収の範囲

- **起動時のリソース補修** — Activity の `Context` を生成中に Android が `Resources` として `null` を返した場合に限り、**同じメソッドを同じ引数で一度だけ**呼び直します。正常な結果の差し替え、例外の成功扱い、システム共通の `Resources` による代用は行いません。
- **バックグラウンドでのメモリ回収** — Rain がバックグラウンドに移ってから8秒後に、表示中の画面やウィンドウがないことを確認します。その場合に限り、GPU キャッシュを縮小し、Scudo が管理するネイティブヒープの未使用領域を OS に返す処理を試みます。通話や通信、スクロール位置などの状態は維持する設計です。

## 診断とプライバシー

**「診断を表示」** で、現在の診断ファイルにある最新の記録を最大30件確認できます。診断記録は Rain の非公開領域 `files/raincompat/` に保存し、現在分と前回分の2ファイル（各約32 KB）でローテーションします。

- 起動段階、リソースの再試行結果、バックグラウンドでのメモリ回収、クラッシュ保護の作動（`crash_guard_blocked`）とリセット（`crash_guard_reset`）を、時刻・PID とともに記録します。
- Android が記録した Rain の過去の終了理由・終了コード・時刻・PID も保存します。
- メッセージ、トークン、画面、音声、スタックトレースの本文は保存しません。

## 対応言語

アプリは全 10 言語に対応しています。Android 13 以降の OS「アプリの言語」設定（`android:localeConfig`）からアプリ単体の表示言語を切り替えられます。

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

## 外観とライセンス画面

- **Material You** — 本アプリは Material 3（DayNight）を採用しています。対応端末では壁紙に合わせて配色を変える Material You（Dynamic Color）が初期設定でオンです。メイン画面で切り替えられ、オフの場合や非対応端末では標準のブルーテーマを使います。
- **「オープンソースライセンス」** — フルスクリーンの一覧でアプリ本体とライブラリを分けて表示し、名前・ライセンス・ID で検索できます。帰属情報がある項目では **「ライセンス本文」** と **「帰属・通知」** を切り替えられます。表示中のテキストをコピーできます。

## Rain への変更内容

本アプリは、Rain が `cache/lspatch/dev.raincord.xposed/` 以下に展開したモジュールキャッシュに小さな Kotlin フックを追加します。適用時に Android フレームワークのフック対象を機能ごとに動的に解決し、結果を端末上に永続保存してペイロードに埋め込みます。

置き換え前に Rain 本体の APK、内蔵モジュール、現在のキャッシュの整合性とキャッシュの所有者を確認し、完成したファイルをアトミックなリネームで入れ替えます。未知の変更があるキャッシュは上書きしません。

インストール済みの Rain APK、ログイン情報、メッセージ、システムサービスは変更しません。常駐サービスや定期ポーリングも追加しません。

## 現在の限界

- 元の不定期クラッシュは毎回再現するわけではなく、長期的な改善率は未確認です。
- 過去に観測した LSPatch / ART のネイティブクラッシュは、Java 側のリソース補修の対象外です。
- Root 権限での適用・復元やフック対象の動的解決を含め、すべての端末・OS 更新・Rain のバージョンでの動作は保証できません。

## リリース APK とビルド設定

- **SDK 設定** — `minSdk 36`、`targetSdk 37`、`compileSdk 37.2`、Android SDK Build Tools `37.0.0`。
- **軽量化** — NDK と CMake の対象 ABI を `arm64-v8a` に限定し、言語リソースは対応 10 言語（`en`, `ja`, `ko`, `zh-rCN`, `zh-rTW`, `ru`, `pt-rBR`, `in`, `tr`, `es`）のみ残します。R8 によるコード縮小とリソース縮小を有効にし、不要なビルド・ライブラリのメタデータを除外しています。
- **JNI** — Rain のプロセスから直接読み込めるように、JNI ライブラリは APK 内に非圧縮で格納します（`useLegacyPackaging = false`）。

## ライセンスと開発資料

本アプリは [MIT License](LICENSE) で配布しています。

[開発者向け文書](docs/development.md) · [検証記録](docs/validation.md) · [ビルド環境](docs/build-environment.md)

## 開発を応援する

このプロジェクトが役に立ったら、[GitHub Sponsors](https://github.com/sponsors/ryuya0124) で開発を応援していただけるとうれしいです。

[![開発を応援する](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
