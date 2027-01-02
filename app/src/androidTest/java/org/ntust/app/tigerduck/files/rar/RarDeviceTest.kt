package org.ntust.app.tigerduck.files.rar

import android.content.Context
import android.os.ParcelFileDescriptor
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.ntust.app.tigerduck.files.ArchiveProblem
import org.ntust.app.tigerduck.files.ArchiveSource
import org.ntust.app.tigerduck.files.Archives
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Base64

/**
 * RAR archives through all of it: the process of their own, and rar-reader in it, which runs on a
 * device alone. Most of all their names and dates, which it reads by the phone's own means.
 */
@RunWith(AndroidJUnit4::class)
class RarDeviceTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val folder = File(context.cacheDir, "rar_device_test")

    @Before
    fun makeFolder() = check(folder.mkdirs() || folder.isDirectory)

    @After
    fun deleteFolder() = check(folder.deleteRecursively())

    @Test
    fun aRar5ArchiveKeepsItsNames() {
        val archive = archive(RAR5)
        val items = Archives.list(archive).items

        assertEquals(
            listOf("👋🌎.txt" to null, "Ⓗⓐⓡⓓ Ⓛⓘⓝⓚ.txt" to ArchiveProblem.LINK, "𝒮𝓎𝓂𝒷𝑜𝓁𝒾𝒸 𝐿𝒾𝓃𝓀.txt" to ArchiveProblem.LINK),
            items.map { it.path to it.problem },
        )
        assertEquals(listOf(13L, null, null), items.map { it.size })
        // In UTC, so the same moment wherever the phone is.
        assertEquals(1_695_235_404_000L, items.first().modified)
        assertEquals("Hello, world!", Archives.extract(archive, items.first(), folder).readText())
    }

    @Test
    fun aRar4ArchiveKeepsItsNames() {
        val archive = archive(RAR4)
        val items = Archives.list(archive).items

        assertEquals(
            listOf(
                "表だよ/新しいフォルダ/新規テキスト ドキュメント.txt" to null,
                "表だよ/漢字長いファイル名long-filename-in-漢字.txt" to null,
                "表だよ/新しいフォルダ" to null,
                "表だよ" to null,
                "表だよ/ファイル" to ArchiveProblem.LINK,
                "abcdefghijklmnopqrsテスト.txt" to null,
            ),
            items.map { it.path to it.problem },
        )
        assertEquals("kanji", Archives.extract(archive, items[1], folder).readText())
        // A RAR 4 has the clock's time where it was made, and not where that was: here, then, as any other app shows it.
        val changed = LocalDateTime.of(2012, 3, 7, 16, 38, 58).atZone(ZoneId.systemDefault())
        assertEquals(changed.toInstant().toEpochMilli(), items.last().modified)
    }

    /** Without it, an archive that takes long to get through would pass for one that got stuck ([RarReader]). */
    @Test
    fun theAppSeesHowFarTheProcessHasRead() {
        val process = archive(RAR5).rar!!.start(entry = null)
        try {
            process.answer.use { it.readBytes() }
            assertTrue("It read to ${process.position()}", process.position() > 0)
        } finally {
            process.end()
        }
    }

    private fun archive(base64: String): ArchiveSource {
        val file = File(folder, "archive.rar")
        file.writeBytes(Base64.getMimeDecoder().decode(base64))
        val rar = IsolatedRar(context) { ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY) }
        return ArchiveSource.of(file).let { ArchiveSource(it.name, it.size, rar, it.open) }
    }

    /** From libarchive's own tests (BSD-2-Clause): `test_read_format_rar5_unicode.rar` and `test_read_format_rar_unicode.rar`. */
    private companion object {
        const val RAR5 = """
            UmFyIRoHAQDz4YLrCwEFBwAGAQGAgIAAPP0yECgCAwuNAASNACDmxubrgAAADPCfkYvwn4yOLnR4dAoDAkaJeFby69kBSGVsbG8sIHdvcmxkISPZiwhIAgMc
            AAQNIAAAAACAAAAd4pK94pOQ4pOh4pOTIOKTgeKTmOKTneKTmi50eHQKAwJGiXhW8uvZARAFBAAM8J+Ri/CfjI4udHh0kNHOR2ECAxwABACgCAAAAACAAAA1
            8J2SrvCdk47wnZOC8J2St/CdkZzwnZOB8J2SvvCdkrgg8J2Qv/Cdkr7wnZOD8J2TgC50eHQKAwIeXHqeBOzZARAFAgAM8J+Ri/CfjI4udHh0HXdWUQMFBAA=
        """
        const val RAR4 = """
            UmFyIRoHAM+QcwAADQAAAAAAAACoKXQgkpQAAAAAAAAAAAACAAAAACJp4T4UMG8AIAAAAJVcgr6C5lyQVoK1gqKDdINIg4uDX1yQVotLg2WDTINYg2cgg2iD
            TIOFg4GDk4NnLnR4dACIaGhgMIgwXKqwZVcwRDDVMKipMOswwDBcqrBlj4nGMK0workwyDAgyTCqrTDlMOEw8zCAyDAudHgAdADwJjmE5Jh0IJKTAAUAAAAF
            AAAAAtydb0K2VHQ+FDBuACAAAACVXIK+guZcir+OmpK3gqKDdINAg0ODi5a8bG9uZy1maWxlbmFtZS1pbi2Kv46aLnR4dACIaGhgMIgwXKoib1dbd5VEMKrV
            MKEwpDDrMIANVGxvbgBnLWZpAGxlbmEAbWUtaQpuLSJvV1sALnR4dACwdnpoa2FuammULHTgklMAAAAAAAAAAAACAAAAACJp4T4UMC4AEAAAAJVcgr6C5lyQ
            VoK1gqKDdINIg4uDXwCIaGhgMIgwXKqwZVcwRDDVMKipMOswwDAA8CY5hG14dOCSMwAAAAAAAAAAAAIAAAAAD2nhPhQwDgAQAAAAlVyCvoLmAIhoaGAwiDAA
            8OoJflkOdCCCSAA2AAAANgAAAAMlgvtdWFQLPxQwKADtoQAA6KGo44Gg44KIXOODleOCoeOCpOODqwCIaGhgMIgwXKrVMKEwpDDrMOa8ouWtl+mVt+OBhOOD
            leOCoeOCpOODq+WQjWxvbmctZmlsZW5hbWUtaW4t5ryi5a2XLnR4dJtqdCCAQAAPAAAAEAAAAAMF0LYV3YRnQB0zIAC0gQAAYWJjZGVmZ2hpamtsbW5vcHFy
            c+ODhuOCueODiC50eHQAkP8Qf+S5/CeDMD0uHNLEPXsAQAcA
        """
    }
}
