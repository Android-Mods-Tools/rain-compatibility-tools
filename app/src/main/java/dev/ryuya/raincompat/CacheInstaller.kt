package dev.ryuya.raincompat

import android.content.Context
import android.os.Build
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * 展開済み LSPatch モジュールキャッシュのみを差し替える。インストール済み Rain APK やアカウントデータは変更しない。
 */
internal class CacheInstaller(private val context: Context) {
    private val settings = context.getSharedPreferences("settings", 0)

    fun apply(enabled: Boolean) {
        check(Build.VERSION.SDK_INT >= 36 && android.os.Process.myUid() < 100000) {
            "Android 16 or newer in the main profile required"
        }
        val info = context.packageManager.getPackageInfo(TARGET, 0)
        val source = File(requireNotNull(info.applicationInfo).sourceDir)
        val sourceHash = sha256(source)
        val work = File(context.filesDir, "payload").apply { mkdirs() }
        val original = File(work, "original-module.apk")
        val entryCrc =
            ZipFile(source).use { apk ->
                val entry =
                    requireNotNull(apk.getEntry(EMBEDDED_MODULE_ENTRY)) {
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
        val targetUid = requireNotNull(info.applicationInfo).uid
        check(targetUid in 10000..19999) { "Main-profile Rain UID required" }
        val ownership = root("stat -c '%u:%g' ${quote(cachePath)}")
        check(
            ownership.matches(Regex("[0-9]+:[0-9]+")) &&
                ownership.substringBefore(':').toInt() == targetUid,
        ) {
            "Unexpected cache owner; left unchanged"
        }
        val previous = root("sha256sum ${quote(cachePath)}").substringBefore(' ')
        val ownPrevious = settings.getString("installed_sha", null)
        check(previous == originalSha || previous == ownPrevious) {
            "Unknown cache contents; left unchanged"
        }
        val output = if (enabled) patch(original, work) else original
        val expected = sha256(output)
        // Rain を再起動せずに展開済みモジュールを原子的に置換する。
        // LSPatch は既存 DEX をメモリへ読み込み済みのため、次回通常起動時から反映される。
        root(
            """
            set -eu
            test "${'$'}(sha256sum ${quote(source.path)} | cut -d ' ' -f 1)" = ${quote(sourceHash)}
            test "${'$'}(sha256sum ${quote(cachePath)} | cut -d ' ' -f 1)" = ${quote(previous)}
            cp ${quote(output.path)} ${quote("$cachePath.raincompat-new")}
            chown $ownership ${quote("$cachePath.raincompat-new")}
            chmod 600 ${quote("$cachePath.raincompat-new")}
            restorecon ${quote("$cachePath.raincompat-new")}
            test "${'$'}(sha256sum ${quote("$cachePath.raincompat-new")} | cut -d ' ' -f 1)" = ${quote(expected)}
            mv -f ${quote("$cachePath.raincompat-new")} ${quote(cachePath)}
            restorecon ${quote(cachePath)}
        """
                .trimIndent(),
        )
        settings
            .edit()
            .putBoolean("enabled", enabled)
            .putString("installed_sha", expected)
            .putString("original_sha", originalSha)
            .putString("cache_path", cachePath)
            .putInt("applied_version", BuildConfig.VERSION_CODE)
            .putString("state", if (enabled) "waiting" else "disabled")
            .commit()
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
                context.assets.open("classes.dex").use { it.copyTo(zip) }
                zip.closeEntry()
                // Rain 側の Scudo ヒープ返却 JNI ロード用に、自身の APK パスを記録する（実行時に署名検証を行う）。
                zip.putNextEntry(ZipEntry("assets/raincompat_apk"))
                zip.write(context.applicationInfo.sourceDir.toByteArray())
                zip.closeEntry()
                // 機能別 DexKit 解決結果を framework.jar 世代情報付きでペイロードへ埋め込む。
                val dexBindings = RainDexResolvers.buildPayloadProperties(context)
                if (dexBindings.isNotEmpty()) {
                    zip.putNextEntry(ZipEntry("assets/raincompat_dexkit.properties"))
                    zip.write(dexBindings.toByteArray())
                    zip.closeEntry()
                }
            }
        }
        return output
    }

    fun diagnostics(): String =
        root("tail -n 30 /data/user/0/dev.raincord.app/files/raincompat/diagnostics.jsonl")

    /**
     * 手動リセット時に Rain の DE ストレージ上のクラッシュガード状態ファイルを削除する。
     * パッケージ可視性制約で Rain から ConfigProvider が参照できない環境でも確実に解除できるようにする。
     */
    fun resetCrashGuard() {
        root("rm -f ${quote(DE_CRASH_GUARD_PATH)}")
    }

    private fun root(command: String): String {
        val cacheDir = context.cacheDir.apply { mkdirs() }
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
