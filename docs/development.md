# Development

## Build

Use JDK 17+, Android SDK 37.2, Build Tools 37.0.0, and the included Gradle wrapper. All Android implementation is Kotlin.

```sh
./gradlew :app:testDebugUnitTest :app:assembleRelease :app:lintRelease
```

For a signed APK, set `ONEUI_SIGNING_PROPERTIES` to a private UTF-8 Java properties file containing `storeFile`, `storePassword`, `keyAlias`, and `keyPassword`. Never commit the file or key. Use `python3 tools/package_release.py` after committing the release sources.

`payloadJar` combines the unshrunk release classes in `dev.ryuya.raincompat.payload` with the process, crash policy, cancellation and method descriptor classes from `xposed-runtime-kit:0.2.2`. Both variants use the same payload.

`dexPayload` writes `app/build/payload/dex/classes.dex` and packages its gzip stream as `assets/classes.dex.gzbin`. The `.gzbin` suffix prevents automatic extraction by AAPT2, and `noCompress` keeps the APK from compressing the stream a second time. The release check requires exactly one stored payload, rejects legacy assets, and compares the decompressed bytes with the D8 output. Run `python3 -m unittest discover -s tools -p 'test_*.py'` to exercise the check on synthetic archives.

Rain supplies its existing LSPatch bridge and Kotlin runtime. The payload compiles against legacy Xposed API 82 and uses only kit APIs that work without libxposed or native DexKit. The helper APK contains no Vector module metadata or Xposed implementation. No second ART hook engine is loaded.

## Checks and architecture

`CacheCoordinator` serializes operations across activity recreation. `CacheInstaller` checks the primary profile, the cache owner and the current Rain APK. Only the original cache or a previously installed hash is eligible for replacement. Before renaming, the installer commits the path, original hash, previous hash, intended hash, mode and version. It promotes that record only after the installed hash matches. If interrupted, it checks the pending record against the same path and original module on the next operation. Unknown cache contents stop the operation. The installer streams the decompressed DEX into the next free `classesN.dex` entry and retains existing entrypoints. The generated cache has no APK signatures and is only for internal loading.

`RainResourceHook` checks Rain’s process, package and SDK level before resolving the framework method signatures. When the bridge exposes `XposedBridge.deoptimizeMethod(Member)`, the hook requests deoptimization for concrete methods and constructors in `ContextImpl`, `ResourcesManager` and `ActivityThread`. Hook registration continues if deoptimization is unavailable or fails. A registration failure rolls back partial hooks. Only a missing resource result during activity context creation triggers a single retry of the original method. Exceptions from the original invocation go through `MethodHookParam.setThrowable`. The host never receives exceptions from the repair logic itself.

The guard stores attempts in device-protected storage. It recalculates provisional strikes using the previous exit timestamp and shares one exit-history query with diagnostics. After user unlock, a serial worker writes bounded events in credential-protected storage. The same worker persists the healthy mark and handles native heap trimming. The main thread checks visible windows with `WindowInspector` before scheduling native work and again after loading the library. The helper reads the private log only on explicit user action through Root.

Applying or restoring the embedded loader updates the next startup’s cache. It does not start or stop Rain. Once this payload has loaded, the existing hook callbacks can obtain a new resource recovery implementation from the companion APK while Rain keeps running. The loader checks the companion’s installed signing certificate and version before replacing the implementation. Activity scoping, the one-attempt limit, and native exceptions remain enforced by the resident hook. The companion must be visible to Rain through Android package discovery. Changes to the legacy hook adapter itself take effect on the next normal Rain startup.

## Privacy and release

Keep device logs, third-party APKs/decompilation, keys, passwords, and generated patched caches outside Git and releases. `third_party/components.tsv` is checked against resolved dependencies and license texts are bundled. Release packaging verifies the signer, target SDK, non-debuggable variant, DEX payload equality and checksums. Japanese and English READMEs must remain in sync.

[Build environment / ビルド環境](build-environment.md)
