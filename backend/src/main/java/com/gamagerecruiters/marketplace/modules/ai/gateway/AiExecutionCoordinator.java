package com.gamagerecruiters.marketplace.modules.ai.gateway;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;

/**
 * Bounded, isolated executor for external AI provider calls.
 * Rejects excess concurrent work immediately (fail-fast) rather than queuing
 * or exhausting ForkJoinPool.commonPool(), and cancels timed-out futures with
 * thread interruption so interruptible HTTP transports abort in-flight I/O.
 */
@Component
public class AiExecutionCoordinator {

    private static final int DEFAULT_MAX_CONCURRENCY = 8;
    private static final ThreadLocal<Long> ACTIVE_TIMEOUT_MS = new ThreadLocal<>();

    private final ThreadPoolExecutor executor;
    private final int maxConcurrency;

    @Autowired
    public AiExecutionCoordinator(
            @Value("${app.ai.execution.max-concurrency:" + DEFAULT_MAX_CONCURRENCY + "}") int maxConcurrency
    ) {
        int boundedConcurrency = Math.max(1, maxConcurrency);
        this.maxConcurrency = boundedConcurrency;
        AtomicInteger threadCounter = new AtomicInteger(1);
        ThreadFactory threadFactory = runnable -> {
            Thread thread = new Thread(runnable, "ai-gateway-worker-" + threadCounter.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
        ThreadPoolExecutor pool = new ThreadPoolExecutor(
                boundedConcurrency,
                boundedConcurrency,
                60L,
                TimeUnit.SECONDS,
                new SynchronousQueue<>(),
                threadFactory,
                new ThreadPoolExecutor.AbortPolicy()
        );
        pool.allowCoreThreadTimeOut(true);
        this.executor = pool;
    }

    public static AiExecutionCoordinator withDefaultConcurrency() {
        return new AiExecutionCoordinator(DEFAULT_MAX_CONCURRENCY);
    }

    public <T> T execute(Duration timeout, Supplier<T> task) {
        Objects.requireNonNull(task, "task must not be null");
        long timeoutMs = timeout == null ? 1L : Math.max(1L, timeout.toMillis());
        Future<T> future;
        try {
            future = executor.submit(() -> {
                ACTIVE_TIMEOUT_MS.set(timeoutMs);
                try {
                    return task.get();
                } finally {
                    ACTIVE_TIMEOUT_MS.remove();
                }
            });
        } catch (RejectedExecutionException saturated) {
            throw new AiGatewayException(
                    AiGatewayErrorCode.UNAVAILABLE,
                    "AI execution capacity is currently saturated",
                    saturated
            );
        }

        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException failure) {
            future.cancel(true);
            throw new AiGatewayException(AiGatewayErrorCode.TIMEOUT, "AI execution timed out", failure);
        } catch (InterruptedException failure) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            throw new AiGatewayException(AiGatewayErrorCode.TIMEOUT, "AI execution interrupted", failure);
        } catch (ExecutionException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof RuntimeException runtimeException) {
                throw runtimeException;
            }
            throw new AiGatewayException(
                    AiGatewayErrorCode.PROVIDER_ERROR,
                    "AI execution failed",
                    cause
            );
        }
    }

    public static long currentTimeoutMs(long defaultTimeoutMs) {
        Long active = ACTIVE_TIMEOUT_MS.get();
        if (active == null || active <= 0) {
            return defaultTimeoutMs;
        }
        return defaultTimeoutMs > 0 ? Math.min(defaultTimeoutMs, active) : active;
    }

    public int getMaxConcurrency() {
        return maxConcurrency;
    }

    public int getActiveCount() {
        return executor.getActiveCount();
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }
}
