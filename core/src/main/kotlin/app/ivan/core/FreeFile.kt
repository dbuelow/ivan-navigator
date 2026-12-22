package app.ivan.core

import java.io.File

/** A file in [dir] that doesn't exist yet: "name.ext", else "name (2).ext", "name (3).ext" … */
fun freeFile(dir: File, name: String, ext: String): File =
    generateSequence(1) { it + 1 }.map { File(dir, if (it == 1) "$name.$ext" else "$name ($it).$ext") }.first { !it.exists() }
