# ==============================================================================
# rain-compatibility-tools R8 Full Mode 最適化ルール
# ==============================================================================

# 積極的なインライン化・アクセス最適化を有効化
# SignedLogic の LogicLoader は Rain の親 ClassLoader へ先に委譲するため、
# Rain 側の難読化パッケージ（o.* 等）と衝突しない固有パッケージへ集約する
-allowaccessmodification
-repackageclasses 'dev.ryuya.raincompat.o'

# 既存のペイロードの親クラスローダが提供する契約と、署名済み APK から読む新旧の実装。
# 引数と戻り値はプラットフォーム型だけに限定し、実装から親側の補助クラスを参照しない。
-keep interface dev.ryuya.raincompat.payload.ResourceRecoveryV2 { *; }
-keep interface dev.ryuya.raincompat.payload.RetryPolicyV1 { *; }
-keep class dev.ryuya.raincompat.payload.live.SignedResourceRecovery {
    public <init>();
    public int getApiVersion();
    public android.content.res.Resources recover(java.util.concurrent.Callable);
}
-keep class dev.ryuya.raincompat.payload.live.SignedRetryPolicy {
    public <init>();
    public int getApiVersion();
    public boolean shouldRetry();
}

# JNI の名前解決に使う宣言だけを保持する。DexKit は AAR 付属の規則に従う。
-keep class dev.ryuya.raincompat.payload.RainNativeHeapPurge {
    private static native boolean nativePurge();
}

# 旧ブリッジとキット内の未使用の新ブリッジはコンパイル時の参照のみ。
-dontwarn de.robv.android.xposed.**
-dontwarn io.github.libxposed.api.**
