package app.ivan.map

import android.content.Context
import android.net.Uri
import org.mapsforge.map.android.hills.DemFolderAndroidContent
import org.mapsforge.map.layer.hills.DemFolder
import org.mapsforge.map.layer.hills.DemFolderFS
import java.io.File

/**
 * Elevation data (*.hgt, also zipped) for hillshading and elevation profiles: a folder the user chose,
 * otherwise the tiles downloaded into the app folder (files/dem).
 */
object Terrain {
    fun downloadDir(context: Context): File = File(requireNotNull(context.getExternalFilesDir(null)), "dem").apply { mkdirs() }

    /** Downloaded tiles (name → file), e.g. "N46E013". At most [MAX_FILES] files and [MAX_BYTES] in total. */
    fun downloaded(context: Context): Map<String, File> {
        val files = downloadDir(context).listFiles { f -> f.isFile && (f.name.endsWith(".zip") || f.name.endsWith(".hgt")) }.orEmpty()
            .sortedBy { it.name }
        val out = LinkedHashMap<String, File>()
        var total = 0L
        for (f in files) {
            if (out.size >= MAX_FILES || total + f.length() > MAX_BYTES) break
            total += f.length()
            out[f.name.substringBefore('.')] = f
        }
        return out
    }

    private const val MAX_FILES = 500
    private const val MAX_BYTES = 5_000_000_000L

    fun folder(context: Context, chosen: Uri?): DemFolder? = when {
        chosen != null -> DemFolderAndroidContent(chosen, context, context.contentResolver)
        downloaded(context).isNotEmpty() -> DemFolderFS(downloadDir(context))
        else -> null
    }
}
