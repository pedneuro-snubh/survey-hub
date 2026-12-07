package org.surveyhub.core.roster

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SignatureStabilizerTest {

    @Test
    fun new_signature_is_not_stable_until_it_repeats() {
        val s = SignatureStabilizer()
        assertFalse(s.isStable("a|100|5"))       // first sighting
        assertTrue(s.isStable("a|100|5"))        // unchanged → settled
    }

    @Test
    fun a_changing_signature_never_settles() {
        val s = SignatureStabilizer()
        assertFalse(s.isStable("a|100|5"))       // mid-copy
        assertFalse(s.isStable("a|200|6"))       // grew
        assertFalse(s.isStable("a|300|7"))       // grew again
        assertTrue(s.isStable("a|300|7"))        // copy finished → settled
    }

    @Test
    fun a_new_file_after_a_stable_one_must_re_stabilize() {
        val s = SignatureStabilizer()
        s.isStable("a|100|5"); assertTrue(s.isStable("a|100|5"))
        assertFalse(s.isStable("b|50|9"))        // different file → not stable yet
        assertTrue(s.isStable("b|50|9"))
    }
}
