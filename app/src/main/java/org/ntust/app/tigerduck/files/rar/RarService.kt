package org.ntust.app.tigerduck.files.rar

import android.app.Service
import android.content.Intent
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.Os
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * The process a RAR archive is read in: isolated (`android:isolatedProcess`), so it has neither the
 * app's files nor its permissions, no network, and no account. It is handed one archive, already
 * open and read-only, and a pipe to answer through ([RarServing]), and is gone once it is let go of.
 * [org.ntust.app.tigerduck.TigerDuckApp] starts nothing in it.
 */
class RarService : Service() {
    private val asked = AtomicBoolean()

    private val binder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code != READ) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(INTERFACE)
            val archive = ParcelFileDescriptor.CREATOR.createFromParcel(data)
            val answer = ParcelFileDescriptor.CREATOR.createFromParcel(data)
            val entry = data.readInt().takeIf { it >= 0 }
            thread(name = "rar") {
                archive.use {
                    ParcelFileDescriptor.AutoCloseOutputStream(answer).use { out ->
                        // One archive for one process: what this one held may still be in its memory.
                        if (!asked.getAndSet(true)) RarServing.answer({ LibarchiveReader(archive) }, entry, RarStart.isSolid(head(archive)), out)
                    }
                }
            }
            return true
        }
    }

    override fun onCreate() {
        super.onCreate()
        // The manifest's doing: should it ever be undone, nothing is read at all.
        check(Process.isIsolated()) { "Not isolated" }
        // An error nothing here catches is one more archive that can't be read: left to the system, it would
        // be a crash of the app, to report and to tell the student of. What it was is in the log by then.
        Thread.setDefaultUncaughtExceptionHandler { _, _ -> Process.killProcess(Process.myPid()) }
    }

    /** The archive's first bytes, read without moving its place. */
    private fun head(archive: ParcelFileDescriptor): ByteArray {
        val head = ByteArray(HEAD_BYTES)
        return head.copyOf(maxOf(Os.pread(archive.fileDescriptor, head, 0, head.size, 0), 0))
    }

    override fun onBind(intent: Intent): IBinder = binder

    /** Let go of: whatever is still being read, even in an endless loop, ends with the process. */
    override fun onDestroy() {
        Process.killProcess(Process.myPid())
    }

    companion object {
        private const val INTERFACE = "org.ntust.app.tigerduck.files.rar.RarService"
        private const val READ = IBinder.FIRST_CALL_TRANSACTION
        private const val HEAD_BYTES = 64

        /**
         * Hands [service] the [archive] to read and the pipe it writes its [answer] to, for the
         * listing or for [entry], and waits for none of it. Nothing comes back but through the pipe.
         */
        fun ask(service: IBinder, archive: ParcelFileDescriptor, answer: ParcelFileDescriptor, entry: Int?) {
            val data = Parcel.obtain()
            try {
                data.writeInterfaceToken(INTERFACE)
                archive.writeToParcel(data, 0)
                answer.writeToParcel(data, 0)
                data.writeInt(entry ?: -1)
                val _ = service.transact(READ, data, null, IBinder.FLAG_ONEWAY)
            } finally {
                data.recycle()
            }
        }
    }
}
