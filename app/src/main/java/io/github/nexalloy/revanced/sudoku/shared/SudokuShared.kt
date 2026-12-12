// Adapted from browzomje/browzomje-patches (GPL-3.0):
// patches/src/main/kotlin/app/browzomje/patches/shared/Constants.kt
package io.github.nexalloy.revanced.sudoku.shared

import io.github.nexalloy.PatchExecutor

/** The Easy Sudoku version every obfuscated binding here was re-verified against with REA. */
internal const val SUDOKU_TARGET_VERSION = "5.87.0"

/**
 * The upstream browzomje patches target Easy Sudoku 5.70.0. This runtime port re-verified
 * every obfuscated member against the locally installed 5.87.0 package (package name
 * easy.sudoku.puzzle.solver.free, versionCode 492) by decompiling it; the IADListener callback
 * names and the AdUtil/AdModule method letters all drifted between the two versions. Fail this
 * patch loudly on any other version — the executor isolates patch failures, so the app's other
 * enabled patches still run. Mirrors the Pinterest download media version guard.
 */
internal fun PatchExecutor.checkSudokuVersion() {
    val versionName = installedVersionName
    check(versionName == SUDOKU_TARGET_VERSION) {
        "Easy Sudoku patches are adapted for $SUDOKU_TARGET_VERSION only (installed: $versionName)"
    }
}
