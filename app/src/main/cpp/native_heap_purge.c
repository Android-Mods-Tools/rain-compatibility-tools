#include <jni.h>
#include <malloc.h>

/* Bionic Scudo の未使用キャッシュ返却コマンド（古いNDKヘッダ互換のため明示定義） */
#ifndef M_PURGE
#define M_PURGE (-101)
#endif
#ifndef M_PURGE_ALL
#define M_PURGE_ALL (-104)
#endif

/**
 * プロセス内の全スレッドおよびScudoキャッシュに滞留した未使用ネイティブヒープページを
 * OSへ返却する。機能や保持データには影響しない。
 */
JNIEXPORT jboolean JNICALL
Java_dev_ryuya_raincompat_payload_RainNativeHeapPurge_nativePurge(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    if (mallopt(M_PURGE_ALL, 0) == 1) {
        return JNI_TRUE;
    }
    return mallopt(M_PURGE, 0) == 1 ? JNI_TRUE : JNI_FALSE;
}
