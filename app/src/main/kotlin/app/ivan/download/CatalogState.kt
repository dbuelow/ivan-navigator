package app.ivan.download

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.ivan.core.download.CatalogMap
import app.ivan.core.download.OamCatalog
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Catalog folders loaded from the server – kept while the map screen lives. Loads run in [scope] (the map
 * screen's), not in the page's: leaving the page must not leave a folder "loading" for good.
 */
class CatalogState(
    private val scope: CoroutineScope,
    private val fetch: (folder: String) -> List<CatalogMap> = MapDownloads::fetchGroup,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    sealed class Group {
        data object Loading : Group()
        data class Loaded(val maps: List<CatalogMap>) : Group()
        data class Failed(val message: String) : Group()
    }
    val groups = mutableStateMapOf<String, Group>()
    /** Result of "Check for updates": newer maps found, the regions that couldn't be checked, and why. */
    data class UpdateCheck(val updates: Int, val failedRegions: List<String> = emptyList(), val error: String? = null)

    /** Result of the last "Check for updates" (null = not checked yet). */
    var lastCheck by mutableStateOf<UpdateCheck?>(null)
        private set
    /** "Check for updates" is running. */
    var checking by mutableStateOf(false)
        private set

    /** Loads a folder unless it is loaded or loading. */
    fun load(folder: String) {
        val g = groups[folder]
        if (g is Group.Loaded || g is Group.Loading) return
        groups[folder] = Group.Loading
        scope.launch {
            try {
                groups[folder] = withContext(io) {
                    runCatching { Group.Loaded(fetch(folder)) }.getOrElse { Group.Failed(connectionError(it)) }
                }
            } finally {
                // Cancelled before it finished: back to "not loaded", so it is loaded again when opened
                if (groups[folder] == Group.Loading) groups.remove(folder)
            }
        }
    }

    fun retry(folder: String) {
        groups.remove(folder)
        load(folder)
    }

    /** Updates only on request: loads all folders and counts the installed maps with a newer server version. */
    fun checkUpdates(installed: Map<String, Long>) {
        if (checking) return
        checking = true
        lastCheck = null
        scope.launch {
            try {
                val results = withContext(io) {
                    OamCatalog.ALL_GROUPS.map { (f, label) ->
                        label to runCatching { fetch(f) }.onSuccess { if (it.isNotEmpty()) groups[f] = Group.Loaded(it) }
                    }
                }
                lastCheck = UpdateCheck(
                    updates = results.flatMap { it.second.getOrNull().orEmpty() }.count { isUpdate(it, installed[catalogKey(it)]) },
                    failedRegions = results.filter { it.second.isFailure }.map { it.first },
                    error = results.firstNotNullOfOrNull { it.second.exceptionOrNull() }?.let(::connectionError),
                )
            } finally {
                checking = false
            }
        }
    }
}

/** "All maps up to date" only if every region could be asked. */
internal fun updateText(c: CatalogState.UpdateCheck): String {
    val found = "${c.updates} update${if (c.updates == 1) "" else "s"} available"
    val failed = c.failedRegions
    if (failed.isEmpty()) return if (c.updates == 0) "All maps up to date" else found
    if (failed.size == OamCatalog.ALL_GROUPS.size) return "Couldn't check. ${c.error}"
    val where = if (failed.size <= 3) failed.joinToString() else "${failed.size} regions"
    return (if (c.updates == 0) "No updates found" else found) + " – couldn't check $where"
}

/** Readable reason for a failed request – most often no internet or network access blocked for Ivan. */
fun connectionError(e: Throwable): String = when (e) {
    is java.net.UnknownHostException, is java.net.ConnectException, is java.net.SocketTimeoutException ->
        "No connection to the map server. Check WLAN – and that network access is allowed for Ivan (app settings → mobile data & Wi-Fi)."
    else -> "Couldn't load: ${e.message ?: e.javaClass.simpleName}"
}

fun catalogKey(map: CatalogMap) = map.url.substringAfterLast('/').removeSuffix(".zip").removeSuffix(".mbtiles")
fun catalogKey(mapFileName: String) = mapFileName.removeSuffix(".map").removeSuffix("_oam.osm").removeSuffix(".mbtiles")

/** A server version newer than the installed one by more than a day counts as an update. */
internal fun isUpdate(map: CatalogMap, installedMs: Long?) = installedMs != null && map.modifiedMs > installedMs + 86_400_000L
