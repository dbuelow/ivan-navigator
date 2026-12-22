package app.ivan.module

import android.content.Context
import android.os.Build
import java.io.File

/**
 * Where modules keep files that hold positions (ride logs, recordings). From Android 11 on: app-specific external
 * storage – reachable over USB, closed to other apps (internal storage if there is none). On Android 10 apps in
 * legacy storage mode can read other apps' external folders, so there the files stay internal (Review 18 B1).
 */
object PositionFiles {
    /** Android version the place is chosen for – tests set it. */
    var sdkInt: Int = Build.VERSION.SDK_INT

    /** The folder [name] in that place (created). */
    fun dir(context: Context, name: String): File = File(base(context), name).apply { mkdirs() }

    /** True when the files are in internal storage – not reachable over USB, only by saving or sharing them. */
    fun isInternal(context: Context): Boolean = base(context) == context.filesDir

    /** Where the files of the folder [name] are and who can reach them; [what] is one of them ("a ride"). */
    fun hint(internal: Boolean, packageName: String, name: String, what: String): String =
        if (internal) "Kept in Ivan's internal storage – not reachable over USB or by other apps; save or share $what to get it."
        else "Folder: Android/data/$packageName/files/$name – reachable over USB, not by other apps."

    /** The folder [name] in the other place, if it is there (written by an earlier version or under the other rule). */
    fun leftover(context: Context, name: String): File? {
        val here = File(base(context), name)
        return listOfNotNull(context.filesDir, context.getExternalFilesDir(null))
            .map { File(it, name) }.firstOrNull { it != here && it.isDirectory }
    }

    /**
     * Moves what is left in the other place into [dir], subfolders and modification times kept (lists are sorted by
     * them); a file already there wins. Copied under a temporary name first – an interruption leaves no half file.
     */
    fun moveIn(context: Context, name: String) {
        val from = leftover(context, name) ?: return
        val to = dir(context, name)
        from.walkBottomUp().forEach { f ->
            runCatching {
                if (f.isFile) {
                    val target = File(to, f.relativeTo(from).path)
                    if (!target.exists()) {
                        target.parentFile?.mkdirs()
                        val part = File(target.path + ".part")
                        f.copyTo(part, overwrite = true)
                        part.setLastModified(f.lastModified())
                        if (!part.renameTo(target)) { part.delete(); return@runCatching }
                    }
                }
                f.delete()
            }
        }
    }

    private fun base(context: Context): File =
        if (sdkInt >= Build.VERSION_CODES.R) context.getExternalFilesDir(null) ?: context.filesDir else context.filesDir
}
