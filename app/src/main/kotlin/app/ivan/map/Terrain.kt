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

    /** Downloaded tiles (name → file), e.g. "N46E013". */
    fun downloaded(context: Context): Map<String, File> =
        downloadDir(context).listFiles { f -> f.isFile && (f.name.endsWith(".zip") || f.name.endsWith(".hgt")) }.orEmpty()
            .associateBy { it.name.substringBefore('.') }

    fun folder(context: Context, chosen: Uri?): DemFolder? = when {
        chosen != null -> DemFolderAndroidContent(chosen, context, context.contentResolver)
        downloaded(context).isNotEmpty() -> DemFolderFS(downloadDir(context))
        else -> null
    }
}
