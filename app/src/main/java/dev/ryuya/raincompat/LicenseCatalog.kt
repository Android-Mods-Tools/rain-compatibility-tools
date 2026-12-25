package dev.ryuya.raincompat

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

internal data class LicenseEntry(
    val id: String,
    val title: String,
    val license: String,
    val body: String,
    val version: String = "",
    val notice: String = "",
    val reference: Boolean = false,
) {
    val isApp get() = id == "project"

    fun matches(query: String): Boolean =
        listOf(title, id, license, version).any { it.contains(query.trim(), ignoreCase = true) }
}

private val heading = Regex("""(?m)^===== ([^\r\n]+\.txt) =====\n\n""")

// Gradle が付けた区切りだけを除き、本文中の空行や末尾の改行は保持する。
internal fun parseLicenses(app: String, read: (String) -> String): List<LicenseEntry> {
    val source = read("THIRD_PARTY_NOTICES.txt").replace("\r\n", "\n")
    val headings = heading.findAll(source).toList()
    require(headings.isNotEmpty())
    val texts = headings.mapIndexed { index, match ->
        val end = headings.getOrNull(index + 1)?.range?.first?.minus(1) ?: source.length
        match.groupValues[1] to source.substring(match.range.last + 1, end)
    }.toMap()
    val index = source.substring(0, headings.first().range.first).trimEnd()
    val blocks = index.split("\n\n")
    val intro = blocks.take(2).joinToString("\n\n")
    val rows = blocks.drop(2)
    val result = mutableListOf(LicenseEntry("project", app, "MIT", read("APP_LICENSE.txt")))
    for (row in rows) {
        val fields = row.lines()
        val coordinate = fields.first()
        val id = coordinate.substringBeforeLast(':')
        val version = coordinate.substringAfterLast(':')
        require(fields.size >= 3 && id.contains(':') && version.isNotBlank())
        val artifact = id.substringAfter(':')
        val file = when (artifact) {
            "dexkit" -> "DEXKIT-$version.txt"
            "flatbuffers-java" -> "FLATBUFFERS-$version.txt"
            "cxx" -> "LIBCXX-$version.txt"
            "kotlin-stdlib" -> "KOTLIN-$version.txt"
            "xposed-runtime-kit" -> "XPOSED-RUNTIME-KIT-$version.txt"
            else -> "Apache-2.0.txt"
        }
        result += LicenseEntry(
            id, if (artifact == "cxx") "LLVM libc++" else artifact,
            fields[1], texts.getValue(file), version,
            notice = "$intro\n\n$row",
            reference = id == "de.robv.android.xposed:api",
        )
    }
    require(result.size > 1)
    return result
}

/** 直列ワーカー上で解析し、画面や Context を含まない結果だけを再利用する。 */
internal object LicenseCatalog {
    private val worker = ThreadPoolExecutor(0, 1, 1, TimeUnit.SECONDS, LinkedBlockingQueue())
    private var cached: List<LicenseEntry>? = null

    fun load(app: String, read: (String) -> String, complete: (Result<List<LicenseEntry>>) -> Unit) {
        worker.execute {
            complete(runCatching {
                cached?.takeIf { it.first().title == app }
                    ?: parseLicenses(app, read).also { cached = it }
            })
        }
    }
}
