package org.ntust.app.tigerduck.files.rar

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import java.io.IOException
import java.io.InputStream
import java.util.UUID

/** Reads the RAR archive [archive] opens, read-only and afresh for each pass, in [RarService]'s isolated processes. */
internal class IsolatedRar(context: Context, private val archive: () -> ParcelFileDescriptor) : RarProcesses {
    private val context = context.applicationContext

    override fun start(entry: Int?): RarProcess {
        val archive = archive()
        val pipe = try {
            ParcelFileDescriptor.createPipe()
        } catch (e: IOException) {
            archive.close()
            throw e
        }
        return Pass(archive, pipe, entry).apply { bind() }
    }

    private inner class Pass(private val archive: ParcelFileDescriptor, pipe: Array<ParcelFileDescriptor>, private val entry: Int?) :
        RarProcess, ServiceConnection {

        /** The service's end of the pipe, here until it is given: once nobody holds it, the answer is over. */
        private var given: ParcelFileDescriptor? = pipe[1]
        private var ended = false

        override val answer: InputStream = ParcelFileDescriptor.AutoCloseInputStream(pipe[0])

        /**
         * Binds an instance of the service of this pass' own, which the system starts a new process
         * for: none that has held another archive is used again, so nothing of that one is left to
         * turn up in this one's files.
         */
        fun bind() {
            val instance = UUID.randomUUID().toString().replace("-", "")
            val bound = try {
                context.bindIsolatedService(Intent(context, RarService::class.java), Context.BIND_AUTO_CREATE, instance, { it.run() }, this)
            } catch (e: RuntimeException) {
                end()
                answer.close()
                throw e
            }
            if (!bound) giveUp()
        }

        /** Asks the process for its one answer; one the system starts in its place, once it died, is asked nothing. */
        @Synchronized
        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            val answer = given ?: return
            given = null
            try {
                answer.use { RarService.ask(service, archive, it, entry) }
            } catch (_: RemoteException) {
                // It died already: with this end of the pipe closed too, the answer ends here.
            }
        }

        override fun onServiceDisconnected(name: ComponentName) = giveUp()
        override fun onBindingDied(name: ComponentName) = giveUp()
        override fun onNullBinding(name: ComponentName) = giveUp()

        /** No answer comes any more: the pipe's reader is told so. */
        @Synchronized
        private fun giveUp() {
            given?.close()
            given = null
        }

        /** The process reads through a copy of this very descriptor, and the two share their place in the file. */
        override fun position(): Long = try {
            Os.lseek(archive.fileDescriptor, 0, OsConstants.SEEK_CUR)
        } catch (_: ErrnoException) {
            0
        }

        /** The system ends an isolated process with no service left in it, and [RarService] itself as it is let go of. */
        @Synchronized
        override fun end() {
            if (ended) return
            ended = true
            // Refused for a binding the system never took.
            runCatching { context.unbindService(this) }
            giveUp()
            archive.close()
        }
    }
}
