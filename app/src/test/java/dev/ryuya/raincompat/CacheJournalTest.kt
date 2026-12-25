package dev.ryuya.raincompat

import android.content.SharedPreferences
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

/** ディスクへの保存だけが失敗しメモリ上の値は更新される場合も再現する。 */
class CacheJournalTest {
    private val memory = mutableMapOf<String, Any?>()
    private var disk = memory.toMap()
    private var commits = 0
    private var failAt = -1

    private fun editor(): SharedPreferences.Editor {
        val updates = mutableMapOf<String, Any?>()
        val type = SharedPreferences.Editor::class.java
        return Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
            when (method.name) {
                "commit" -> {
                    updates.forEach { (key, value) ->
                        if (value == null) memory.remove(key) else memory[key] = value
                    }
                    if (++commits == failAt) false else {
                        disk = memory.toMap()
                        true
                    }
                }
                "remove", "putString", "putInt", "putLong", "putBoolean" -> {
                    updates[args[0] as String] = args.getOrNull(1)
                    proxy
                }
                else -> error(method.name)
            }
        } as SharedPreferences.Editor
    }

    private val preferences = SharedPreferences::class.java.let { type ->
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
            when (method.name) {
                "edit" -> editor()
                "getAll" -> memory.toMap()
                "contains" -> memory.containsKey(args[0])
                "getString", "getBoolean", "getInt", "getLong" -> memory[args[0]] ?: args[1]
                else -> error(method.name)
            }
        } as SharedPreferences
    }

    private val journal = CacheJournal(preferences)
    private val original = "1".repeat(64)
    private val patched = "a".repeat(64)
    private val path = CacheInstaller.buildCachePath(42)
    private val plan = CacheReplacement(path, original, original, patched, true, 21)

    private fun reopen(): CacheJournal {
        memory.clear()
        memory.putAll(disk)
        return CacheJournal(preferences)
    }

    @Test
    fun failedPreparationNeverReplacesOrAuthorizesCache() {
        failAt = 1
        var called = false
        assertThrows(IllegalStateException::class.java) {
            journal.replace(plan) { called = true; patched }
        }
        assertFalse(called)
        assertTrue(memory.isEmpty())
        assertThrows(IllegalStateException::class.java) { reopen().reconcile(path, original, patched) }
    }

    @Test
    fun interruptionAfterRenameRecoversAndUsesRecordedVersion() {
        assertThrows(IllegalStateException::class.java) {
            journal.replace(plan) {
                assertEquals(patched, disk["pending_sha"])
                assertEquals(original, disk["pending_previous_sha"])
                assertEquals(path, disk["pending_path"])
                assertEquals(21, disk["pending_version"])
                error("置換後に restorecon が失敗")
            }
        }
        assertNull(disk["installed_sha"])
        reopen().reconcile(path, original, patched)
        assertEquals(patched, disk["installed_sha"])
        assertEquals(true, disk["enabled"])
        assertEquals(21, disk["applied_version"])
        assertTrue(CacheInstaller.needsSync(preferences))
        assertFalse(disk.keys.any { it.startsWith("pending_") })
        val restore = plan.copy(previous = patched, expected = original, enabled = false, version = 22)
        assertThrows(IllegalStateException::class.java) {
            journal.replace(restore) { error("復元後に中断") }
        }
        reopen().reconcile(path, original, original)
        assertEquals(false, disk["enabled"])
        assertEquals(original, disk["installed_sha"])
        assertFalse(CacheInstaller.needsSync(preferences))
    }

    @Test
    fun failedPromotionPreservesPendingAndAllowsSameProcessRetry() {
        failAt = 2
        assertThrows(IllegalStateException::class.java) { journal.replace(plan) { patched } }
        assertEquals(patched, memory["pending_sha"])
        assertEquals(memory, disk)
        assertFalse(memory.containsKey("installed_sha"))
        journal.reconcile(path, original, patched)
        assertEquals(patched, disk["installed_sha"])
        assertNull(disk["pending_sha"])
    }

    @Test
    fun interruptedBeforeRenameDiscardsPendingWithoutEnabling() {
        assertThrows(IllegalStateException::class.java) { journal.replace(plan) { error("中断") } }
        reopen().reconcile(path, original, original)
        assertFalse(CacheInstaller.needsSync(preferences))
        assertFalse(memory.containsKey("enabled"))
        assertThrows(IllegalStateException::class.java) { journal.reconcile(path, original, patched) }
    }

    @Test
    fun mismatchedPathsHashesOrUntrustedPredecessorNeverPromote() {
        val unknown = "f".repeat(64)
        assertThrows(IllegalStateException::class.java) { journal.replace(plan) { unknown } }
        for ((target, source, actual) in listOf(
            Triple(path, original, unknown),
            Triple("$path.other", original, patched),
            Triple(path, unknown, patched),
        )) {
            assertThrows(IllegalStateException::class.java) { reopen().reconcile(target, source, actual) }
        }
        memory["pending_previous_sha"] = unknown
        assertThrows(IllegalStateException::class.java) { journal.reconcile(path, original, patched) }
        assertNull(disk["installed_sha"])
    }

    @Test
    fun resetStaysBlockedUntilDeletionIsConfirmedOrProviderReports() {
        memory["state"] = "blocked"
        memory["enabled"] = true
        val pending = CacheInstaller.resetGuard(preferences, 5L) { error("Root 拒否") }
        assertEquals(CacheInstaller.GuardReset.PENDING, pending)
        assertEquals("blocked", disk["state"])
        assertEquals(5L, disk["reset_epoch"])
        val reset = CacheInstaller.resetGuard(preferences, 5L) {}
        assertEquals(CacheInstaller.GuardReset.CONFIRMED, reset)
        assertEquals("waiting", disk["state"])
        assertEquals(6L, disk["reset_epoch"])
    }

    @Test
    fun resetFailureDoesNotPublishSuccessOrLeaveAnUncommittedEpoch() {
        memory["state"] = "blocked"
        failAt = 1
        assertThrows(IllegalStateException::class.java) {
            CacheInstaller.resetGuard(preferences, 5L) { error("Root 拒否") }
        }
        assertEquals("blocked", memory["state"])
        assertNull(memory["reset_epoch"])
        assertEquals(memory, disk)
    }

    @Test
    fun verifiedDeletionCanResetEvenWhenEpochWriteFails() {
        memory["state"] = "blocked"
        memory["enabled"] = true
        failAt = 1
        assertEquals(
            CacheInstaller.GuardReset.CONFIRMED,
            CacheInstaller.resetGuard(preferences, 5L) {},
        )
        assertEquals("waiting", disk["state"])
        assertNull(disk["reset_epoch"])
    }
}
