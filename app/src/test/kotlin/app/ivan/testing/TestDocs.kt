package app.ivan.testing

import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import androidx.core.net.toUri
import org.robolectric.Robolectric
import java.io.File

/**
 * A document provider (like the system file picker's) serving files from [dir] under content://test.docs/doc/<name>,
 * for Robolectric tests. [sizes] = false: it reports no size; [names] = false: no display name (some providers don't).
 */
class TestDocs : ContentProvider() {
    override fun onCreate() = true
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?) =
        MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply {
            val f = File(dir, uri.lastPathSegment!!)
            if (f.exists() && names) addRow(arrayOf<Any?>(f.name, if (sizes) f.length() else null))
        }
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(File(dir, uri.lastPathSegment!!), ParcelFileDescriptor.MODE_READ_ONLY)
    override fun getType(uri: Uri) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        lateinit var dir: File
        var sizes = true
        var names = true
        fun register(dir: File) { this.dir = dir; sizes = true; names = true; Robolectric.setupContentProvider(TestDocs::class.java, "test.docs") }
        fun uri(name: String) = "content://test.docs/doc/$name".toUri()
    }
}
