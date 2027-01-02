package org.ntust.app.tigerduck.files.rar

import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import java.io.IOException
import java.util.concurrent.Executor

/** The app's side of the isolated process that reads a RAR: bound for one pass, and let go of after it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class IsolatedRarTest {

    @get:Rule
    val temp = TemporaryFolder()

    /** The system, as far as binding goes: it remembers what was bound, and connects when told to. */
    private class Binding(val intent: Intent, val flags: Int, val instance: String, val connection: ServiceConnection) {
        var unbound = false
        val name = ComponentName("test", "RarService")
    }

    private val bindings = mutableListOf<Binding>()
    private var binds: () -> Boolean = { true }

    private val context = object : ContextWrapper(RuntimeEnvironment.getApplication()) {
        override fun getApplicationContext(): Context = this

        override fun bindIsolatedService(service: Intent, flags: Int, instanceName: String, executor: Executor, conn: ServiceConnection): Boolean {
            bindings += Binding(service, flags, instanceName, conn)
            return binds()
        }

        override fun unbindService(conn: ServiceConnection) {
            bindings.single { it.connection === conn }.unbound = true
        }
    }

    /** A service that only counts what it is asked. */
    private val asks = mutableListOf<Int>()
    private val service = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            asks += flags
            return true
        }
    }

    private val opened = mutableListOf<ParcelFileDescriptor>()

    private fun rar(): RarProcesses {
        val archive = temp.newFile().apply { writeBytes(rar5()) }
        return IsolatedRar(context) { ParcelFileDescriptor.open(archive, ParcelFileDescriptor.MODE_READ_ONLY).also { opened += it } }
    }

    private fun IBinder.connect(to: Binding) = to.connection.onServiceConnected(to.name, this)

    @Test
    fun `each pass binds an instance of the service of its own, which starts a process of its own`() {
        val rar = rar()
        val first = rar.start(null)
        val second = rar.start(3)

        assertEquals(2, bindings.size)
        assertNotEquals(bindings[0].instance, bindings[1].instance)
        assertTrue(bindings.all { it.instance.matches(Regex("[A-Za-z0-9_.]+")) })
        assertTrue(bindings.all { it.intent.component?.className == RarService::class.java.name && it.intent.extras == null })
        first.end()
        second.end()
    }

    @Test
    fun `it is asked once, without waiting for it, and ending it lets go of the service and the archive`() {
        val process = rar().start(null)
        service.connect(bindings.single())
        // The system starts the process again when it dies with the service still bound: not ours to ask.
        service.connect(bindings.single())

        assertEquals(listOf(IBinder.FLAG_ONEWAY), asks)
        assertFalse(bindings.single().unbound)
        process.end()
        process.end()
        assertTrue(bindings.single().unbound)
        assertFalse(opened.single().fileDescriptor.valid())
    }

    @Test
    fun `ended before the process was there, it is asked nothing once it is`() {
        val process = rar().start(null)
        process.end()
        service.connect(bindings.single())

        assertEquals(emptyList<Int>(), asks)
    }

    @Test
    fun `a service the system won't bind says nothing, rather than be waited for`() {
        binds = { false }
        val refused = rar().start(null)
        assertEquals(-1, refused.answer.read())
        refused.end()
        assertTrue(bindings.single().unbound)

        binds = { throw SecurityException("no") }
        assertThrows(SecurityException::class.java) { rar().start(null) }
        assertFalse(opened.last().fileDescriptor.valid())
    }

    /** A phone with no file descriptor left to make a pipe of. */
    @Implements(ParcelFileDescriptor::class)
    class NoPipes {
        companion object {
            @Implementation
            @JvmStatic
            fun createPipe(): Array<ParcelFileDescriptor> = throw IOException("EMFILE")
        }
    }

    @Test
    @Config(shadows = [NoPipes::class])
    fun `with no pipe to be had, the archive is closed again`() {
        var closed = false
        val archive = object : ParcelFileDescriptor(null) {
            override fun close() {
                closed = true
            }
        }

        assertThrows(IOException::class.java) { IsolatedRar(context) { archive }.start(null) }

        assertTrue(closed)
        assertEquals(0, bindings.size)
    }
}
