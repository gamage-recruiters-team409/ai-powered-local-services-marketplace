package com.gamagerecruiters.marketplace.modules.messaging.controller;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.exception.GlobalExceptionHandler;
import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.config.SecurityConfig;
import com.gamagerecruiters.marketplace.modules.admin.service.AdminAccessPolicyService;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.security.CustomAccessDeniedHandler;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationEntryPoint;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationFilter;
import com.gamagerecruiters.marketplace.modules.auth.service.TokenService;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ConversationLookupResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ConversationPageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ConversationResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessageAttachmentDeliveryResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessagePageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessagePollingResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.StartConversationRequest;
import com.gamagerecruiters.marketplace.modules.messaging.dto.StartConversationResponse;
import com.gamagerecruiters.marketplace.modules.messaging.service.MessageService;

@WebMvcTest(MessagingController.class)
@Import({
        SecurityConfig.class,
        JwtAuthenticationFilter.class,
        JwtAuthenticationEntryPoint.class,
        CustomAccessDeniedHandler.class,
        GlobalExceptionHandler.class,
        AdminAccessPolicyService.class
})
@ActiveProfiles("test")
class MessagingControllerAccessTest {

    private static final String MESSAGES = "/api/v1/bookings/booking-1/messages";
    private static final String CONVERSATIONS = "/api/v1/conversations";
    private static final String REPORT = "/api/v1/messages/message-1/report";
    private static final Instant POLLING_CURSOR = Instant.parse("2026-11-20T08:30:00Z");

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private TokenService tokenService;

    @MockitoBean
    private UserInternalService userInternalService;

    @MockitoBean
    private MessageService messageService;

