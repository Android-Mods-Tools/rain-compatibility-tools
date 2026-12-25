package dev.ryuya.raincompat

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * 展開済み LSPatch モジュールキャッシュのみを差し替える。インストール済み Rain APK やアカウントデータは変更しない。
 */
internal class CacheInstaller(context: Context) {
    private val app = context.applicationContext
    private val settings = app.getSharedPreferences("settings", 0)
    private val journal = CacheJournal(settings)

    private fun requireMainProfile() {
        check(isSupportedProfile()) { "Android 16 or newer in the main profile required" }
    }

    fun apply(enabled: Boolean) = updateCache(enabled)

    /** 更新時に中断した置換を先に照合し、必要な場合だけペイロードを更新する。 */
    fun synchronizePayload() = updateCache(null)

    private fun updateCache(requested: Boolean?) = synchronized(operationLock) {
        requireMainProfile()
        val work = Files.createTempDirectory(app.cacheDir.toPath(), "raincompat-").toFile()
        try {
            updateCache(requested, work)
        } finally {
            work.deleteRecursively()
        }
    }

    private fun updateCache(requested: Boolean?, work: File) {
        val info = requireNotNull(app.packageManager.getPackageInfo(TARGET, 0).applicationInfo)
        check(info.uid in 10000..19999) { "Main-profile Rain UID required" }
        val source = File(info.sourceDir)
        val sourceHash = sha256(source)
        val original = File(work, "original-module.apk")
        val entryCrc =
            ZipFile(source).use { apk ->
                val entry = requireNotNull(apk.getEntry(EMBEDDED_MODULE_ENTRY)) {
                    "Embedded Rain LSPatch module not found"
                }
                check(entry.crc >= 0L) { "Embedded Rain module CRC unavailable" }
                apk.getInputStream(entry).use { input ->
                    original.outputStream().use { input.copyTo(it) }
                }
                entry.crc
            }
        val originalSha = sha256(original)
        val cachePath = buildCachePath(entryCrc)
        val ownership = root("stat -c '%u:%g' ${quote(cachePath)}")
        check(
            ownership.matches(Regex("[0-9]+:[0-9]+")) &&
                ownership.substringBefore(':').toInt() == info.uid,
        ) { "Unexpected cache owner; left unchanged" }

        val previous = root("sha256sum ${quote(cachePath)}").substringBefore(' ')
        journal.reconcile(cachePath, originalSha, previous)
        if (requested == null && !needsSync(settings)) return
        val enabled = requested ?: true
        val output = if (enabled) patch(original, work) else original
        val expected = sha256(output)
        val plan = CacheReplacement(
            cachePath, originalSha, previous, expected, enabled, BuildConfig.VERSION_CODE,
        )
        // 同一ディレクトリで置換する。シェルの終了時にも作業ファイルを除去する。
        val staged = quote("$cachePath.raincompat-new-${work.name}")
        journal.replace(plan) {
            root(
                """
                set -eu
                trap "rm -f $staged" EXIT
                cp ${quote(output.path)} $staged
                chown $ownership $staged
                chmod 600 $staged
                restorecon $staged
                test "${'$'}(sha256sum $staged | cut -d ' ' -f 1)" = ${quote(expected)}
                test "${'$'}(sha256sum ${quote(source.path)} | cut -d ' ' -f 1)" = ${quote(sourceHash)}
                test "${'$'}(stat -c '%u:%g' ${quote(cachePath)})" = ${quote(ownership)}
                test "${'$'}(sha256sum ${quote(cachePath)} | cut -d ' ' -f 1)" = ${quote(previous)}
                mv -f $staged ${quote(cachePath)}
                restorecon ${quote(cachePath)}
                sha256sum ${quote(cachePath)}
                """.trimIndent(),
            ).substringAfterLast('\n').substringBefore(' ')
        }
    }

