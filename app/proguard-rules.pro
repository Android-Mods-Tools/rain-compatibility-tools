# ==============================================================================
# rain-compatibility-tools R8 Full Mode 最適化ルール
# ==============================================================================

# 積極的なインライン化・アクセス最適化を有効化
# SignedLogic の LogicLoader は Rain の親 ClassLoader へ先に委譲するため、
# Rain 側の難読化パッケージ（o.* 等）と衝突しない固有パッケージへ集約する
-optimizationpasses 5
-allowaccessmodification
-repackageclasses 'dev.ryuya.raincompat.o'

# 埋め込み LSPatch API 93 ペイロード・JNI (libraincompat_heap_purge.so)・
# SignedLogic ホット更新契約 (ResourceRecoveryV2 / RetryPolicyV1 / live.**) を完全保持
-keep class dev.ryuya.raincompat.payload.** { *; }

# SignedLogic が base.apk からロードする live 実装が、親クラスローダ側（assets/classes.dex）の
# Kotlin 関数型・Unit シグネチャとバイナリ互換を保てるよう最小限の型のみ保持
-keep class kotlin.jvm.functions.Function0 { *; }
-keep class kotlin.jvm.functions.Function1 { *; }
-keep class kotlin.Unit { *; }

# AndroidManifest 登録コンポーネント
-keep class dev.ryuya.raincompat.ConfigProvider { *; }
-keep class dev.ryuya.raincompat.DexKitProvider { *; }

# DexKit JNI (libdexkit.so) から参照される native メソッドを保持
-keep class org.luckypray.dexkit.** {
    native <methods>;
}

# compileOnly 依存に対する警告抑止
-dontwarn de.robv.android.xposed.**
-dontwarn org.luckypray.dexkit.**
