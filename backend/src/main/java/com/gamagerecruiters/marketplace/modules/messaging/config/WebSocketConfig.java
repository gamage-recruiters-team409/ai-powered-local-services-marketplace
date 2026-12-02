package com.gamagerecruiters.marketplace.modules.messaging.config;

import java.util.Arrays;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.config.SimpleBrokerRegistration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;

import com.gamagerecruiters.marketplace.modules.messaging.websocket.WebSocketAuthChannelInterceptor;

/**
 * Configures the raw STOMP-over-WebSocket endpoint at {@code /ws} (no SockJS),
 * preserving SecurityConfig's strict {@code GET /ws} rule.
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer, DisposableBean {

    private final WebSocketAuthChannelInterceptor authChannelInterceptor;
    private final String[] allowedOrigins;
    private final int messageSizeLimitBytes;
    private final int sendBufferSizeLimitBytes;
    private final int sendTimeLimitMs;
    private final long heartbeatServerMs;
    private final long heartbeatClientMs;

    private ThreadPoolTaskScheduler heartbeatTaskScheduler;

    public WebSocketConfig(
            WebSocketAuthChannelInterceptor authChannelInterceptor,
            @Value("${app.websocket.allowed-origins:http://localhost:5173}") String allowedOriginsStr,
            @Value("${app.websocket.message-size-limit-bytes:16384}") int messageSizeLimitBytes,
            @Value("${app.websocket.send-buffer-size-limit-bytes:65536}") int sendBufferSizeLimitBytes,
            @Value("${app.websocket.send-time-limit-ms:10000}") int sendTimeLimitMs,
            @Value("${app.websocket.heartbeat-server-ms:10000}") long heartbeatServerMs,
            @Value("${app.websocket.heartbeat-client-ms:10000}") long heartbeatClientMs
    ) {
        this.authChannelInterceptor = authChannelInterceptor;
        this.allowedOrigins = Arrays.stream(allowedOriginsStr.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toArray(String[]::new);
        this.messageSizeLimitBytes = Math.max(1024, messageSizeLimitBytes);
        this.sendBufferSizeLimitBytes = Math.max(4096, sendBufferSizeLimitBytes);
        this.sendTimeLimitMs = Math.max(1000, sendTimeLimitMs);
        this.heartbeatServerMs = Math.max(0L, heartbeatServerMs);
        this.heartbeatClientMs = Math.max(0L, heartbeatClientMs);
    }

    @Override
    public void registerStompEndpoints(StompEndpointRegistry registry) {
        registry.addEndpoint("/ws")
                .setAllowedOrigins(allowedOrigins);
    }

    @Override
    public void configureMessageBroker(MessageBrokerRegistry registry) {
        SimpleBrokerRegistration broker = registry.enableSimpleBroker("/queue");
        if (heartbeatServerMs > 0 || heartbeatClientMs > 0) {
            ThreadPoolTaskScheduler scheduler = getOrCreateHeartbeatScheduler();
            broker.setTaskScheduler(scheduler);
            broker.setHeartbeatValue(new long[] { heartbeatServerMs, heartbeatClientMs });
        }
        registry.setUserDestinationPrefix("/user");
        registry.setApplicationDestinationPrefixes("/app");
    }

    @Override
    public void configureWebSocketTransport(WebSocketTransportRegistration registry) {
        registry.setMessageSizeLimit(messageSizeLimitBytes);
        registry.setSendBufferSizeLimit(sendBufferSizeLimitBytes);
        registry.setSendTimeLimit(sendTimeLimitMs);
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(authChannelInterceptor);
    }

    @Override
    public void destroy() {
        if (heartbeatTaskScheduler != null) {
            heartbeatTaskScheduler.shutdown();
            heartbeatTaskScheduler = null;
        }
    }

    private synchronized ThreadPoolTaskScheduler getOrCreateHeartbeatScheduler() {
        if (heartbeatTaskScheduler == null) {
            ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();
            scheduler.setPoolSize(1);
            scheduler.setThreadNamePrefix("ws-heartbeat-");
            scheduler.setDaemon(true);
            scheduler.initialize();
            heartbeatTaskScheduler = scheduler;
        }
        return heartbeatTaskScheduler;
    }
}
