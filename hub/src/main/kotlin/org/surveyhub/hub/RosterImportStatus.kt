package org.surveyhub.hub

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * Import status shared between the importer/watcher and the UI.
 *
 * [message]: result line of the last "Apply roster", so staff learn *why* a
 * file didn't import. [pendingChange]: non-null when `imports/` differs from
 * what was last applied; drives the dashboard's "roster changed" banner, so a
 * dropped-in file can never sit unnoticed. [problems]: files the last apply
 * could NOT read (the rest applied fine); persisted and restored on app start,
 * shown until a clean re-apply.
 */
object RosterImportStatus {
    val message = MutableStateFlow<String?>(null)
    val pendingChange = MutableStateFlow<String?>(null)
    val problems = MutableStateFlow<List<String>>(emptyList())
}
