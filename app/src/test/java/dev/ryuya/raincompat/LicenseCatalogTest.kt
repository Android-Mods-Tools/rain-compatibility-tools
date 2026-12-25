package dev.ryuya.raincompat

import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class LicenseCatalogTest {

    private fun read(name: String): String =
        File("build/generated/licenseAssets", name).takeIf { it.exists() }
            ?.readText() ?: File("src/main/assets", name).readText()

    @Test
    fun generatedEntriesMatchEveryComponentAndItsFullText() {
        val entries = parseLicenses("App", ::read)
        assertEquals(File("../LICENSE").readText(), entries.first().body)
        val rows = File("../third_party/components.tsv").readLines()
            .filter { it.isNotBlank() && !it.startsWith("#") }
        rows.forEach { row ->
            val fields = row.split('\t')
            val entry = entries.single { "${it.id}:${it.version}" == fields[0] }
            assertEquals(fields[1], entry.license)
            assertEquals(File("../third_party", fields[2]).readText(), entry.body)
            assertTrue(entry.notice.contains(fields.last()))
        }
        assertTrue(entries.single { it.reference }.id.endsWith(":api"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsMissingSectionHeadings() {
        parseLicenses("App") { "incomplete" }
    }

    @Test
    fun searchIncludesNameIdentifierAndLicense() {
        val item = LicenseEntry("org.example:service", "Client", "Apache-2.0", "text")
        assertTrue(item.matches(" client "))
        assertTrue(item.matches("EXAMPLE"))
        assertTrue(item.matches("apache"))
        assertTrue(!item.matches("text"))
    }

    @Test
    fun loadingReusesParsedEntriesAndReadsOnlyTwoAssetsOffCallerThread() {
        val caller = Thread.currentThread()
        val paths = mutableListOf<String>()
        fun load(): List<LicenseEntry> {
            val ready = CompletableFuture<Result<List<LicenseEntry>>>()
            LicenseCatalog.load("ライセンス試験", { path ->
                check(Thread.currentThread() !== caller)
                paths.add(path)
                read(path)
            }) { ready.complete(it) }
            return ready.get(5, TimeUnit.SECONDS).getOrThrow()
        }
        val entries = load()
        assertSame(entries, load())
        assertEquals(listOf("THIRD_PARTY_NOTICES.txt", "APP_LICENSE.txt"), paths)
        assertEquals("0.2.2", entries.single { it.title == "xposed-runtime-kit" }.version)
    }
}
