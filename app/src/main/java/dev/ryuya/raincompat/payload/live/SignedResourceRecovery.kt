package dev.ryuya.raincompat.payload.live

import android.content.res.Resources
import dev.ryuya.raincompat.payload.ResourceRecoveryV2
import java.util.concurrent.Callable

internal class SignedResourceRecovery : ResourceRecoveryV2 {
    override val apiVersion = 2

    // 対象画面と空の結果は常駐フックで検証済み。再試行の回数も常駐側で制限する。
    override fun recover(retry: Callable<Resources?>): Resources? =
        retry.call()
}
