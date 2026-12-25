// SPDX-License-Identifier: GPL-3.0-or-later
package de.wg.fructus.io

import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import de.wg.fructus.core.io.CopyFolder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.io.IOException

/** Copies in a folder from Android's folder picker, against a documents app of our own. */
@RunWith(RobolectricTestRunner::class)
class PickedFoldersTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var documents: FakeDocuments
    private lateinit var media: FakeMedia
    private val export by lazy { File(context.cacheDir, "export.jpg").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) } }

    @Before
    fun providers() {
        documents = FakeDocuments.register()
        media = FakeMedia.register()
        documents.folder("trips")
    }

    private fun picked(): CopyFolder.Picked = PickedFolders.adopt(context, documents.tree("trips")) as CopyFolder.Picked

    private fun grants(): List<Uri> = context.contentResolver.persistedUriPermissions.map { it.uri }

    private fun names(): List<String> = documents.folder("trips").list()!!.sorted()

    @Test
    fun pickingKeepsTheGrantAndNamesTheFolder() {
        val folder = picked()
        assertEquals("Folder trips", folder.path)
        assertEquals(listOf(documents.tree("trips")), grants())
        assertTrue(PickedFolders.available(context, folder))
        PickedFolders.release(context, folder)
        assertEquals(emptyList<Uri>(), grants())
    }

    /** Folders of the phone's storage are named by their path; Pictures/Fructus is the default, which needs no grant. */
    @Test
    fun foldersOfThePhoneAreNamedByTheirPath() {
        fun tree(id: String) = Uri.parse("content://com.android.externalstorage.documents/tree/" + Uri.encode(id))
        assertEquals("Pictures/Trips", PickedFolders.adopt(context, tree("primary:Pictures/Trips")).path)
        assertEquals("Documents/Scans", PickedFolders.adopt(context, tree("home:Scans")).path)
        assertEquals(CopyFolder.Fructus, PickedFolders.adopt(context, tree("primary:Pictures/Fructus")))
    }

    @Test
    fun aCopyLandsInThePickedFolderAndATakenNameGetsANumber() {
        val folder = picked()
        val first = Targets.saveCopyTo(context, export, "photo.jpg", "image/jpeg", folder)
        val second = Targets.saveCopyTo(context, export, "photo.jpg", "image/jpeg", folder)
        assertEquals(folder, first.folder)
        assertEquals(folder, second.folder)
        assertEquals(listOf("photo (1).jpg", "photo.jpg"), names())
        assertArrayEquals(export.readBytes(), documents.folder("trips").resolve("photo.jpg").readBytes())
        assertEquals(listOf("image/jpeg", "image/jpeg"), documents.types.values.toList())
        assertTrue("nothing went to Pictures/Fructus", media.images.isEmpty())
    }

    private fun assertFellBack(saved: SavedCopy) {
        assertEquals(CopyFolder.Fructus, saved.folder)
        val image = media.images.single()
        assertEquals("Pictures/Fructus/", image.getAsString(MediaStore.MediaColumns.RELATIVE_PATH))
        assertEquals("photo.jpg", image.getAsString(MediaStore.MediaColumns.DISPLAY_NAME))
        assertArrayEquals(export.readBytes(), media.bytes(0))
    }

    @Test
    fun aFailedWriteLeavesNoHalfFileAndTheCopyIsKept() {
        val folder = picked()
        assertTrue("the folder is there, so the write itself fails", PickedFolders.available(context, folder))
        documents.broken = true
        assertThrows(IOException::class.java) { PickedFolders.write(context, folder, export, "photo.jpg", "image/jpeg") }
        assertEquals(emptyList<String>(), names())
        assertFellBack(Targets.saveCopyTo(context, export, "photo.jpg", "image/jpeg", folder))
        assertEquals(emptyList<String>(), names())
    }

    @Test
    fun aDeletedFolderIsUnavailableAndTheCopyIsKept() {
        val folder = picked()
        documents.folder("trips").delete()
        assertFalse(PickedFolders.available(context, folder))
        assertFellBack(Targets.saveCopyTo(context, export, "photo.jpg", "image/jpeg", folder))
    }

    @Test
    fun aRevokedGrantIsUnavailableAndTheCopyIsKept() {
        val folder = picked()
        PickedFolders.release(context, folder)
        assertFalse(PickedFolders.available(context, folder))
        assertFellBack(Targets.saveCopyTo(context, export, "photo.jpg", "image/jpeg", folder))
        assertEquals(emptyList<String>(), names())
    }

    /** The process died while writing: the next start deletes the half file. */
    @Test
    fun whatADeadProcessLeftHalfWrittenGoesAtTheNextStart() {
        val folder = picked()
        val half = PickedFolders.write(context, folder, export, "photo.jpg", "image/jpeg")
        val whole = PickedFolders.write(context, folder, export, "other.jpg", "image/jpeg")
        PickedFolders.deleteUnfinished(context)
        assertEquals("finished files stay", listOf("other.jpg", "photo.jpg"), names())
        context.getSharedPreferences("unfinished", Context.MODE_PRIVATE).edit().putStringSet("documents", setOf(half.toString())).commit()
        PickedFolders.deleteUnfinished(context)
        assertEquals(listOf("other.jpg"), names())
        assertTrue(whole.toString().endsWith("other.jpg"))
    }
}
