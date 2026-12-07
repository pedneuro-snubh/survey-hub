package org.surveyhub.hub

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile

/**
 * The Hub's persisted working folder (picked once by an admin via SAF). Holds
 * `imports/` and `exports/` as siblings under the chosen tree — e.g. picking
 * `Documents` yields `Documents/imports/` and `Documents/exports/`. The tree
 * Uri and the last-imported roster hash live in SharedPreferences so the
 * auto-importer/exporter survive restarts.
 */
object WorkFolder {
    private const val PREFS = "surveyhub_hub"
    private const val KEY_TREE = "work_tree_uri"
    private const val KEY_ROSTER_HASH = "roster_hash"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun treeUri(ctx: Context): Uri? = prefs(ctx).getString(KEY_TREE, null)?.let(Uri::parse)

    /** Persist the SAF tree the admin picked, taking a durable read/write grant. */
    fun setTree(ctx: Context, uri: Uri) {
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
        prefs(ctx).edit().putString(KEY_TREE, uri.toString()).apply()
    }

    fun root(ctx: Context): DocumentFile? = treeUri(ctx)?.let { DocumentFile.fromTreeUri(ctx, it) }

    /** Display path of the chosen folder, for the admin screen. */
    fun label(ctx: Context): String = treeUri(ctx)?.let { Uri.decode(it.lastPathSegment ?: it.toString()) } ?: ctx.getString(R.string.not_set)

    fun importsDir(ctx: Context): DocumentFile? = subDir(ctx, "imports")

    fun exportsDir(ctx: Context): DocumentFile? = subDir(ctx, "exports")

    private fun subDir(ctx: Context, name: String): DocumentFile? {
        val root = root(ctx)?.takeIf { it.isDirectory } ?: return null
        return root.findFile(name)?.takeIf { it.isDirectory } ?: root.createDirectory(name)
    }

    fun lastRosterHash(ctx: Context): String? = prefs(ctx).getString(KEY_ROSTER_HASH, null)

    fun setLastRosterHash(ctx: Context, hash: String) {
        prefs(ctx).edit().putString(KEY_ROSTER_HASH, hash).apply()
    }
}
