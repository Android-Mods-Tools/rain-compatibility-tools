# Rain Compatibility Tools

[日本語](README.md) · English

A root app for Android 16 and later that diagnoses intermittent Rain startup crashes, provides narrowly scoped recovery for missing activity resources, and trims background memory.

## Supported environment

- Installed Rain (`dev.raincord.app`) builds that include the embedded LSPatch module. Fixed version and APK SHA-256 locks have been removed; the app dynamically derives the extracted cache path from the installed APK and verifies integrity against it.
- Android 16 (API 36) or later and root access in the primary Android profile. There is no fixed SDK upper bound.
- Uses Rain’s existing embedded LSPatch engine. Do not additionally inject Vector into Rain: the two engines caused a reproducible native startup crash during testing.

## Usage

1. Install the APK and grant this app Root access.
2. Turn on **Recover missing resources**.
3. The change takes effect at Rain’s next natural startup. This app does not force-stop Rain or restart the device.
4. After a failure, use **View diagnostics** to inspect the records.

Before uninstalling this helper, turn recovery off or clear Rain’s cache.

Turning the switch off restores the original module cache extracted from the installed Rain APK. Restoration also takes effect on the next natural startup. Clearing Rain’s cache removes this repair; apply it again if needed.

## What changes

This app adds a small Kotlin hook to Rain’s extracted module cache under `cache/lspatch/dev.raincord.xposed/`. When applying, the app resolves Android framework targets per feature, caches the results persistently, and embeds the resolved bindings into the patched payload. Before atomically renaming the replacement into place, it verifies the installed APK, embedded module, current cache integrity, and cache ownership. Unknown cache modifications are not overwritten.

Rain’s installed APK, account data, messages, and system services are unchanged. There is no resident service or periodic polling.

## Recovery, memory trim, and diagnostics

- **Startup resource recovery**: Only when Android returns no Resources while creating an activity Context, retry **the same Android method once with the same arguments**. Healthy results remain untouched; errors are not treated as success and system-wide Resources are never substituted.
- **Background memory trim**: When Rain remains in the background with no visible activities or windows, trims background GPU caches and returns unused Scudo native heap memory to the OS without affecting functionality, connections, or retained state.
- **Diagnostics**: Records stay in Rain’s private `files/raincompat/` directory. They record startup phases, resource retry outcomes, background memory trim events, and Android’s previous exit reason/status/timestamp/PID. They do not record messages, tokens, screens, audio, or stack contents. Two rotating files are limited to approximately 32 KB each.

## Limitations

- The original intermittent failure does not reproduce on every launch. Long-term improvement is not established.
- This Java resource repair does not claim to fix previously observed native LSPatch / ART crashes.
- Root apply/restore and dynamic resolution are not guaranteed to work on every device, OS update, or Rain version.
- Rain APKs and modules are not distributed here. The app generates the cache locally from your installed Rain APK.

## License and development

[MIT License](LICENSE). Component license information is available in the app. See [developer documentation](docs/development.md) and [validation notes](docs/validation.md).

[Build environment / ビルド環境](docs/build-environment.md)
