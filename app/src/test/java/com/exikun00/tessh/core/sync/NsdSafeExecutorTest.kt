package com.exikun00.tessh.core.sync

import com.exikun00.tessh.core.sync.network.SafeCancellableExecutor
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.concurrent.Executor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicInteger

class NsdSafeExecutorTest {

    @Test
    fun `SafeCancellableExecutor runs tasks while active and ignores late callbacks after deactivate`() {
        val executed = AtomicInteger(0)
        val directDelegate = Executor { it.run() }
        val executor = SafeCancellableExecutor(directDelegate)

        executor.execute { executed.incrementAndGet() }
        assertEquals(1, executed.get())

        executor.deactivate()

        // Simulates Android 14+ NsdManager dispatching onServiceInfoCallbackUnregistered() after awaitClose
        executor.execute { executed.incrementAndGet() }
        assertEquals(1, executed.get())
    }

    @Test
    fun `SafeCancellableExecutor swallows delegate RejectedExecutionException instead of crashing NsdManager thread`() {
        val throwingDelegate = Executor { throw RejectedExecutionException("pool closed") }
        val executor = SafeCancellableExecutor(throwingDelegate)

        // Must never propagate RejectedExecutionException to Android's NsdManager HandlerThread
        executor.execute { }
        executor.deactivate()
        executor.execute { }
    }
}
