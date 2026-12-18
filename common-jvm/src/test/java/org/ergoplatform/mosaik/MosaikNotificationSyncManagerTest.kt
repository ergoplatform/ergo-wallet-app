package org.ergoplatform.mosaik

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.ergoplatform.TestStringProvider
import org.ergoplatform.persistance.IAppDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class MosaikNotificationSyncManagerTest {

    @Test
    fun startUpdateMosaikNotificationsResetsFlagOnFailure() {
        runBlocking {
            val attempts = AtomicInteger(0)
            val secondAttemptCompleted = CountDownLatch(1)

            val mosaikDb = mock<MosaikDbProvider>()
            whenever(mosaikDb.getAllAppFavoritesByLastVisited()).doAnswer {
                val attempt = attempts.incrementAndGet()
                if (attempt == 1) {
                    flow { throw RuntimeException("simulated db error") }
                } else {
                    flow {
                        secondAttemptCompleted.countDown()
                        emit(emptyList())
                    }
                }
            }

            val database = mock<IAppDatabase>()
            whenever(database.mosaikDbProvider).thenReturn(mosaikDb)

            MosaikNotificationSyncManager.startUpdateMosaikNotifications(database, TestStringProvider())

            for (i in 1..50) {
                if (!MosaikNotificationSyncManager.refreshingNotifications.value && attempts.get() >= 1) {
                    break
                }
                delay(20)
            }

            assertFalse(MosaikNotificationSyncManager.refreshingNotifications.value)
            assertEquals(1, attempts.get())

            // A subsequent update must not be permanently blocked by a stuck refreshingNotifications flag
            MosaikNotificationSyncManager.startUpdateMosaikNotifications(database, TestStringProvider())
            assertTrue(secondAttemptCompleted.await(5, TimeUnit.SECONDS))

            for (i in 1..50) {
                if (!MosaikNotificationSyncManager.refreshingNotifications.value) break
                delay(20)
            }
            assertFalse(MosaikNotificationSyncManager.refreshingNotifications.value)
            assertEquals(2, attempts.get())
        }
    }

    @Test
    fun mosaikGuidManagerIsThreadSafeUnderConcurrentAccess() {
        val mosaikDb = mock<MosaikDbProvider>()
        runBlocking {
            whenever(mosaikDb.getMosaikHostInfo(any())).thenReturn(null)
        }
        val database = mock<IAppDatabase>()
        whenever(database.mosaikDbProvider).thenReturn(mosaikDb)

        val guidManager = MosaikGuidManager().apply {
            appDatabase = database
        }

        val threads = 16
        val pool = Executors.newFixedThreadPool(threads)
        val startLatch = CountDownLatch(1)
        try {
            val sharedFutures = (0 until threads).map { idx ->
                pool.submit(Callable {
                    startLatch.await(5, TimeUnit.SECONDS)
                    val shared = guidManager.getGuidForHost("shared.example.com")
                    val unique = guidManager.getGuidForHost("host-$idx.example.com")
                    Pair(shared, unique)
                })
            }
            startLatch.countDown()

            val results = sharedFutures.map { it.get(10, TimeUnit.SECONDS) }
            val sharedGuids = results.map { it.first }.toSet()
            assertEquals(1, sharedGuids.size)
            assertEquals(threads, results.map { it.second }.toSet().size)
        } finally {
            pool.shutdownNow()
        }
    }
}
