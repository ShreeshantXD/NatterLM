// Made by scripts/convert-mono-icons.mjs, don't edit. Artwork: Mono icon theme, GPL-3.0, see licences/mono-icons.txt.
@file:Suppress("UnusedReceiverParameter")

package dev.natter.mobile.icons.automirrored.outlined

import androidx.compose.material.icons.Icons
import androidx.compose.ui.graphics.vector.ImageVector
import dev.natter.mobile.icons.monoIcon
import dev.natter.mobile.icons.shape

private val redoIcon by lazy {
    monoIcon("Redo", mirrored = true) {
        shape("m 11 2 c 0.265625 0 0.519531 0.105469 0.707031 0.292969 l 4 4 c 0.390625 0.390625 0.390625 1.023437 0 1.414062 l -4 4 c -0.390625 0.390625 -1.023437 0.390625 -1.414062 0 s -0.390625 -1.023437 0 -1.414062 l 2.292969 -2.292969 h -8.585938 c -1.117188 0 -2 0.882812 -2 2 s 0.882812 2 2 2 c 0.550781 0 1 0.449219 1 1 s -0.449219 1 -1 1 c -2.195312 0 -4 -1.800781 -4 -4 s 1.804688 -4 4 -4 h 8.585938 l -2.292969 -2.292969 c -0.390625 -0.390625 -0.390625 -1.023437 0 -1.414062 c 0.1875 -0.1875 0.441406 -0.292969 0.707031 -0.292969 z m 0 0")
    }
}
val Icons.AutoMirrored.Outlined.Redo: ImageVector get() = redoIcon

private val undoIcon by lazy {
    monoIcon("Undo", mirrored = true) {
        shape("m 5 2 c -0.265625 0 -0.519531 0.105469 -0.707031 0.292969 l -4 4 c -0.3906252 0.390625 -0.3906252 1.023437 0 1.414062 l 4 4 c 0.390625 0.390625 1.023437 0.390625 1.414062 0 s 0.390625 -1.023437 0 -1.414062 l -2.292969 -2.292969 h 8.585938 c 1.117188 0 2 0.882812 2 2 s -0.882812 2 -2 2 c -0.550781 0 -1 0.449219 -1 1 s 0.449219 1 1 1 c 2.199219 0 4 -1.800781 4 -4 s -1.800781 -4 -4 -4 h -8.585938 l 2.292969 -2.292969 c 0.390625 -0.390625 0.390625 -1.023437 0 -1.414062 c -0.1875 -0.1875 -0.441406 -0.292969 -0.707031 -0.292969 z m 0 0")
    }
}
val Icons.AutoMirrored.Outlined.Undo: ImageVector get() = undoIcon
