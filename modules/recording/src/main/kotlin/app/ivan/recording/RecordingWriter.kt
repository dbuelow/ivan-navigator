package app.ivan.recording

import app.ivan.core.gpx.GpxRecording
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Appends to a recording: each [write] is in the file completely or not at all. */
internal interface RecordingWriter : Closeable {
    /** Throws if it can't be written (storage full); the file then ends where it ended before. */
    fun write(text: String)
}

internal class FileRecordingWriter(file: File) : RecordingWriter {
    private val f = RandomAccessFile(file, "rw").apply { seek(length()) }

    override fun write(text: String) {
        val end = f.filePointer
        try {
            f.write(text.toByteArray(Charsets.UTF_8))
        } catch (e: IOException) {
            // Part of it may be in the file: cut it off, half a line would make the GPX invalid
            runCatching { f.setLength(end); f.seek(end) }
            throw e
        }
    }

    override fun close() = f.close()
}

/**
 * Ends an unfinished recording with the footer. [makeRoom]: on a full storage the last point makes room for it – a
 * readable recording is worth more than one point (only once, not with every later try).
 */
internal fun finishRecording(file: File, makeRoom: Boolean, open: (File) -> RecordingWriter = ::FileRecordingWriter) {
    GpxRecording.repairTail(file)
    try {
        open(file).use { it.write(GpxRecording.FOOTER) }
    } catch (e: IOException) {
        if (!makeRoom) throw e
        GpxRecording.dropLastPoint(file)
        open(file).use { it.write(GpxRecording.FOOTER) }
    }
}

/** The file ends with the footer (reads only its end). */
internal fun isFinished(file: File): Boolean = RandomAccessFile(file, "r").use { f ->
    val tail = ByteArray(minOf(f.length(), 64L).toInt())
    f.seek(f.length() - tail.size); f.readFully(tail)
    GpxRecording.isFinished(String(tail, Charsets.UTF_8))
}