    private fun patch(original: File, work: File): File {
        val output = File(work, "patched-module.apk")
        ZipFile(original).use { input ->
            val existingNames = input.entries().asSequence().map { it.name }.toSet()
            val payloadDexName = nextClassesDexName(existingNames)
            ZipOutputStream(output.outputStream()).use { zip ->
                input
                    .entries()
                    .asSequence()
                    .filterNot {
                        it.name == "assets/xposed_init" || it.name.startsWith("META-INF/")
                    }
                    .forEach { entry ->
                        zip.putNextEntry(ZipEntry(entry.name))
                        if (!entry.isDirectory) input.getInputStream(entry).use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                zip.putNextEntry(ZipEntry("assets/xposed_init"))
                val entry = requireNotNull(input.getEntry("assets/xposed_init"))
                val names =
                    input.getInputStream(entry).bufferedReader().use { it.readText() }.trim()
                val mergedEntries = mergeXposedInitEntries(names)
                zip.write(mergedEntries.toByteArray())
                zip.closeEntry()
                zip.putNextEntry(ZipEntry(payloadDexName))
                copyPayload(zip, app.assets::open)
                zip.closeEntry()
                // Rain 側の Scudo ヒープ返却 JNI ロード用に、自身の APK パスを記録する（実行時に署名検証を行う）。
                zip.putNextEntry(ZipEntry("assets/raincompat_apk"))
                zip.write(app.applicationInfo.sourceDir.toByteArray())
                zip.closeEntry()
                // 機能別 DexKit 解決結果を framework.jar 世代情報付きでペイロードへ埋め込む。
                val dexBindings = RainDexResolvers.buildPayloadProperties(app)
                if (dexBindings.isNotEmpty()) {
                    zip.putNextEntry(ZipEntry("assets/raincompat_dexkit.properties"))
                    zip.write(dexBindings.toByteArray())
                    zip.closeEntry()
                }
            }
        }
        return output
    }

    fun diagnostics(): String = synchronized(operationLock) {
        requireMainProfile()
        root("tail -n 30 /data/user/0/dev.raincord.app/files/raincompat/diagnostics.jsonl")
    }

    enum class GuardReset { CONFIRMED, PENDING }

    /** 世代の保存と DE ファイルの削除は独立した解除経路。削除を確認できるまで停止表示を残す。 */
    fun resetCrashGuard(): GuardReset = synchronized(operationLock) {
        requireMainProfile()
        resetGuard(settings, System.currentTimeMillis()) {
            val path = quote(DE_CRASH_GUARD_PATH)
            root("rm -f $path && test ! -e $path")
        }
    }

    private fun root(command: String): String {
        val cacheDir = app.cacheDir.apply { mkdirs() }
        val resultFile = File.createTempFile("root-result-", ".txt", cacheDir)
        try {
            val process =
                ProcessBuilder("su", "-M", "-c", command)
                    .redirectErrorStream(true)
                    .redirectOutput(resultFile)
                    .start()
            if (!process.waitFor(30, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                throw IllegalStateException("Root command timed out")
            }
            val output = resultFile.readText().trim()
            check(process.exitValue() == 0) { "Root operation failed: ${output.take(300)}" }
            return output
        } finally {
            resultFile.delete()
        }
    }

    private fun sha256(file: File): String =
        file.inputStream().use { input ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(65536)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }

    private fun quote(value: String): String = "'" + value.replace("'", "'\"'\"'") + "'"

    companion object {
        internal val operationLock = Any()

        fun isSupportedProfile(
            sdk: Int = Build.VERSION.SDK_INT,
            uid: Int = android.os.Process.myUid(),
        ): Boolean = sdk >= 36 && uid in 0 until 100_000

        internal fun resetGuard(
            settings: SharedPreferences,
            now: Long,
            deleteAndVerify: () -> Unit,
        ): GuardReset {
            val epochSaved = runCatching {
                settings.commitChecked {
                    val previous = settings.getLong("reset_epoch", 0L)
                    putLong("reset_epoch", maxOf(previous + 1, now))
                }
            }
            try {
                deleteAndVerify()
            } catch (error: Exception) {
                if (epochSaved.isSuccess) return GuardReset.PENDING
                epochSaved.exceptionOrNull()?.let(error::addSuppressed)
                throw error
            }
            settings.commitChecked {
                if (settings.getString("state", null) == "blocked") {
                    putString("state", if (settings.getBoolean("enabled", false)) "waiting" else "disabled")
                }
            }
            return GuardReset.CONFIRMED
        }

        fun needsSync(settings: SharedPreferences): Boolean =
            settings.contains("pending_sha") ||
                (settings.getBoolean("enabled", false) &&
                    settings.getInt("applied_version", 0) != BuildConfig.VERSION_CODE)

        internal fun copyPayload(output: OutputStream, openAsset: (String) -> InputStream) {
            openAsset("classes.dex.gzbin").use { asset ->
                GZIPInputStream(asset).use { dex -> check(dex.copyTo(output) > 0) }
            }
        }

        private const val TARGET = "dev.raincord.app"
        private const val EMBEDDED_MODULE_ENTRY = "assets/lspatch/modules/dev.raincord.xposed.apk"
        private const val CACHE_DIR = "/data/user/0/dev.raincord.app/cache/lspatch/dev.raincord.xposed"
        private const val DE_CRASH_GUARD_PATH =
            "/data/user_de/0/dev.raincord.app/files/raincompat/crash_guard.properties"
        private const val PAYLOAD_ENTRYPOINT = "dev.ryuya.raincompat.payload.RainResourceHook"

        /** 埋め込みモジュール ZIP エントリの CRC から LSPatch キャッシュパスを動的に構築する。 */
        internal fun buildCachePath(crc: Long): String = "$CACHE_DIR/$crc.apk"

        /** 既存の classes*.dex と衝突しない次の DEX エントリ名を決定する。 */
        internal fun nextClassesDexName(existingEntries: Set<String>): String {
            var index = 2
            while ("classes$index.dex" in existingEntries) {
                index++
            }
            return "classes$index.dex"
        }

        /** 既存の xposed_init を保持しつつ、重複しないようペイロードのエントリポイントを追記する。 */
        internal fun mergeXposedInitEntries(rawEntries: String): String {
            val entries =
                rawEntries
                    .lineSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && !it.startsWith("#") }
                    .toMutableList()
            check(entries.isNotEmpty()) { "Empty Rain xposed_init" }
            if (PAYLOAD_ENTRYPOINT !in entries) {
                entries.add(PAYLOAD_ENTRYPOINT)
            }
            return entries.joinToString("\n", postfix = "\n")
        }
    }
}
