package app.ivan.download

/**
 * Waiting downloads and the one running. Taking the next one and cancelling exclude each other: a cancel that arrives
 * just when its download starts still ends it.
 */
internal class DownloadQueue {
    private val waiting = ArrayDeque<DownloadRequest>()
    private var running: String? = null
    private var runningCancelled = false

    @Synchronized fun add(request: DownloadRequest) { waiting += request }

    @Synchronized fun isNotEmpty() = waiting.isNotEmpty()

    @Synchronized fun clear() = waiting.clear()

    /** Takes the next download; it counts as running until the next call. */
    @Synchronized fun next(): DownloadRequest? {
        val r = waiting.removeFirstOrNull()
        running = r?.id
        runningCancelled = false
        return r
    }

    /** Takes a waiting download out and returns it, or marks the running one ([isCancelled]). */
    @Synchronized fun cancel(id: String): DownloadRequest? {
        if (running == id) runningCancelled = true
        return waiting.firstOrNull { it.id == id }?.also { waiting.remove(it) }
    }

    @Synchronized fun isCancelled(id: String) = running == id && runningCancelled
}