    private String bearer(Role role) {
        String token = "token-" + role.name();
        String userId = "user-" + role.name();
        when(tokenService.validateToken(token)).thenReturn(true);
        when(tokenService.getUserIdFromToken(token)).thenReturn(userId);
        when(tokenService.getRoleFromToken(token)).thenReturn(role);
        User user = new User();
        user.setId(userId);
        user.setEmail(userId + "@test.local");
        user.setRole(role);
        user.setStatus(UserStatus.ACTIVE);
        when(userInternalService.getById(userId)).thenReturn(user);
        return "Bearer " + token;
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"CUSTOMER", "PROVIDER"})
    void customerAndProviderCanListConversations(Role role) throws Exception {
        when(messageService.listConversations(0, 20))
                .thenReturn(new ConversationPageResponse(List.of(), 0, 20, 0, 0));

        mockMvc.perform(get(CONVERSATIONS).header("Authorization", bearer(role)))
                .andExpect(status().isOk());
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"CUSTOMER", "PROVIDER"})
    void customerAndProviderCanListAndSendMessages(Role role) throws Exception {
        when(messageService.listMessages("booking-1", 0, 20))
                .thenReturn(new MessagePageResponse(List.of(), 0, 20, 0, 0));
        when(messageService.sendMessage("booking-1", "Hello"))
                .thenReturn(new MessageResponse("message-1", "conversation-1", "sender-1",
                        "Hello", com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus.VISIBLE,
                        java.time.Instant.parse("2026-11-19T10:00:00Z")));

        mockMvc.perform(get(MESSAGES).header("Authorization", bearer(role)))
                .andExpect(status().isOk());
        mockMvc.perform(post(MESSAGES).header("Authorization", bearer(role))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"Hello\"}"))
                .andExpect(status().isCreated());
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"CUSTOMER", "PROVIDER"})
    void customerAndProviderCanPollMessages(Role role) throws Exception {
        when(messageService.listMessagesSince("booking-1", POLLING_CURSOR, "cursor-1"))
                .thenReturn(pollingResponse());

        mockMvc.perform(get(MESSAGES).param("since", POLLING_CURSOR.toString()).param("afterId", "cursor-1")
                        .header("Authorization", bearer(role)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.hasMore").value(false))
                .andExpect(jsonPath("$.nextSince").value(POLLING_CURSOR.toString()))
                .andExpect(jsonPath("$.nextMessageId").value("cursor-2"));

        verify(messageService).listMessagesSince("booking-1", POLLING_CURSOR, "cursor-1");
    }

    @Test
    void guestGetsUnauthorizedAndServiceIsNotCalled() throws Exception {
        mockMvc.perform(get(CONVERSATIONS)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(MESSAGES)).andExpect(status().isUnauthorized());
        mockMvc.perform(get(MESSAGES).param("since", POLLING_CURSOR.toString())).andExpect(status().isUnauthorized());
        mockMvc.perform(post(MESSAGES).contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"Hello\"}"))
                .andExpect(status().isUnauthorized());
        verifyNoInteractions(messageService);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"SUPER_ADMIN", "ADMIN", "SUPPORT_ADMIN", "MODERATOR", "FINANCE_ADMIN"})
    void adminRolesAreForbiddenOnAllThreeEndpoints(Role role) throws Exception {
        String auth = bearer(role);

        mockMvc.perform(get(CONVERSATIONS).header("Authorization", auth)).andExpect(status().isForbidden());
        mockMvc.perform(get(MESSAGES).header("Authorization", auth)).andExpect(status().isForbidden());
        mockMvc.perform(get(MESSAGES).param("since", POLLING_CURSOR.toString()).header("Authorization", auth))
                .andExpect(status().isForbidden());
        mockMvc.perform(post(MESSAGES).header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"Hello\"}"))
                .andExpect(status().isForbidden());
        verifyNoInteractions(messageService);
    }

    @Test
    void invalidSinceReturns400AndServiceIsNotCalled() throws Exception {
        mockMvc.perform(get(MESSAGES).param("since", "not-a-time")
                        .header("Authorization", bearer(Role.CUSTOMER)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_SINCE"));
        verifyNoInteractions(messageService);
    }

    @Test
    void afterIdWithoutSinceReturns400AndServiceIsNotCalled() throws Exception {
        mockMvc.perform(get(MESSAGES).param("afterId", "cursor-1")
                        .header("Authorization", bearer(Role.CUSTOMER)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_CURSOR"));
        verifyNoInteractions(messageService);
    }

    @Test
    void afterIdOverSixtyFourCharactersReturns400AndServiceIsNotCalled() throws Exception {
        mockMvc.perform(get(MESSAGES).param("since", POLLING_CURSOR.toString()).param("afterId", "x".repeat(65))
                        .header("Authorization", bearer(Role.CUSTOMER)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_CURSOR"));
        verifyNoInteractions(messageService);
    }

    @Test
    void invalidPageReturns400AndServiceIsNotCalled() throws Exception {
        mockMvc.perform(get(MESSAGES).param("page", "abc")
                        .header("Authorization", bearer(Role.CUSTOMER)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_PAGINATION"));
        verifyNoInteractions(messageService);
    }

    @Test
    void invalidSizeReturns400AndServiceIsNotCalled() throws Exception {
        mockMvc.perform(get(MESSAGES).param("size", "abc")
                        .header("Authorization", bearer(Role.PROVIDER)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("INVALID_PAGINATION"));
        verifyNoInteractions(messageService);
    }

    @Test
    void rateLimitAndSpamExceptionsReturn429And422StandardErrorBodies() throws Exception {
        String auth = bearer(Role.CUSTOMER);
        when(messageService.sendMessage("booking-1", "Hello"))
                .thenThrow(new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                        "MESSAGE_RATE_LIMITED", "Too many messages sent. Please retry after 42 seconds."))
                .thenThrow(new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                        "MESSAGE_SPAM_REPEATED", "Message rejected by safety rules."));

        mockMvc.perform(post(MESSAGES).header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"Hello\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.status").value(429))
                .andExpect(jsonPath("$.error").value("MESSAGE_RATE_LIMITED"))
                .andExpect(jsonPath("$.message").value("Too many messages sent. Please retry after 42 seconds."));

        mockMvc.perform(post(MESSAGES).header("Authorization", auth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"Hello\"}"))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(jsonPath("$.status").value(422))
                .andExpect(jsonPath("$.error").value("MESSAGE_SPAM_REPEATED"));
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"CUSTOMER", "PROVIDER"})
    void report1Ok(Role role) throws Exception {
        mockMvc.perform(post(REPORT).header("Authorization", bearer(role)))
                .andExpect(status().isNoContent());

        verify(messageService).reportMessage("message-1");
    }

    @Test
    void report2Guest() throws Exception {
        mockMvc.perform(post(REPORT)).andExpect(status().isUnauthorized());

        verifyNoInteractions(messageService);
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"SUPER_ADMIN", "ADMIN", "SUPPORT_ADMIN", "MODERATOR", "FINANCE_ADMIN"})
    void report3Admin(Role role) throws Exception {
        mockMvc.perform(post(REPORT).header("Authorization", bearer(role)))
                .andExpect(status().isForbidden());

        verifyNoInteractions(messageService);
    }

    @Test
    void report4Forbid() throws Exception {
        doThrow(new AccessDeniedException("Access denied: user is not a participant in this conversation"))
                .when(messageService).reportMessage("message-1");

        mockMvc.perform(post(REPORT).header("Authorization", bearer(Role.CUSTOMER)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("ACCESS_DENIED"));
    }

    @Test
    void report5Missing() throws Exception {
        doThrow(new ResourceNotFoundException("MESSAGE_NOT_FOUND", "Message not found"))
                .when(messageService).reportMessage("message-1");

        mockMvc.perform(post(REPORT).header("Authorization", bearer(Role.PROVIDER)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("MESSAGE_NOT_FOUND"));
    }

    @Test
    void lookupPreBookingAllowsCustomerAndBlocksProviderOrGuest() throws Exception {
        when(messageService.lookupExistingConversation("listing-1", null))
                .thenReturn(new ConversationLookupResponse(false, null));

        mockMvc.perform(get(CONVERSATIONS + "/lookup")
                        .param("listingId", "listing-1")
                        .header("Authorization", bearer(Role.CUSTOMER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.exists").value(false));

        mockMvc.perform(get(CONVERSATIONS + "/lookup").param("listingId", "listing-1")
                        .header("Authorization", bearer(Role.PROVIDER)))
                .andExpect(status().isForbidden());

        mockMvc.perform(get(CONVERSATIONS + "/lookup").param("listingId", "listing-1"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void startConversationAndConversationIdEndpointsAndAttachmentUploadHonorRolesAndAuth() throws Exception {
        ConversationResponse conv = new ConversationResponse("conv-1", null, "cust-1", "prov-1", POLLING_CURSOR, POLLING_CURSOR);
        MessageResponse msg = new MessageResponse("m-1", "conv-1", "cust-1", "Hi", MessageStatus.VISIBLE, POLLING_CURSOR);
        when(messageService.startConversation(new StartConversationRequest(null, "listing-1", null, "Hi")))
                .thenReturn(new StartConversationResponse(conv, msg));
        when(messageService.startConversationWithAttachment(
                org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.eq("listing-1"),
                org.mockito.ArgumentMatchers.isNull(),
                org.mockito.ArgumentMatchers.eq("Hello photo"),
                org.mockito.ArgumentMatchers.any()))
                .thenReturn(new StartConversationResponse(conv, msg));
        when(messageService.getConversation("conv-1")).thenReturn(conv);
        when(messageService.listConversationMessages("conv-1", 0, 20))
                .thenReturn(new MessagePageResponse(List.of(msg), 0, 20, 1, 1));
        when(messageService.listConversationMessagesSince("conv-1", POLLING_CURSOR, "cursor-1"))
                .thenReturn(pollingResponse());
        when(messageService.sendConversationMessage("conv-1", "Reply")).thenReturn(msg);
        when(messageService.sendConversationMessageWithAttachment(
                org.mockito.ArgumentMatchers.eq("conv-1"),
                org.mockito.ArgumentMatchers.eq("Cap"),
                org.mockito.ArgumentMatchers.any()))
                .thenReturn(msg);
        when(messageService.sendMessageWithAttachment(
                org.mockito.ArgumentMatchers.eq("booking-1"),
                org.mockito.ArgumentMatchers.eq("Cap"),
                org.mockito.ArgumentMatchers.any()))
                .thenReturn(msg);

        String customerAuth = bearer(Role.CUSTOMER);
        String providerAuth = bearer(Role.PROVIDER);

        mockMvc.perform(post(CONVERSATIONS)
                        .header("Authorization", customerAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"listingId\":\"listing-1\",\"body\":\"Hi\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.conversation.id").value("conv-1"));

        MockMultipartFile file = new MockMultipartFile(
                "file", "photo.jpg", "image/jpeg", new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF});

        mockMvc.perform(multipart(CONVERSATIONS)
                        .file(file)
                        .param("listingId", "listing-1")
                        .param("body", "Hello photo")
                        .header("Authorization", customerAuth))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.message.id").value("m-1"));

        mockMvc.perform(get(CONVERSATIONS + "/conv-1").header("Authorization", providerAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value("conv-1"));

        mockMvc.perform(get(CONVERSATIONS + "/conv-1/messages").header("Authorization", customerAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.content[0].id").value("m-1"));

        mockMvc.perform(get(CONVERSATIONS + "/conv-1/messages")
                        .param("since", POLLING_CURSOR.toString())
                        .param("afterId", "cursor-1")
                        .header("Authorization", providerAuth))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.nextMessageId").value("cursor-2"));

        mockMvc.perform(post(CONVERSATIONS + "/conv-1/messages")
                        .header("Authorization", customerAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"Reply\"}"))
                .andExpect(status().isCreated());

        mockMvc.perform(multipart(CONVERSATIONS + "/conv-1/messages/attachments")
                        .file(file)
                        .param("body", "Cap")
                        .header("Authorization", providerAuth))
                .andExpect(status().isCreated());

        mockMvc.perform(multipart(MESSAGES + "/attachments")
                        .file(file)
                        .param("body", "Cap")
                        .header("Authorization", customerAuth))
                .andExpect(status().isCreated());

        // Guest is unauthorized (401) and admin role is forbidden (403)
        mockMvc.perform(get(CONVERSATIONS + "/conv-1")).andExpect(status().isUnauthorized());
        mockMvc.perform(get(CONVERSATIONS + "/conv-1/messages")).andExpect(status().isUnauthorized());
        mockMvc.perform(post(CONVERSATIONS + "/conv-1/messages")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"body\":\"Hi\"}"))
                .andExpect(status().isUnauthorized());

        String adminAuth = bearer(Role.MODERATOR);
        mockMvc.perform(post(CONVERSATIONS)
                        .header("Authorization", adminAuth)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"listingId\":\"listing-1\",\"body\":\"Hi\"}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(CONVERSATIONS + "/conv-1").header("Authorization", adminAuth))
                .andExpect(status().isForbidden());
        mockMvc.perform(multipart(MESSAGES + "/attachments")
                        .file(file)
                        .header("Authorization", adminAuth))
                .andExpect(status().isForbidden());
    }

    @Test
    void attachmentDeliveryRequiresAuthReturns403ForNonParticipantAnd200ForParticipant() throws Exception {
        String path = "/api/v1/messages/message-1/attachments/att-1";

        mockMvc.perform(get(path)).andExpect(status().isUnauthorized());

        when(messageService.getAttachmentDeliveryUrl("message-1", "att-1"))
                .thenThrow(new AccessDeniedException("Access denied: user is not a participant in this conversation"));
        mockMvc.perform(get(path).header("Authorization", bearer(Role.CUSTOMER)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("ACCESS_DENIED"));

        org.mockito.Mockito.doReturn(new MessageAttachmentDeliveryResponse(
                        "https://res.cloudinary.com/demo/image/authenticated/upload/signed",
                        POLLING_CURSOR.plusSeconds(300),
                        "image/jpeg",
                        "Image attachment.jpg")).when(messageService).getAttachmentDeliveryUrl("message-1", "att-1");
        mockMvc.perform(get(path).header("Authorization", bearer(Role.PROVIDER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.url").value("https://res.cloudinary.com/demo/image/authenticated/upload/signed"))
                .andExpect(jsonPath("$.contentType").value("image/jpeg"))
                .andExpect(jsonPath("$.fileName").value("Image attachment.jpg"));

        verify(messageService, org.mockito.Mockito.times(2))
                .getAttachmentDeliveryUrl("message-1", "att-1");
    }

    private static MessagePollingResponse pollingResponse() {
        return new MessagePollingResponse(List.of(), 100, 1, 1, false, POLLING_CURSOR, "cursor-2");
    }
}
