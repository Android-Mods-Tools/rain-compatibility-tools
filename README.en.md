# Rain Compatibility Tools

[日本語](README.md) · English · [한국어](docs/README.ko.md) · [简体中文](docs/README.zh-CN.md) · [繁體中文](docs/README.zh-TW.md) · [Русский](docs/README.ru.md) · [Português (Brasil)](docs/README.pt-BR.md) · [Bahasa Indonesia](docs/README.id.md) · [Türkçe](docs/README.tr.md) · [Español](docs/README.es.md)

Rain Compatibility Tools is a root app for diagnosing intermittent Rain startup crashes. It retries a failed resource lookup once if Android returns no resources at startup and reclaims memory while Rain is idle in the background.

## Requirements

- Android 16 (API 36) or later, `arm64-v8a` only (including Android 17 QPR2+). Root access is required in the primary Android profile. There is no fixed SDK upper bound.
- Rain (`dev.raincord.app`) with an embedded LSPatch module. The app uses the installed APK to identify and verify the embedded module and its corresponding cache without requiring a specific Rain version or APK hash.

**Do not enable Vector injection for Rain.** This app uses Rain's built-in LSPatch. Running both together caused repeatable native crashes at startup during device testing.

## Installation and updates

Install or update the signed APK from [GitHub Releases](https://github.com/Android-Mods-Tools/rain-compatibility-tools/releases) or [Android Mods Manager](https://github.com/Android-Mods-Tools/AndroidModsManager). The APK includes neither Rain nor its module.

1. Open Rain once to let it create the embedded module cache.
2. Open Rain Compatibility Tools and turn on **Recover missing resources**. Grant root access when prompted.
3. Recovery takes effect the next time Rain starts naturally. You do not need to force-stop Rain or reboot the device.

**After updating Rain Compatibility Tools**, open it once. If recovery is on and the installed hooks are from an older version, the app attempts to apply the latest hooks. If this fails, tap **Retry** or reopen the app.

**Before uninstalling Rain Compatibility Tools**, turn recovery off or clear Rain's cache. Turning recovery off restores the original module cache from the installed Rain APK. Restoration also takes effect the next time Rain starts naturally.

Clearing Rain's cache removes the recovery hooks. To keep using them, open Rain once and then reapply recovery.

## Crash protection

If Rain Compatibility Tools detects **three Rain startup crashes within two minutes**, it automatically pauses its resource recovery and memory trim hooks so Rain can start without them. It checks `ApplicationExitInfo` so benign process exits are not mistakenly counted as crashes.

- **Reset crash protection manually** — When the main screen shows **Paused by crash guard**, tap **Reset crash guard**. The reset takes effect the next time Rain starts naturally. If only the reset request was saved, the paused status remains until Rain reads the request.
- **Automatic reset** — The hooks also resume when the app detects an update to its module or to Rain, or a change in the OS build fingerprint (`Build.FINGERPRINT`).

## Scope of recovery and memory trimming

- **Startup resource recovery** — The app retries **the same method once with the same arguments** only when Android returns `null` for `Resources` while creating an activity's `Context`. It leaves valid results untouched, never treats exceptions as successes, and never substitutes system-wide `Resources`.
- **Background memory trimming** — Eight seconds after Rain moves to the background, the app checks for visible activities and windows. It attempts to trim GPU caches and return unused Scudo native heap memory to the OS only if none are visible. This is designed to preserve calls, connections, and state such as scroll position.

## Diagnostics and privacy

**View diagnostics** shows up to the last 30 entries in the current log. Rain's private `files/raincompat/` directory holds two rotating logs, current and previous, of about 32 KB each.

- Events include startup phases, resource retry outcomes, background memory trimming, and crash protection activations (`crash_guard_blocked`) and resets (`crash_guard_reset`). Each entry includes a timestamp and PID.
- The logs also include Android's exit reason, status code, timestamp, and PID for previous Rain processes.
- The logs exclude messages, tokens, screen contents, audio, and stack traces.

## Supported languages

The app supports all 10 languages and integrates with Android 13+ per-app language settings (`android:localeConfig`):

- 日本語 (`ja`)
- English (`en`)
- 한국어 (`ko`)
- 简体中文 (`zh-CN`)
- 繁體中文 (`zh-TW`)
- Русский (`ru`)
- Português (Brasil) (`pt-BR`)
- Bahasa Indonesia (`id`)
- Türkçe (`tr`)
- Español (`es`)

## Appearance and license viewer

- **Material You** — The app uses Material 3 (DayNight). On supported devices, Material You (Dynamic Color) matches the app's colors to your wallpaper by default. You can toggle it on the main screen. The app uses the standard blue theme when the setting is off or the device lacks support.
- **Open-source licenses** — The full-screen list groups this app and its libraries separately. Search by name, license, or ID. For entries with attribution information, switch between **License text** and **Notices**. You can copy the displayed text.

## What changes in Rain

This app adds a small Kotlin hook to Rain's extracted module cache under `cache/lspatch/dev.raincord.xposed/`. When applying recovery, it dynamically resolves Android framework hook targets for each feature, caches the results persistently on the device, and embeds them in the payload.

Before replacing the cache with an atomic rename, the app verifies the integrity of the Rain APK, embedded module, and current cache, and checks cache ownership. It never overwrites unknown cache modifications.

Rain's installed APK, login information, messages, and system services remain unchanged. The app adds no resident service or periodic polling.

## Limitations

- The original intermittent crash does not occur on every launch. The long-term reduction in crash frequency is unknown.
- Previously observed native LSPatch / ART crashes fall outside the scope of this Java resource retry.
- Some devices, OS updates, or Rain versions may be incompatible. Applying or restoring the cache with root access and resolving hook targets dynamically can fail.

## Release APK and build settings

- **SDK settings** — `minSdk 36`, `targetSdk 37`, `compileSdk 37.2`, Android SDK Build Tools `37.0.0`.
- **APK size** — Both the NDK and CMake target only `arm64-v8a`. The APK retains only the 10 supported locales (`en`, `ja`, `ko`, `zh-rCN`, `zh-rTW`, `ru`, `pt-rBR`, `in`, `tr`, `es`). Release builds use R8 to shrink code, enable resource shrinking, and exclude unnecessary build and library metadata.
- **JNI** — The APK stores JNI libraries uncompressed (`useLegacyPackaging = false`) so Rain's process can load them directly.

## License and development

This app is distributed under the [MIT License](LICENSE).

[Developer documentation](docs/development.md) · [Validation notes](docs/validation.md) · [Build environment](docs/build-environment.md)

## Support development

If this project helps you, consider supporting my work on [GitHub Sponsors](https://github.com/sponsors/ryuya0124).

[![Support development](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
