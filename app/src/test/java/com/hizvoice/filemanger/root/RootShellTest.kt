package com.hizvoice.filemanger.root

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Manager-agnostic root check parsing (V1.0.5): root is present iff
 * `su -c id` output reports uid=0 — same check for Magisk,
 * KernelSU, SukiSU Nova, FinaSU and APatch.
 */
class RootShellTest {

    @Test
    fun uidZeroFormatsAcrossManagers() {
        // KernelSU / SukiSU Nova / FinaSU style
        assertTrue(RootShell.parseUidZero("uid=0(root) gid=0(root) groups=0(root) context=u:r:su:s0"))
        // Magisk style
        assertTrue(RootShell.parseUidZero("uid=0(root) gid=0(root) groups=0(root)"))
        // Bare / toybox variants
        assertTrue(RootShell.parseUidZero("uid=0 gid=0"))
        assertTrue(RootShell.parseUidZero("uid=0"))
    }

    @Test
    fun nonRootAndFailuresRejected() {
        assertFalse(RootShell.parseUidZero("uid=10123(u0_a123) gid=10123(u0_a123)"))
        assertFalse(RootShell.parseUidZero("uid=2000(shell) gid=2000(shell)"))
        assertFalse(RootShell.parseUidZero("su: inaccessible or not found"))
        assertFalse(RootShell.parseUidZero("Permission denied"))
        assertFalse(RootShell.parseUidZero(""))
        // uid=0 must be a whole value, not a prefix of a bigger uid
        assertFalse(RootShell.parseUidZero("uid=0123(root)"))
    }

    @Test
    fun candidatesTryAbsolutePathsFirst() {
        // KernelSU-family su is served via execve hook at the
        // absolute path; PATH lookup can fail for granted apps.
        assertEquals("/system/bin/su", RootShell.SU_CANDIDATES.first())
        assertTrue(RootShell.SU_CANDIDATES.contains("su"))
    }
}
