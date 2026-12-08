package app.ivan.download

import app.ivan.core.download.CatalogMap
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** What to download: a map from the catalog or the elevation tiles for an area. */
sealed class DownloadRequest {
    abstract val id: String
    abstract val title: String

    data class OamMap(val map: CatalogMap) : DownloadRequest() {
        override val id get() = "map:" + map.url
        override val title get() = map.name
    }

    data class Terrain(val forMap: String, val tiles: List<String>) : DownloadRequest() {
        override val id get() = "dem:$forMap"
        override val title get() = "Elevation data $forMap"
    }
}

enum class Phase { QUEUED, DOWNLOADING, UNPACKING, DONE, FAILED }

data class DownloadJob(
    val request: DownloadRequest,
    val phase: Phase,
    /** Bytes (maps) or tiles (elevation) done / total; total 0 = unknown. */
    val done: Long = 0,
    val total: Long = 0,
    val error: String? = null,
) {
    val id get() = request.id
    val active get() = phase == Phase.QUEUED || phase == Phase.DOWNLOADING || phase == Phase.UNPACKING
}

/** Download state for the UI (published by [DownloadService]). */
object DownloadHub {
    private val _jobs = MutableStateFlow<List<DownloadJob>>(emptyList())
    val jobs: StateFlow<List<DownloadJob>> = _jobs.asStateFlow()

    private val _installed = MutableStateFlow(0)
    /** Increases whenever a map or elevation data was installed – the map screen reloads. */
    val installed: StateFlow<Int> = _installed.asStateFlow()

    internal fun put(job: DownloadJob) = _jobs.update { list -> list.filterNot { it.id == job.id } + job }
    internal fun installedOne() = _installed.update { it + 1 }

    /** Removes finished/failed entries from the list (the user saw them). */
    fun clearFinished() = _jobs.update { list -> list.filter { it.active } }
}
