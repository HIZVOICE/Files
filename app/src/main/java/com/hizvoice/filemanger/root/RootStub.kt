package com.hizvoice.filemanger.root

/**
 * TODO V2 — Root storage (NOT implemented yet).
 *
 * Locked spec: root is OFF by default, behind a toggle in Settings.
 * Use it for copying pstore files and for debugging only.
 *
 * Plan:
 * - Prefer Shizuku (no root needed, ADB privilege) before `su`.
 * - Never enable root silently, never run root commands without the toggle on.
 * - Show a clear warning in Settings when the toggle is turned on.
 */
object RootStub {
    /** Returns true when root access is enabled in Settings AND available. */
    fun isEnabled(): Boolean = false

    fun isRootAvailable(): Boolean = false // TODO V2: check `su` / Shizuku availability
}
