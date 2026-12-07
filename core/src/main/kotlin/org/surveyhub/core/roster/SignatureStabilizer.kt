package org.surveyhub.core.roster

/**
 * Debounce for the roster-folder watcher: a file signature `(name,size,mtime)`
 * must repeat on two consecutive polls before it's considered "settled". This
 * avoids importing a roster that's still mid-copy (its size/mtime changes every
 * poll while the nurse is dropping it in). Pure + single-threaded (called from
 * one poll loop).
 */
class SignatureStabilizer {
    private var pending: String? = null

    /** True once [signature] has been seen unchanged since the previous call. */
    fun isStable(signature: String): Boolean {
        val settled = signature == pending
        pending = signature
        return settled
    }

    fun reset() { pending = null }
}
