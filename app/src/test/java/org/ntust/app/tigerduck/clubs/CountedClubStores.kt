package org.ntust.app.tigerduck.clubs

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.emptyFlow
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

/**
 * The club stores behind a [ClubStores] whose dispatcher is a thread of its own, [THREAD], each
 * store recorded as it is built with the thread that built it: what a test of who builds them,
 * and where, reads.
 */
internal class CountedClubStores(context: Context, server: FakeClubServer) : AutoCloseable {
    private val thread = Executors.newSingleThreadExecutor { Thread(it, THREAD) }

    val io = thread.asCoroutineDispatcher()

    /** Each store built so far, as `<store> on <thread>`, in the order they were built. */
    val built: MutableList<String> = Collections.synchronizedList(mutableListOf())

    val subscriptions = counted("subscriptions") { ClubSubscriptions(context.getSharedPreferences("club_subscriptions", 0), context.getSharedPreferences("club_activities", 0)) }

    val activities = counted("feed") { ClubActivities(context.getSharedPreferences("club_activities", 0), server.api) }

    val directory = counted("directory") {
        ClubDirectory(
            context.getSharedPreferences("club_directory", 0), server.api, { true }, emptyFlow(), CoroutineScope(Dispatchers.Unconfined),
            keywords = { mapOf(9001 to listOf("Grandmasters")) },
        )
    }

    val stores = ClubStores(subscriptions, activities, directory, io)

    /** Holds the stores' thread until the latch counts down: nothing can be built on it meanwhile. */
    fun hold(): CountDownLatch = CountDownLatch(1).also { gate -> thread.execute { gate.await() } }

    private fun <T : Any> counted(name: String, make: () -> T): dagger.Lazy<T> {
        val once = lazy {
            built += "$name on ${Thread.currentThread().name.substringBefore(" @coroutine")}"
            make()
        }
        return dagger.Lazy { once.value }
    }

    override fun close() = io.close()

    companion object {
        const val THREAD = "club-io"
    }
}
