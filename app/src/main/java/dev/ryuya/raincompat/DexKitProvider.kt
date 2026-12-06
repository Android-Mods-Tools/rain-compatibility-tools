package dev.ryuya.raincompat

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle

/**
 * RainCompatibilityTools 向けの機能別 DexKit 解決エンドポイント。
 * 固定された機能名のみを受け付け、framework.jar の解析結果を永続キャッシュ付きで返す。
 */
class DexKitProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val ctx = context ?: return null
        if (method != METHOD_RESOLVE) return null
        val feature = arg?.takeIf { it in RainDexResolvers.ALL_FEATURES } ?: return null
        val resolved = RainDexResolvers.resolveFeature(ctx, feature) ?: return Bundle().apply {
            putBoolean(KEY_HIT, false)
        }
        val keys = ArrayList<String>(resolved.size)
        val values = ArrayList<String>(resolved.size)
        for ((k, v) in resolved) {
            keys.add(k)
            values.add(v)
        }
        return Bundle().apply {
            putBoolean(KEY_HIT, true)
            putStringArrayList(KEY_KEYS, keys)
            putStringArrayList(KEY_VALUES, values)
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    companion object {
        const val METHOD_RESOLVE = "resolve"
        const val KEY_HIT = "hit"
        const val KEY_KEYS = "keys"
        const val KEY_VALUES = "values"
    }
}
