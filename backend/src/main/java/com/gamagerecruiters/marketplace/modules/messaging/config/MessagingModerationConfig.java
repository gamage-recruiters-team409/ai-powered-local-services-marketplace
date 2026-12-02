package com.gamagerecruiters.marketplace.modules.messaging.config;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.gamagerecruiters.marketplace.modules.messaging.service.ModerationService;
import com.gamagerecruiters.marketplace.modules.messaging.service.NoOpModerationService;

@Configuration
public class MessagingModerationConfig {

    private static final AtomicInteger THREAD_SEQUENCE = new AtomicInteger();

    @Bean(name = "messageModerationExecutor")
    public Executor messageModerationExecutor() {
        return new ThreadPoolExecutor(
                1,
                2,
                30L,
                TimeUnit.SECONDS,
                new ArrayBlockingQueue<>(500),
                runnable -> {
                    Thread thread = new Thread(runnable, "message-moderation-" + THREAD_SEQUENCE.incrementAndGet());
                    thread.setDaemon(true);
                    return thread;
                },
                new ThreadPoolExecutor.AbortPolicy()
        );
    }

    @Bean(name = "messageModerationHookService")
    @ConditionalOnMissingBean(ModerationService.class)
    public ModerationService messageModerationHookService() {
        return new NoOpModerationService();
    }
}
