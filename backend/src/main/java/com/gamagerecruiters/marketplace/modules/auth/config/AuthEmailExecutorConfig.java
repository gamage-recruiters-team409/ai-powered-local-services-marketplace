package com.gamagerecruiters.marketplace.modules.auth.config;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Dedicated bounded executor for asynchronous password-reset emails.
 * Isolates password-reset traffic from notification emails and the JVM common pool.
 */
@Configuration
public class AuthEmailExecutorConfig {

    @Bean(name = "authEmailExecutor", destroyMethod = "shutdown")
    public Executor authEmailExecutor() {
        AtomicInteger threadSequence = new AtomicInteger(1);
        ThreadFactory threadFactory = runnable -> {
            Thread thread = new Thread(runnable, "auth-email-" + threadSequence.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };

        return new ThreadPoolExecutor(
                2,
                2,
                0L,
                TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(200),
                threadFactory,
                new ThreadPoolExecutor.AbortPolicy()
        );
    }
}
