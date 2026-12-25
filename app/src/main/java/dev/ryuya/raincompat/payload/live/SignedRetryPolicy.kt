package dev.ryuya.raincompat.payload.live

import dev.ryuya.raincompat.payload.RetryPolicyV1

internal class SignedRetryPolicy : RetryPolicyV1 {
    override val apiVersion = 1

    // 対象プロセス、画面、戻り値の検証は常駐側で完了している。
    override fun shouldRetry(): Boolean = true
}
