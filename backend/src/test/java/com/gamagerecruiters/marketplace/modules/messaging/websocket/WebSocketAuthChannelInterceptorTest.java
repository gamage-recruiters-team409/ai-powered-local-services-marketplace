package com.gamagerecruiters.marketplace.modules.messaging.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;

import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.dto.WebSocketPrincipal;
import com.gamagerecruiters.marketplace.modules.auth.service.AuthService;

class WebSocketAuthChannelInterceptorTest {

    private AuthService authService;
    private MessageChannel channel;
    private WebSocketAuthChannelInterceptor interceptor;

    @BeforeEach
    void setUp() {
        authService = mock(AuthService.class);
        channel = mock(MessageChannel.class);
        interceptor = new WebSocketAuthChannelInterceptor(authService);
    }

    @Test
    void connectWithValidBearerTokenSetsPrincipalNamedByUserId() {
        when(authService.validateAccessToken("valid-jwt"))
                .thenReturn(new WebSocketPrincipal("user-42", Role.PROVIDER));

        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setNativeHeader("Authorization", "Bearer valid-jwt");
        accessor.setLeaveMutable(true);
        Message<byte[]> frame = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        Message<?> result = interceptor.preSend(frame, channel);

        StompHeaderAccessor updated = StompHeaderAccessor.wrap(result);
        assertThat(updated.getUser()).isInstanceOf(StompPrincipal.class);
        assertThat(updated.getUser().getName()).isEqualTo("user-42");
        assertThat(((StompPrincipal) updated.getUser()).role()).isEqualTo(Role.PROVIDER);
        verify(authService).validateAccessToken("valid-jwt");
    }

    @Test
    void stompCommandWithLowercaseAuthorizationHeaderSetsPrincipalEvenOnImmutableAccessor() {
        when(authService.validateAccessToken("valid-jwt"))
                .thenReturn(new WebSocketPrincipal("user-99", Role.CUSTOMER));

        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.STOMP);
        accessor.setNativeHeader("authorization", "Bearer valid-jwt");
        Message<byte[]> frame = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        Message<?> result = interceptor.preSend(frame, channel);

        StompHeaderAccessor updated = StompHeaderAccessor.wrap(result);
        assertThat(updated.getUser()).isNotNull();
        assertThat(updated.getUser().getName()).isEqualTo("user-99");
    }

    @Test
    void connectWithoutBearerTokenIsRejected() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        Message<byte[]> frame = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        assertThatThrownBy(() -> interceptor.preSend(frame, channel))
                .isInstanceOf(BadCredentialsException.class);
        verifyNoInteractions(authService);
    }

    @Test
    void connectWithNonBearerAuthorizationHeaderIsRejected() {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setNativeHeader("Authorization", "Basic abc123");
        Message<byte[]> frame = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        assertThatThrownBy(() -> interceptor.preSend(frame, channel))
                .isInstanceOf(BadCredentialsException.class);
        verifyNoInteractions(authService);
    }

    @Test
    void connectWithInvalidOrExpiredTokenIsRejected() {
        when(authService.validateAccessToken(anyString()))
                .thenThrow(new BadCredentialsException("Expired token"));

        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.CONNECT);
        accessor.setNativeHeader("Authorization", "Bearer expired-jwt");
        Message<byte[]> frame = MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());

        assertThatThrownBy(() -> interceptor.preSend(frame, channel))
                .isInstanceOf(BadCredentialsException.class);
    }

    @Test
    void subscribeAllowsUserMessagesAndNotificationsQueues() {
        StompPrincipal user = new StompPrincipal("user-1", Role.CUSTOMER);

        Message<byte[]> messagesSub = subscribeFrame("/user/queue/messages", user);
        Message<byte[]> notificationsSub = subscribeFrame("/user/queue/notifications", user);

        assertThat(interceptor.preSend(messagesSub, channel)).isSameAs(messagesSub);
        assertThat(interceptor.preSend(notificationsSub, channel)).isSameAs(notificationsSub);
    }

    @Test
    void subscribeRejectsUnauthenticatedSession() {
        Message<byte[]> frame = subscribeFrame("/user/queue/messages", null);

        assertThatThrownBy(() -> interceptor.preSend(frame, channel))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void subscribeRejectsOtherUsersQueuesAndNonUserTopics() {
        StompPrincipal user = new StompPrincipal("user-1", Role.CUSTOMER);

        assertThatThrownBy(() -> interceptor.preSend(subscribeFrame("/user/user-2/queue/messages", user), channel))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> interceptor.preSend(subscribeFrame("/queue/messages", user), channel))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> interceptor.preSend(subscribeFrame("/topic/messages", user), channel))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> interceptor.preSend(subscribeFrame("/user/queue/other", user), channel))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> interceptor.preSend(subscribeFrame(null, user), channel))
                .isInstanceOf(AccessDeniedException.class);
    }

    @Test
    void clientSendIsRejectedForServerAndBroadcastDestinations() {
        StompPrincipal user = new StompPrincipal("user-1", Role.PROVIDER);

        assertThatThrownBy(() -> interceptor.preSend(sendFrame("/app/messages", user), channel))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> interceptor.preSend(sendFrame("/topic/broadcast", user), channel))
                .isInstanceOf(AccessDeniedException.class);
        assertThatThrownBy(() -> interceptor.preSend(sendFrame("/user/queue/messages", user), channel))
                .isInstanceOf(AccessDeniedException.class);
    }

    private static Message<byte[]> subscribeFrame(String destination, StompPrincipal user) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE);
        if (destination != null) {
            accessor.setDestination(destination);
        }
        if (user != null) {
            accessor.setUser(user);
        }
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }

    private static Message<byte[]> sendFrame(String destination, StompPrincipal user) {
        StompHeaderAccessor accessor = StompHeaderAccessor.create(StompCommand.SEND);
        accessor.setDestination(destination);
        accessor.setUser(user);
        return MessageBuilder.createMessage(new byte[0], accessor.getMessageHeaders());
    }
}
