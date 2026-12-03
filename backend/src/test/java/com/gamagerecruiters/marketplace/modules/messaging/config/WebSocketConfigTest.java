package com.gamagerecruiters.marketplace.modules.messaging.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.messaging.simp.config.SimpleBrokerRegistration;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.StompWebSocketEndpointRegistration;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;

import com.gamagerecruiters.marketplace.modules.messaging.websocket.WebSocketAuthChannelInterceptor;

class WebSocketConfigTest {

    @Test
    void registersRawWsEndpointWithAllowedOriginsWithoutSockJs() {
        WebSocketAuthChannelInterceptor interceptor = mock(WebSocketAuthChannelInterceptor.class);
        WebSocketConfig config = new WebSocketConfig(
                interceptor, "http://localhost:5173, https://app.example.com", 16384, 65536, 10000, 10000, 10000);

        StompEndpointRegistry registry = mock(StompEndpointRegistry.class);
        StompWebSocketEndpointRegistration registration = mock(StompWebSocketEndpointRegistration.class);
        when(registry.addEndpoint("/ws")).thenReturn(registration);
        when(registration.setAllowedOrigins(any(String[].class))).thenReturn(registration);

        config.registerStompEndpoints(registry);

        verify(registry).addEndpoint("/ws");
        verify(registration).setAllowedOrigins("http://localhost:5173", "https://app.example.com");
        verify(registration, org.mockito.Mockito.never()).withSockJS();
        config.destroy();
    }

    @Test
    void configuresSimpleBrokerHeartbeatsTransportLimitsAndInterceptor() {
        WebSocketAuthChannelInterceptor interceptor = mock(WebSocketAuthChannelInterceptor.class);
        WebSocketConfig config = new WebSocketConfig(
                interceptor, "http://localhost:5173", 16384, 65536, 10000, 10000, 10000);

        MessageBrokerRegistry brokerRegistry = mock(MessageBrokerRegistry.class);
        SimpleBrokerRegistration simpleBroker = mock(SimpleBrokerRegistration.class);
        when(brokerRegistry.enableSimpleBroker("/queue")).thenReturn(simpleBroker);
        when(simpleBroker.setTaskScheduler(any())).thenReturn(simpleBroker);
        when(simpleBroker.setHeartbeatValue(any())).thenReturn(simpleBroker);

        config.configureMessageBroker(brokerRegistry);

        ArgumentCaptor<TaskScheduler> schedulerCaptor = ArgumentCaptor.forClass(TaskScheduler.class);
        verify(simpleBroker).setTaskScheduler(schedulerCaptor.capture());
        assertThat(schedulerCaptor.getValue()).isNotNull();
        verify(simpleBroker).setHeartbeatValue(new long[] { 10000L, 10000L });
        verify(brokerRegistry).setUserDestinationPrefix("/user");
        verify(brokerRegistry).setApplicationDestinationPrefixes("/app");

        WebSocketTransportRegistration transport = mock(WebSocketTransportRegistration.class);
        when(transport.setMessageSizeLimit(16384)).thenReturn(transport);
        when(transport.setSendBufferSizeLimit(65536)).thenReturn(transport);
        when(transport.setSendTimeLimit(10000)).thenReturn(transport);
        config.configureWebSocketTransport(transport);
        verify(transport).setMessageSizeLimit(16384);
        verify(transport).setSendBufferSizeLimit(65536);
        verify(transport).setSendTimeLimit(10000);

        ChannelRegistration inbound = mock(ChannelRegistration.class);
        config.configureClientInboundChannel(inbound);
        verify(inbound).interceptors(interceptor);

        config.destroy();
    }
}
