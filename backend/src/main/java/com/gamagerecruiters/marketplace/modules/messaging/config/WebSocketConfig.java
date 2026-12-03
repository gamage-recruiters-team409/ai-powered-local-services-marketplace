package com.gamagerecruiters.marketplace.modules.messaging.config;

import java.util.Arrays;

import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.config.SimpleBrokerRegistration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;
import org.springframework.web.socket.handler.WebSocketHandlerDecorator;

import com.gamagerecruiters.marketplace.modules.messaging.websocket.WebSocketAuthChannelInterceptor;
import com.gamagerecruiters.marketplace.modules.messaging.websocket.WebSocketOutboundAuthChannelInterceptor;
import com.gamagerecruiters.marketplace.modules.messaging.websocket.WebSocketSessionRegistry;

/**
 * Configures the raw STOMP-over-WebSocket endpoint at {@code /ws} (no SockJS),
 * preserving SecurityConfig's strict {@code GET /ws} rule.
 */
@Configuration
@EnableWebSocketMessageBroker
public class WebSocketConfig implements WebSocketMessageBrokerConfigurer, DisposableBean {

    private final WebSocketAuthChannelInterceptor authChannelInterceptor;
    private final WebSocketOutboundAuthChannelInterceptor outboundAuthChannelInterceptor;
    private final WebSocketSessionRegistry sessionRegistry;
    private final String[] allowedOrigins;
    private final int messageSizeLimitBytes;
    private final int sendBufferSizeLimitBytes;
    private final int sendTimeLimitMs;
    private final long heartbeatServerMs;
    private final long heartbeatClientMs;

    private ThreadPoolTaskScheduler heartbeatTaskScheduler;

    public WebSocketConfig(
            WebSocketAuthChannelInterceptor authChannelInterceptor,
            String allowedOriginsStr,
            int messageSizeLimitBytes,
            int sendBufferSizeLimitBytes,
            int sendTimeLimitMs,
            long heartbeatServerMs,
            long heartbeatClientMs
    ) {
        this(
                authChannelInterceptor,
                null,
                null,
                allowedOriginsStr,
                messageSizeLimitBytes,
                sendBufferSizeLimitBytes,
                sendTimeLimitMs,
                heartbeatServerMs,
                heartbeatClientMs
        );
    }

    @Autowired
    public WebSocketConfig(
            WebSocketAuthChannelInterceptor authChannelInterceptor,
            WebSocketOutboundAuthChannelInterceptor outboundAuthChannelInterceptor,
            WebSocketSessionRegistry sessionRegistry,
            @Value("${app.websocket.allowed-origins:http://localhost:5173}") String allowedOriginsStr,
            @Value("${app.websocket.message-size-limit-bytes:16384}") int messageSizeLimitBytes,
            @Value("${app.websocket.send-buffer-size-limit-bytes:65536}") int sendBufferSizeLimitBytes,
            @Value("${app.websocket.send-time-limit-ms:10000}") int sendTimeLimitMs,
            @Value("${app.websocket.heartbeat-server-ms:10000}") long heartbeatServerMs,
            @Value("${app.websocket.heartbeat-client-ms:10000}") long heartbeatClientMs
    ) {
        this.authChannelInterceptor = authChannelInterceptor;
        this.outboundAuthChannelInterceptor = outboundAuthChannelInterceptor;
        this.sessionRegistry = sessionRegistry;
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
        if (sessionRegistry != null) {
            registry.addDecoratorFactory(delegate -> new SessionTrackingHandlerDecorator(delegate, sessionRegistry));
        }
    }

    @Override
    public void configureClientInboundChannel(ChannelRegistration registration) {
        registration.interceptors(authChannelInterceptor);
    }

    @Override
    public void configureClientOutboundChannel(ChannelRegistration registration) {
        if (outboundAuthChannelInterceptor != null) {
            registration.interceptors(outboundAuthChannelInterceptor);
        }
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

    private static final class SessionTrackingHandlerDecorator extends WebSocketHandlerDecorator {

        private final WebSocketSessionRegistry sessionRegistry;

        private SessionTrackingHandlerDecorator(
                WebSocketHandler delegate,
                WebSocketSessionRegistry sessionRegistry
        ) {
            super(delegate);
            this.sessionRegistry = sessionRegistry;
        }

        @Override
        public void afterConnectionEstablished(WebSocketSession session) throws Exception {
            sessionRegistry.registerTransportSession(session);
            super.afterConnectionEstablished(session);
        }

        @Override
        public void afterConnectionClosed(WebSocketSession session, CloseStatus closeStatus) throws Exception {
            if (session != null) {
                sessionRegistry.removeSession(session.getId());
            }
            super.afterConnectionClosed(session, closeStatus);
        }
    }
}
