package com.gamagerecruiters.marketplace.modules.messaging.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executor;

import org.bson.types.ObjectId;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.mongodb.core.FindAndModifyOptions;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.data.support.PageableExecutionUtils;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.exception.ResourceConflictException;
import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.modules.admin.service.AdminAccessPolicyService;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingFacade;
import com.gamagerecruiters.marketplace.modules.listing.domain.ListingStatus;
import com.gamagerecruiters.marketplace.modules.listing.dto.ListingResponse;
import com.gamagerecruiters.marketplace.modules.listing.service.ListingService;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Conversation;
import com.gamagerecruiters.marketplace.modules.messaging.domain.ConversationCleanupState;
import com.gamagerecruiters.marketplace.modules.messaging.domain.FlagSource;
import com.gamagerecruiters.marketplace.modules.messaging.domain.Message;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageAttachment;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageStatus;
import com.gamagerecruiters.marketplace.modules.messaging.domain.MessageType;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ConversationLookupResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ConversationPageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ConversationResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessageAttachmentDeliveryResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessageAttachmentResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessagePageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessagePollingResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.MessageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ModerationMessagePageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.ModerationMessageResponse;
import com.gamagerecruiters.marketplace.modules.messaging.dto.RealTimeMessagePayload;
import com.gamagerecruiters.marketplace.modules.messaging.dto.StartConversationRequest;
import com.gamagerecruiters.marketplace.modules.messaging.dto.StartConversationResponse;
import com.gamagerecruiters.marketplace.modules.messaging.repository.ConversationRepository;
import com.gamagerecruiters.marketplace.modules.messaging.repository.MessageRepository;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationEvent;
import com.gamagerecruiters.marketplace.modules.notification.service.NotificationService;
import com.gamagerecruiters.marketplace.modules.provider.service.ProviderProfileModerationFacade;
import com.gamagerecruiters.marketplace.modules.verification.service.ProviderVerificationFacade;

@Service
public class MessageServiceImpl implements MessageService, BookingConversationLinkService {

    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 50;
    private static final int POLLING_PAGE_SIZE = 100;
    private static final int MAX_BODY_LENGTH = 2000;
    private static final String BOOKING_CREATED_MARKER = "Booking created";
    private static final String SYSTEM_SENDER_ID = "SYSTEM";
    private static final Logger log = LoggerFactory.getLogger(MessageServiceImpl.class);

    private final BookingFacade bookingFacade;
    private final ConversationRepository conversationRepository;
    private final MessageRepository messageRepository;
    private final AdminAccessPolicyService adminAccessPolicyService;
    private final MongoTemplate mongoTemplate;
    private final NotificationService notificationService;
    private final MessageSafetyService messageSafetyService;
    private final ModerationService moderationService;
    private final Executor moderationExecutor;
    private final RealTimeDeliveryService realTimeDeliveryService;
    private final ListingService listingService;
    private final ProviderVerificationFacade providerVerificationFacade;
    private final ProviderProfileModerationFacade profileModerationFacade;
    private final UserInternalService userInternalService;
    private final MessagingStoragePort storagePort;
    private final ChatAttachmentValidator attachmentValidator;
    private final ConversationRetentionService retentionService;


    public MessageServiceImpl(BookingFacade bookingFacade, ConversationRepository conversationRepository,
                              MessageRepository messageRepository,
                              AdminAccessPolicyService adminAccessPolicyService,
                              MongoTemplate mongoTemplate,
                              NotificationService notificationService) {
        this(bookingFacade, conversationRepository, messageRepository, adminAccessPolicyService,
                mongoTemplate, notificationService, MessageSafetyService.createDefault(),
                new NoOpModerationService(), Runnable::run, RealTimeDeliveryService.noOp());
    }

    public MessageServiceImpl(BookingFacade bookingFacade, ConversationRepository conversationRepository,
                              MessageRepository messageRepository,
                              AdminAccessPolicyService adminAccessPolicyService,
                              MongoTemplate mongoTemplate,
                              NotificationService notificationService,
                              MessageSafetyService messageSafetyService,
                              ModerationService moderationService,
                              Executor moderationExecutor) {
        this(bookingFacade, conversationRepository, messageRepository, adminAccessPolicyService,
                mongoTemplate, notificationService, messageSafetyService, moderationService,
                moderationExecutor, RealTimeDeliveryService.noOp());
    }

    public MessageServiceImpl(BookingFacade bookingFacade, ConversationRepository conversationRepository,
                              MessageRepository messageRepository,
                              AdminAccessPolicyService adminAccessPolicyService,
                              MongoTemplate mongoTemplate,
                              NotificationService notificationService,
                              MessageSafetyService messageSafetyService,
                              ModerationService moderationService,
                              Executor moderationExecutor,
                              RealTimeDeliveryService realTimeDeliveryService) {
        this(bookingFacade, conversationRepository, messageRepository, adminAccessPolicyService,
                mongoTemplate, notificationService, messageSafetyService, moderationService,
                moderationExecutor, realTimeDeliveryService,
                (ListingService) null,
                (ProviderVerificationFacade) null,
                (ProviderProfileModerationFacade) null,
                (UserInternalService) null,
                (MessagingStoragePort) null,
                (ChatAttachmentValidator) null,
                (ConversationRetentionService) null);
    }

    @Autowired
    public MessageServiceImpl(
            BookingFacade bookingFacade,
            ConversationRepository conversationRepository,
            MessageRepository messageRepository,
            AdminAccessPolicyService adminAccessPolicyService,
            MongoTemplate mongoTemplate,
            NotificationService notificationService,
            MessageSafetyService messageSafetyService,
            ModerationService moderationService,
            @Qualifier("messageModerationExecutor") Executor moderationExecutor,
            RealTimeDeliveryService realTimeDeliveryService,
            ObjectProvider<ListingService> listingServiceProvider,
            ObjectProvider<ProviderVerificationFacade> providerVerificationProvider,
            ObjectProvider<ProviderProfileModerationFacade> profileModerationProvider,
            ObjectProvider<UserInternalService> userInternalServiceProvider,
            ObjectProvider<MessagingStoragePort> storagePortProvider,
            ObjectProvider<ChatAttachmentValidator> attachmentValidatorProvider,
            ObjectProvider<ConversationRetentionService> retentionServiceProvider
    ) {
        this(
                bookingFacade,
                conversationRepository,
                messageRepository,
                adminAccessPolicyService,
                mongoTemplate,
                notificationService,
                messageSafetyService,
                moderationService,
                moderationExecutor,
                realTimeDeliveryService,
                listingServiceProvider != null ? listingServiceProvider.getIfAvailable() : null,
                providerVerificationProvider != null ? providerVerificationProvider.getIfAvailable() : null,
                profileModerationProvider != null ? profileModerationProvider.getIfAvailable() : null,
                userInternalServiceProvider != null ? userInternalServiceProvider.getIfAvailable() : null,
                storagePortProvider != null ? storagePortProvider.getIfAvailable() : null,
                attachmentValidatorProvider != null ? attachmentValidatorProvider.getIfAvailable() : null,
                retentionServiceProvider != null ? retentionServiceProvider.getIfAvailable() : null
        );
    }

    public MessageServiceImpl(
            BookingFacade bookingFacade,
            ConversationRepository conversationRepository,
            MessageRepository messageRepository,
            AdminAccessPolicyService adminAccessPolicyService,
            MongoTemplate mongoTemplate,
            NotificationService notificationService,
            MessageSafetyService messageSafetyService,
            ModerationService moderationService,
            Executor moderationExecutor,
            RealTimeDeliveryService realTimeDeliveryService,
            ListingService listingService,
            ProviderVerificationFacade providerVerificationFacade,
            ProviderProfileModerationFacade profileModerationFacade,
            UserInternalService userInternalService,
            MessagingStoragePort storagePort,
            ChatAttachmentValidator attachmentValidator,
            ConversationRetentionService retentionService
    ) {
        this.bookingFacade = bookingFacade;
        this.conversationRepository = conversationRepository;
        this.messageRepository = messageRepository;
        this.adminAccessPolicyService = adminAccessPolicyService;
        this.mongoTemplate = mongoTemplate;
        this.notificationService = notificationService;
        this.messageSafetyService = messageSafetyService;
        this.moderationService = moderationService;
        this.moderationExecutor = moderationExecutor;
        this.realTimeDeliveryService = realTimeDeliveryService != null
                ? realTimeDeliveryService
                : RealTimeDeliveryService.noOp();
        this.listingService = listingService;
        this.providerVerificationFacade = providerVerificationFacade;
        this.profileModerationFacade = profileModerationFacade;
        this.userInternalService = userInternalService;
        this.storagePort = storagePort;
        this.attachmentValidator = attachmentValidator != null
                ? attachmentValidator
                : new ChatAttachmentValidator(ChatAttachmentValidator.DEFAULT_MAX_FILE_BYTES);
        this.retentionService = retentionService != null
                ? retentionService
                : new ConversationRetentionService(
                        conversationRepository,
                        messageRepository,
                        bookingFacade,
                        storagePort,
                        ConversationRetentionService.DEFAULT_PRE_BOOKING_DAYS,
                        ConversationRetentionService.DEFAULT_BOOKING_RETENTION_MONTHS,
                        Clock.systemUTC()
                );
    }

    @Override
    @org.springframework.transaction.annotation.Transactional
    public MessageResponse sendMessage(String bookingId, String body) {
        return sendBookingMessageInternal(bookingId, body, null).message();
    }

    @Override
    @PreAuthorize("hasAnyRole('CUSTOMER','PROVIDER')")
    @org.springframework.transaction.annotation.Transactional
    public MessageResponse sendMessageWithAttachment(String bookingId, String body, MultipartFile file) {
        return sendBookingMessageInternal(bookingId, body, file).message();
    }

    @Override
    @PreAuthorize("hasRole('CUSTOMER')")
    public ConversationLookupResponse lookupExistingConversation(String listingId, String providerId) {
        String userId = requireUser();
        if (CurrentUser.getRole() != Role.CUSTOMER) {
            throw new AccessDeniedException("Only customers can look up pre-booking conversations");
        }
        String cleanListingId = trimToNull(listingId);
        String cleanProviderId = trimToNull(providerId);
        if (cleanListingId == null && cleanProviderId == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CONVERSATION_TARGET",
                    "listingId or providerId is required");
        }
        String chatKey;
        if (cleanListingId != null) {
            if (listingService == null) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "LISTING_SERVICE_UNAVAILABLE",
                        "Listing lookup service is unavailable");
            }
            ListingResponse listing = listingService.getListingById(cleanListingId);
            String resolvedProviderId = trimToNull(listing.providerId());
            if (cleanProviderId != null && !cleanProviderId.equals(resolvedProviderId)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "LISTING_PROVIDER_MISMATCH",
                        "Provider does not match the specified listing");
            }
            chatKey = listingChatKey(listing.id(), userId, resolvedProviderId);
        } else {
            chatKey = providerChatKey(cleanProviderId, userId);
        }
        Optional<Conversation> existing = conversationRepository.findByChatKey(chatKey);
        if (existing == null || existing.isEmpty()) {
            return new ConversationLookupResponse(false, null);
        }
        return new ConversationLookupResponse(true, enrichConversation(existing.get(), userId));
    }

    @Override
    @PreAuthorize("hasAnyRole('CUSTOMER','PROVIDER')")
    @org.springframework.transaction.annotation.Transactional
    public StartConversationResponse startConversation(StartConversationRequest request) {
        if (request == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "Request body is required");
        }
        return startConversationInternal(request.bookingId(), request.listingId(), request.providerId(),
                request.body(), null);
    }

    @Override
    @PreAuthorize("hasAnyRole('CUSTOMER','PROVIDER')")
    @org.springframework.transaction.annotation.Transactional
    public StartConversationResponse startConversationWithAttachment(
            String bookingId,
            String listingId,
            String providerId,
            String body,
            MultipartFile file
    ) {
        return startConversationInternal(bookingId, listingId, providerId, body, file);
    }

    @Override
    @PreAuthorize("hasAnyRole('CUSTOMER','PROVIDER')")
    public ConversationResponse getConversation(String conversationId) {
        String userId = requireUser();
        Conversation conversation = loadAuthorizedConversation(conversationId, userId);
        return enrichConversation(conversation, userId);
    }

    @Override
    @PreAuthorize("hasAnyRole('CUSTOMER','PROVIDER')")
    public MessagePageResponse listConversationMessages(String conversationId, int page, int size) {
        int validPage = validPage(page);
        int pageSize = normalizedPageSize(size);
        String userId = requireUser();
        Conversation conversation = loadAuthorizedConversation(conversationId, userId);
        BookingStatus bookingStatus = resolveBookingStatusSafely(conversation.getBookingId());
        Page<Message> messages = messageRepository.findByConversationId(
                conversation.getId(), historyPageRequest(validPage, pageSize));
        return new MessagePageResponse(
                messages.map(message -> toResponse(message, bookingStatus)).getContent(),
                messages.getNumber(), messages.getSize(), messages.getTotalElements(), messages.getTotalPages());
    }

    @Override
    @PreAuthorize("hasAnyRole('CUSTOMER','PROVIDER')")
    public MessagePollingResponse listConversationMessagesSince(String conversationId, Instant since, String afterId) {
        if (since == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "SINCE_REQUIRED", "The since parameter is required");
        }
        String userId = requireUser();
        Conversation conversation = loadAuthorizedConversation(conversationId, userId);
        BookingStatus bookingStatus = resolveBookingStatusSafely(conversation.getBookingId());
        return pollConversationMessages(conversation.getId(), bookingStatus, since, afterId);
    }

    @Override
    @PreAuthorize("hasAnyRole('CUSTOMER','PROVIDER')")
    @org.springframework.transaction.annotation.Transactional
    public MessageResponse sendConversationMessage(String conversationId, String body) {
        return sendConversationMessageInternal(conversationId, body, null);
    }

    @Override
    @PreAuthorize("hasAnyRole('CUSTOMER','PROVIDER')")
    @org.springframework.transaction.annotation.Transactional
    public MessageResponse sendConversationMessageWithAttachment(String conversationId, String body, MultipartFile file) {
        return sendConversationMessageInternal(conversationId, body, file);
    }

    @Override
    public ConversationPageResponse listConversations(int page, int size) {
        int validPage = validPage(page);
        int pageSize = normalizedPageSize(size);
        String userId = requireUser();
        Page<Conversation> conversations = conversationRepository
                .findByCustomerIdOrProviderId(userId, userId,
                        conversationPageRequest(validPage, pageSize));
        List<ConversationResponse> content = ConversationListEnricher.enrichAll(
                conversations.getContent(),
                userId,
                bookingFacade,
                messageRepository,
                userInternalService,
                listingService
        );
        return new ConversationPageResponse(content, conversations.getNumber(), conversations.getSize(),
                conversations.getTotalElements(), conversations.getTotalPages());
    }

    @Override
    public MessagePageResponse listMessages(String bookingId, int page, int size) {
        String userId = requireUser();
        BookingParticipants participants = bookingFacade.getBookingParticipants(bookingId);
        assertParticipant(userId, participants);
        if (page < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAGINATION", "Page must not be negative");
        }
        int pageSize = size <= 0 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        Optional<Conversation> conversation = conversationRepository.findByChatKey(chatKey(bookingId, participants));
        if (conversation.isEmpty()) {
            return new MessagePageResponse(java.util.List.of(), page, pageSize, 0, 0);
        }
        Page<Message> messages = messageRepository.findByConversationId(
                conversation.get().getId(), historyPageRequest(page, pageSize));
        return new MessagePageResponse(
                messages.map(message -> toResponse(message, participants.status())).getContent(),
                messages.getNumber(), messages.getSize(), messages.getTotalElements(), messages.getTotalPages());
    }

    @Override
    public MessagePollingResponse listMessagesSince(String bookingId, Instant since, String afterId) {
        if (since == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "SINCE_REQUIRED", "The since parameter is required");
        }
        String userId = requireUser();
        BookingParticipants participants = bookingFacade.getBookingParticipants(bookingId);
        assertParticipant(userId, participants);
        Optional<Conversation> conversation = conversationRepository.findByChatKey(chatKey(bookingId, participants));
        if (conversation.isEmpty()) {
            return new MessagePollingResponse(List.of(), POLLING_PAGE_SIZE, 0, 0, false, null, null);
        }
        return pollConversationMessages(conversation.get().getId(), participants.status(), since, afterId);
    }

    @Override
    public MessagePageResponse getChatHistory(String bookingId, int page, int size) {
        int validPage = validPage(page);
        int pageSize = normalizedPageSize(size);
        String userId = requireUser();
        BookingParticipants participants = bookingFacade.getBookingParticipants(bookingId);
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        boolean party = isParticipant(participants, userId);
        boolean adminView = adminAccessPolicyService.canViewArea(authentication,
                com.gamagerecruiters.marketplace.modules.auth.domain.Role.ADMIN);
        if (!party && !adminView) {
            throw new AccessDeniedException("Access denied");
        }
        Optional<Conversation> conversation = conversationRepository.findByChatKey(chatKey(bookingId, participants));
        if (conversation.isEmpty()) {
            return new MessagePageResponse(java.util.List.of(), validPage, pageSize, 0, 0);
        }
        Page<Message> messages = messageRepository.findByConversationId(
                conversation.get().getId(), historyPageRequest(validPage, pageSize));
        return new MessagePageResponse(
                messages.map(message -> toResponse(message, participants.status())).getContent(),
                messages.getNumber(), messages.getSize(), messages.getTotalElements(), messages.getTotalPages());
    }

    @Override
    @PreAuthorize("@adminAccessPolicyService.canEditArea(authentication, 'ADMIN')")
    public ModerationMessagePageResponse getChatHistoryForMediator(String bookingId, int page, int size) {
        int validPage = validPage(page);
        int pageSize = normalizedPageSize(size);
        BookingParticipants participants = bookingFacade.getBookingParticipants(bookingId);
        Optional<Conversation> conversation = conversationRepository.findByChatKey(chatKey(bookingId, participants));
        if (conversation.isEmpty()) {
            return new ModerationMessagePageResponse(java.util.List.of(), validPage, pageSize, 0, 0);
        }
        Page<Message> messages = messageRepository.findByConversationId(
                conversation.get().getId(), historyPageRequest(validPage, pageSize));
        return new ModerationMessagePageResponse(
                messages.getContent().stream()
                        .map(message -> toModerationResponse(message, conversation.get()))
                        .toList(),
                messages.getNumber(), messages.getSize(), messages.getTotalElements(), messages.getTotalPages());
    }

    @Override
    public boolean isParticipant(String conversationId, String userId) {
        Optional<Conversation> conversation = conversationRepository.findById(conversationId);
        return conversation.isPresent()
                && userId != null
                && (userId.equals(conversation.get().getCustomerId())
                || userId.equals(conversation.get().getProviderId()));
    }

    @Override
    public boolean isMessageParticipant(String messageId, String userId) {
        Optional<Message> message = messageRepository.findById(messageId);
        if (message.isEmpty()) {
            return false;
        }
        return isParticipant(message.get().getConversationId(), userId);
    }

    @Override
    @PreAuthorize("@adminAccessPolicyService.canViewArea(authentication, 'MODERATOR')")
    public ModerationMessageResponse getMessageForModeration(String messageId) {
        Message message = findMessage(messageId);
        Conversation conversation = conversationRepository.findById(message.getConversationId()).orElse(null);
        return toModerationResponse(message, conversation);
    }

    @Override
    @PreAuthorize("hasAnyRole('CUSTOMER','PROVIDER')")
    public ModerationMessageResponse getMessageForReport(String messageId) {
        String userId = requireUser();
        Message message = findMessage(messageId);
        Conversation conversation = conversationRepository.findById(message.getConversationId()).orElse(null);
        if (conversation == null
                || (!userId.equals(conversation.getCustomerId()) && !userId.equals(conversation.getProviderId()))) {
            throw new AccessDeniedException("Access denied: user is not a participant in this conversation");
        }
        return toModerationResponse(message, conversation);
    }

    @Override
    @PreAuthorize("@adminAccessPolicyService.canViewArea(authentication, 'MODERATOR')")
    public ModerationMessagePageResponse listFlaggedMessages(FlagSource flagSource, MessageStatus status,
                                                              int page, int size) {
        int validPage = validPage(page);
        int pageSize = normalizedPageSize(size);
        PageRequest pageable = PageRequest.of(validPage, pageSize,
                Sort.by(Sort.Order.desc("flaggedAt"), Sort.Order.desc("id")));

        Query query = Query.query(Criteria.where("flagged").is(true));
        if (flagSource != null) {
            query.addCriteria(Criteria.where("flagSource").is(flagSource));
        }
        if (status != null) {
            query.addCriteria(Criteria.where("status").is(status));
        }
        query.with(pageable);
        List<Message> messages = mongoTemplate.find(query, Message.class);
        Page<Message> flaggedMessages = PageableExecutionUtils.getPage(messages, pageable,
                () -> mongoTemplate.count(Query.of(query).limit(-1).skip(-1), Message.class));

        Set<String> conversationIds = messages.stream()
                .map(Message::getConversationId)
                .collect(java.util.stream.Collectors.toSet());
        Map<String, Conversation> conversations = new HashMap<>();
        if (!conversationIds.isEmpty()) {
            conversationRepository.findAllById(conversationIds)
                    .forEach(conversation -> conversations.put(conversation.getId(), conversation));
        }
        return new ModerationMessagePageResponse(messages.stream()
                .map(message -> toModerationResponse(message, conversations.get(message.getConversationId())))
                .toList(), flaggedMessages.getNumber(), flaggedMessages.getSize(),
                flaggedMessages.getTotalElements(), flaggedMessages.getTotalPages());
    }

    @Override
    @PreAuthorize("@adminAccessPolicyService.canViewArea(authentication, 'ADMIN') || @adminAccessPolicyService.canViewArea(authentication, 'MODERATOR')")
    public long countFlaggedMessages() {
        return mongoTemplate.count(Query.query(Criteria.where("flagged").is(true)), Message.class);
    }

    @Override
    public MessageAttachmentDeliveryResponse getAttachmentDeliveryUrl(String messageId, String attachmentId) {
        String userId = requireUser();
        Message message = findMessage(messageId);
        Conversation conversation = conversationRepository.findById(message.getConversationId())
                .orElseThrow(() -> new ResourceNotFoundException("CONVERSATION_NOT_FOUND", "Conversation not found"));

        boolean participant = userId.equals(conversation.getCustomerId())
                || userId.equals(conversation.getProviderId());
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        boolean moderator = adminAccessPolicyService.canViewArea(authentication, Role.MODERATOR);

        if (!participant && !moderator) {
            throw new AccessDeniedException("Access denied: user is not a participant in this conversation");
        }
        if (participant && !moderator && message.getStatus() == MessageStatus.HIDDEN) {
            throw new AccessDeniedException("Access denied: message is hidden");
        }

        MessageAttachment attachment = message.getAttachments().stream()
                .filter(a -> attachmentId.equals(a.getId()))
                .findFirst()
                .orElseThrow(() -> new ResourceNotFoundException("ATTACHMENT_NOT_FOUND", "Attachment not found"));

        if (storagePort == null || !storagePort.isAvailable()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "ATTACHMENT_STORAGE_UNAVAILABLE",
                    "Image storage is temporarily unavailable.");
        }

        String format = deriveImageFormat(attachment.getContentType());
        Instant expiresAt = Instant.now().plus(Duration.ofMinutes(5));
        String signedUrl = storagePort.signedUrl(attachment.getPublicId(), format, expiresAt);
        return new MessageAttachmentDeliveryResponse(
                signedUrl, expiresAt, attachment.getContentType(), "Image attachment." + format);
    }

    private static String deriveImageFormat(String contentType) {
        if (contentType == null) {
            return "jpg";
        }
        return switch (contentType.toLowerCase(java.util.Locale.ROOT)) {
            case "image/png" -> "png";
            case "image/webp" -> "webp";
            default -> "jpg";
        };
    }

    /**
     * WP09 calls this from the report endpoint so the participant check cannot be forgotten.
     */
    @Override
    @PreAuthorize("hasAnyRole('CUSTOMER','PROVIDER')")
    @org.springframework.transaction.annotation.Transactional
    public void reportMessage(String messageId) {
        String userId = requireUser();
        Message message = findMessage(messageId);
        Conversation conversation = conversationRepository.findById(message.getConversationId())
                .orElseThrow(() -> new ResourceNotFoundException("CONVERSATION_NOT_FOUND", "Conversation not found"));
        if (!userId.equals(conversation.getCustomerId()) && !userId.equals(conversation.getProviderId())) {
            throw new AccessDeniedException("Access denied: user is not a participant in this conversation");
        }
        flagMessage(messageId, FlagSource.USER_REPORT);
    }

    @Override
    @org.springframework.transaction.annotation.Transactional
    public void flagMessage(String messageId, FlagSource source) {
        Message message = findMessageForUpdate(messageId);
        if (message.isFlagged()) {
            return;
        }
        Conversation conversation = conversationRepository.findById(message.getConversationId()).orElse(null);
        ensureConversationNotClaimed(conversation);
        message.setFlagged(true);
        message.setFlagSource(source);
        message.setFlaggedAt(Instant.now());
        try {
            messageRepository.save(message);
        } catch (OptimisticLockingFailureException e) {
            throw messageUpdateConflict();
        }
    }

    @Override
    @PreAuthorize("@adminAccessPolicyService.canEditArea(authentication, 'MODERATOR')")
    @org.springframework.transaction.annotation.Transactional
    public ModerationMessageResponse hideMessage(String messageId, String moderatorId, String reason) {
        String authenticatedUserId = requireUser();
        if (!authenticatedUserId.equals(moderatorId)) {
            throw new AccessDeniedException("Moderator identity does not match authenticated user");
        }
        Message message = findMessageForUpdate(messageId);
        if (message.getStatus() == MessageStatus.HIDDEN) {
            Conversation conversation = conversationRepository.findById(message.getConversationId()).orElse(null);
            return toModerationResponse(message, conversation);
        }
        String validatedReason = validateHideReason(reason);
        Conversation conversation = conversationRepository.findById(message.getConversationId()).orElse(null);
        ensureConversationNotClaimed(conversation);
        message.setStatus(MessageStatus.HIDDEN);
        message.setHideReason(validatedReason);
        message.setHiddenBy(moderatorId);
        message.setHiddenAt(Instant.now());
        try {
            Message saved = messageRepository.save(message);
            return toModerationResponse(saved, conversation);
        } catch (OptimisticLockingFailureException e) {
            throw messageUpdateConflict();
        }
    }

    @Override
    @PreAuthorize("@adminAccessPolicyService.canEditArea(authentication, 'MODERATOR')")
    @org.springframework.transaction.annotation.Transactional
    public ModerationMessageResponse clearFlag(String messageId) {
        Message message = findMessageForUpdate(messageId);
        ensureConversationNotClaimed(
                conversationRepository.findById(message.getConversationId())
                        .orElseThrow(() -> new ResourceConflictException(
                                "CONVERSATION_UPDATE_CONFLICT",
                                "Conversation no longer exists.")));
        message.setFlagged(false);
        message.setFlagSource(null);
        message.setFlaggedAt(null);
        try {
            Message saved = messageRepository.save(message);
            Conversation conversation = conversationRepository.findById(saved.getConversationId()).orElse(null);
            return toModerationResponse(saved, conversation);
        } catch (OptimisticLockingFailureException e) {
            throw messageUpdateConflict();
        }
    }

    @Override
    @org.springframework.transaction.annotation.Transactional
    public void linkBookingToConversation(
            String bookingId,
            String seriesId,
            String listingId,
            String customerId,
            String providerId
    ) {
        String cleanBookingId = trimToNull(bookingId);
        String cleanCustomerId = trimToNull(customerId);
        String cleanProviderId = trimToNull(providerId);
        String cleanSeriesId = trimToNull(seriesId);
        String cleanListingId = trimToNull(listingId);
        if (cleanBookingId == null || cleanCustomerId == null || cleanProviderId == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_BOOKING_LINK",
                    "bookingId, customerId, and providerId are required to link a conversation");
        }

        String bookingKey = cleanSeriesId != null ? cleanSeriesId : cleanBookingId;
        Instant now = Instant.now();
        Optional<Conversation> alreadyLinked = conversationRepository.findByChatKey(bookingKey);
        if (alreadyLinked != null && alreadyLinked.isPresent()) {
            Conversation existing = alreadyLinked.get();
            ensureConversationNotClaimed(existing);
            boolean changed = false;
            if (trimToNull(existing.getBookingId()) == null) {
                existing.setBookingId(cleanBookingId);
                changed = true;
            }
            if (cleanSeriesId != null && trimToNull(existing.getSeriesId()) == null) {
                existing.setSeriesId(cleanSeriesId);
                changed = true;
            }
            if (cleanListingId != null && trimToNull(existing.getListingId()) == null) {
                existing.setListingId(cleanListingId);
                changed = true;
            }
            if (existing.getBookingCompletedAt() == null && existing.getExpiresAt() != null) {
                existing.setExpiresAt(null);
                changed = true;
            }
            if (changed) {
                existing.setUpdatedAt(now);
                conversationRepository.save(existing);
            }
            // A previous conversion can persist the booking link before its marker write succeeds.
            // Recover that partial state on every idempotent retry, but never add markers to an
            // ordinary booking conversation that was not converted from a pre-booking inquiry.
            if (existing.getLinkedToBookingAt() != null) {
                ensureBookingCreatedMarker(existing, now);
            }
            return;
        }

        Optional<Conversation> preBooking = Optional.empty();
        if (cleanListingId != null) {
            preBooking = conversationRepository.findByChatKey(
                    listingChatKey(cleanListingId, cleanCustomerId, cleanProviderId));
        }
        if (preBooking == null || preBooking.isEmpty()) {
            preBooking = conversationRepository.findByChatKey(
                    providerChatKey(cleanProviderId, cleanCustomerId));
        }
        if (preBooking == null || preBooking.isEmpty()) {
            return;
        }

        Conversation conversation = preBooking.get();
        ensureConversationNotClaimed(conversation);
        conversation.setChatKey(bookingKey);
        conversation.setBookingId(cleanBookingId);
        if (cleanSeriesId != null) {
            conversation.setSeriesId(cleanSeriesId);
        }
        if (trimToNull(conversation.getListingId()) == null && cleanListingId != null) {
            conversation.setListingId(cleanListingId);
        }
        conversation.setLinkedToBookingAt(now);
        if (conversation.getBookingCompletedAt() == null) {
            conversation.setExpiresAt(null);
        }
        conversation.setUpdatedAt(now);

        Conversation savedConversation;
        try {
            savedConversation = conversationRepository.save(conversation);
        } catch (DuplicateKeyException duplicate) {
            // An active MongoDB transaction cannot recover from a duplicate-key write.
            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                throw new ResourceConflictException(
                        "CONVERSATION_UPDATE_CONFLICT",
                        "A concurrent conversation update occurred. Please retry.");
            }

            return;
        }

        ensureBookingCreatedMarker(savedConversation, now);
    }

    private void ensureBookingCreatedMarker(Conversation conversation, Instant now) {
        if (!messageRepository.existsByConversationIdAndTypeAndBody(
                conversation.getId(), MessageType.SYSTEM, BOOKING_CREATED_MARKER)) {
            Message marker = new Message();
            marker.setConversationId(conversation.getId());
            marker.setSenderId(SYSTEM_SENDER_ID);
            marker.setType(MessageType.SYSTEM);
            marker.setBody(BOOKING_CREATED_MARKER);
            marker.setStatus(MessageStatus.VISIBLE);
            marker.setCreatedAt(now);
            Message savedMarker;
            try {
                savedMarker = messageRepository.save(marker);
            } catch (DuplicateKeyException duplicate) {
            // An active MongoDB transaction cannot recover from a duplicate-key write.
            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                throw new ResourceConflictException(
                        "CONVERSATION_UPDATE_CONFLICT",
                        "A concurrent conversation update occurred. Please retry.");
            }

                log.debug("event=BOOKING_CREATED_MARKER_DUPLICATE conversationId={}", conversation.getId());
                return;
            }

            conversation.setLastMessageAt(now);
            conversation.setUpdatedAt(now);
            try {
                conversationRepository.save(conversation);
            } catch (DataAccessException e) {
                log.warn("Conversation metadata update failed after system marker save");
            }
            MessageResponse markerResponse = toResponse(savedMarker, null);
            scheduleRealTimeSystemMarkerPush(markerResponse, conversation);
        }
    }

    @Override
    @org.springframework.transaction.annotation.Transactional
    public void recordBookingCompleted(String bookingId, Instant completedAt) {
        String cleanBookingId = trimToNull(bookingId);
        if (cleanBookingId == null) {
            return;
        }
        Instant effectiveCompletedAt = completedAt != null ? completedAt : Instant.now();

        Optional<Conversation> found = conversationRepository.findByChatKey(cleanBookingId);
        if (found == null || found.isEmpty()) {
            found = conversationRepository.findByBookingId(cleanBookingId);
        }
        if ((found == null || found.isEmpty()) && bookingFacade != null) {
            try {
                BookingParticipants bp = bookingFacade.getBookingParticipants(cleanBookingId);
                if (bp != null && trimToNull(bp.seriesId()) != null) {
                    found = conversationRepository.findByChatKey(bp.seriesId().trim());
                }
            } catch (RuntimeException ignored) {
                // Booking might not be readable outside context.
            }
        }
        if (found == null || found.isEmpty()) {
            return;
        }

        Conversation conversation = found.get();
        if (conversation.getBookingCompletedAt() != null) {
            return;
        }
        ensureConversationNotClaimed(conversation);
        conversation.setBookingCompletedAt(effectiveCompletedAt);
        if (!conversation.isEvidenceRetained() && !retentionService.hasModerationEvidence(conversation.getId())) {
            conversation.setExpiresAt(retentionService.computeBookingCompletionExpiry(effectiveCompletedAt));
        }
        conversation.setUpdatedAt(Instant.now());
        conversationRepository.save(conversation);
    }

    private SentMessageResult sendBookingMessageInternal(String bookingId, String body, MultipartFile file) {
        String userId = requireUser();
        BookingParticipants participants = bookingFacade.getBookingParticipants(bookingId);
        assertParticipant(userId, participants);

        boolean hasAttachment = hasUploadedFile(file);
        String originalBody = hasAttachment ? validateOptionalBody(body) : validateBody(body);

        messageSafetyService.checkRateLimit(userId);
        MessageSafetyService.SpamCheckResult spamResult = messageSafetyService.checkAndRecordSpam(userId, originalBody);
        if (spamResult.verdict() == MessageSafetyService.SpamVerdict.REJECT) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, spamResult.errorCode(), spamResult.reason());
        }

        UploadedAttachmentResult uploaded = hasAttachment
                ? validateAndUploadAttachment(chatKey(bookingId, participants), file)
                : null;

        Instant now = Instant.now();
        Conversation conversation;
        try {
            conversation = findOrCreateConversation(bookingId, participants, now);
        } catch (RuntimeException ex) {
            deleteUploadedAttachmentBestEffort(uploaded);
            throw ex;
        }

        return persistAndDispatchMessage(
                conversation,
                userId,
                originalBody,
                spamResult,
                uploaded,
                participants.status(),
                participants,
                bookingId,
                false,
                now
        );
    }

    private StartConversationResponse startConversationInternal(
            String bookingId,
            String listingId,
            String providerId,
            String body,
            MultipartFile file
    ) {
        String userId = requireUser();
        String cleanBookingId = trimToNull(bookingId);
        String cleanListingId = trimToNull(listingId);
        String cleanProviderId = trimToNull(providerId);

        if (cleanBookingId != null && (cleanListingId != null || cleanProviderId != null)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CONVERSATION_TARGET",
                    "Specify either bookingId or listingId/providerId, not both");
        }
        if (cleanBookingId != null) {
            SentMessageResult result = sendBookingMessageInternal(cleanBookingId, body, file);
            return new StartConversationResponse(enrichConversation(result.conversation(), userId), result.message());
        }
        if (cleanListingId == null && cleanProviderId == null) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_CONVERSATION_TARGET",
                    "bookingId, listingId, or providerId is required");
        }

        if (CurrentUser.getRole() != Role.CUSTOMER) {
            throw new AccessDeniedException(
                    "Only customers can start a conversation from a listing or provider profile");
        }

        PreBookingTarget target = resolvePreBookingTarget(userId, cleanListingId, cleanProviderId);
        boolean hasAttachment = hasUploadedFile(file);
        String originalBody = hasAttachment ? validateOptionalBody(body) : validateBody(body);

        messageSafetyService.checkRateLimit(userId);
        MessageSafetyService.SpamCheckResult spamResult = messageSafetyService.checkAndRecordSpam(userId, originalBody);
        if (spamResult.verdict() == MessageSafetyService.SpamVerdict.REJECT) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, spamResult.errorCode(), spamResult.reason());
        }

        Optional<Conversation> existing = conversationRepository.findByChatKey(target.chatKey());
        String uploadScopeId = (existing != null && existing.isPresent() && existing.get().getId() != null)
                ? existing.get().getId()
                : target.chatKey();
        UploadedAttachmentResult uploaded = hasAttachment
                ? validateAndUploadAttachment(uploadScopeId, file)
                : null;

        Instant now = Instant.now();
        Conversation conversation;
        try {
            conversation = (existing != null && existing.isPresent())
                    ? existing.get()
                    : findOrCreatePreBookingConversation(target, now);
        } catch (RuntimeException ex) {
            deleteUploadedAttachmentBestEffort(uploaded);
            throw ex;
        }

        BookingStatus bookingStatus = resolveBookingStatusSafely(conversation.getBookingId());
        SentMessageResult result = persistAndDispatchMessage(
                conversation,
                userId,
                originalBody,
                spamResult,
                uploaded,
                bookingStatus,
                null,
                conversation.getBookingId(),
                conversation.getBookingId() == null && conversation.getSeriesId() == null,
                now
        );
        return new StartConversationResponse(enrichConversation(result.conversation(), userId), result.message());
    }

    private MessageResponse sendConversationMessageInternal(String conversationId, String body, MultipartFile file) {
        String userId = requireUser();
        Conversation conversation = loadAuthorizedConversation(conversationId, userId);
        ensureConversationNotClaimed(conversation);

        boolean hasAttachment = hasUploadedFile(file);
        String originalBody = hasAttachment ? validateOptionalBody(body) : validateBody(body);

        messageSafetyService.checkRateLimit(userId);
        MessageSafetyService.SpamCheckResult spamResult = messageSafetyService.checkAndRecordSpam(userId, originalBody);
        if (spamResult.verdict() == MessageSafetyService.SpamVerdict.REJECT) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, spamResult.errorCode(), spamResult.reason());
        }

        UploadedAttachmentResult uploaded = hasAttachment
                ? validateAndUploadAttachment(conversation.getId(), file)
                : null;

        Instant now = Instant.now();
        BookingStatus bookingStatus = resolveBookingStatusSafely(conversation.getBookingId());
        return persistAndDispatchMessage(
                conversation,
                userId,
                originalBody,
                spamResult,
                uploaded,
                bookingStatus,
                null,
                conversation.getBookingId(),
                conversation.getBookingId() == null && conversation.getSeriesId() == null,
                now
        ).message();
    }

    private SentMessageResult persistAndDispatchMessage(
            Conversation conversation,
            String senderId,
            String originalBody,
            MessageSafetyService.SpamCheckResult spamResult,
            UploadedAttachmentResult uploaded,
            BookingStatus currentStatus,
            BookingParticipants bookingParticipants,
            String bookingId,
            boolean refreshPreBookingExpiry,
            Instant now
    ) {
        try {
            ensureConversationNotClaimed(conversation);
        } catch (RuntimeException ex) {
            if (!TransactionSynchronizationManager.isActualTransactionActive()) {
                deleteUploadedAttachmentBestEffort(uploaded);
            }
            throw ex;
        }

        boolean borderlineSpam = spamResult.verdict() == MessageSafetyService.SpamVerdict.FLAG_BORDERLINE;
        Message message = new Message();
        message.setConversationId(conversation.getId());
        message.setSenderId(senderId);
        message.setType(MessageType.USER);
        message.setBody(originalBody);
        if (uploaded != null) {
            message.setAttachments(List.of(uploaded.attachment()));
        }
        message.setStatus(MessageStatus.VISIBLE);
        message.setFlagged(borderlineSpam);
        if (borderlineSpam) {
            message.setFlagSource(FlagSource.SPAM_RULE);
            message.setFlaggedAt(now);
        }
        message.setCreatedAt(now);

        Message saved;
        try {
            saved = messageRepository.save(message);
        } catch (RuntimeException ex) {
            deleteUploadedAttachmentBestEffort(uploaded);
            throw ex;
        }

        String recipientId = resolveRecipientId(conversation, bookingParticipants, senderId);
        notifyRecipient(saved, recipientId, bookingId);
        if (originalBody != null && !originalBody.isBlank()) {
            scheduleModerationScore(saved.getId());
        }

        conversation.setLastMessageAt(now);
        conversation.setUpdatedAt(now);
        if (refreshPreBookingExpiry) {
            conversation.setExpiresAt(retentionService.computePreBookingExpiry(now));
        }
        try {
            conversationRepository.save(conversation);
        } catch (DataAccessException e) {
            // The message is already stored; metadata failure must not make clients retry and duplicate it.
            log.warn("Conversation metadata update failed after message save");
        }

        MessageResponse response = toResponse(saved, currentStatus);
        scheduleRealTimeMessagePush(response, recipientId, bookingId, conversation.getListingId());
        return new SentMessageResult(conversation, response);
    }

    private MessagePollingResponse pollConversationMessages(
            String conversationId,
            BookingStatus status,
            Instant since,
            String afterId
    ) {
        PageRequest pageRequest = PageRequest.of(0, POLLING_PAGE_SIZE,
                Sort.by(Sort.Order.asc("createdAt"), Sort.Order.asc("id")));
        Object cursorId = afterId == null || afterId.isBlank()
                ? null : ObjectId.isValid(afterId) ? new ObjectId(afterId) : afterId;
        Page<Message> messages = cursorId == null
                ? messageRepository.findByConversationIdAndCreatedAtAfter(conversationId, since, pageRequest)
                : messageRepository.findAfterCursor(conversationId, since, cursorId, pageRequest);
        List<MessageResponse> responses = messages.getContent().stream()
                .map(message -> toResponse(message, status))
                .toList();
        Message lastMessage = messages.getContent().isEmpty()
                ? null : messages.getContent().get(messages.getNumberOfElements() - 1);
        return new MessagePollingResponse(responses, messages.getSize(), messages.getTotalElements(),
                messages.getTotalPages(), messages.hasNext(),
                lastMessage == null ? null : lastMessage.getCreatedAt(),
                lastMessage == null ? null : lastMessage.getId());
    }

    private PreBookingTarget resolvePreBookingTarget(String customerId, String listingId, String providerId) {
        if (listingId != null) {
            if (listingService == null) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "LISTING_SERVICE_UNAVAILABLE",
                        "Listing service is unavailable");
            }
            ListingResponse listing = listingService.getListingById(listingId);
            String resolvedProviderId = trimToNull(listing.providerId());
            if (resolvedProviderId == null) {
                throw new ResourceNotFoundException("PROVIDER_NOT_FOUND", "Listing provider not found");
            }
            if (providerId != null && !providerId.equals(resolvedProviderId)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "LISTING_PROVIDER_MISMATCH",
                        "Selected listing does not belong to the requested provider");
            }
            if (listing.status() != ListingStatus.ACTIVE && listing.status() != ListingStatus.PAUSED) {
                throw new ApiException(HttpStatus.CONFLICT, "LISTING_NOT_AVAILABLE",
                        "Messages can only be started for active listings");
            }
            if (customerId.equals(resolvedProviderId)) {
                throw new ApiException(HttpStatus.BAD_REQUEST, "SELF_CONVERSATION_NOT_ALLOWED",
                        "You cannot message yourself");
            }
            assertProviderApproved(resolvedProviderId, false);
            return new PreBookingTarget(
                    listingChatKey(listing.id(), customerId, resolvedProviderId),
                    listing.id(),
                    customerId,
                    resolvedProviderId,
                    "LISTING"
            );
        }

        if (customerId.equals(providerId)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "SELF_CONVERSATION_NOT_ALLOWED",
                    "You cannot message yourself");
        }
        assertProviderApproved(providerId, true);
        return new PreBookingTarget(
                providerChatKey(providerId, customerId),
                null,
                customerId,
                providerId,
                "PROVIDER_PROFILE"
        );
    }

    private void assertProviderApproved(String providerUserId, boolean requirePublicProfile) {
        if (userInternalService != null) {
            User providerUser = userInternalService.getById(providerUserId);
            if (providerUser == null || providerUser.getRole() != Role.PROVIDER) {
                throw new ResourceNotFoundException("PROVIDER_NOT_FOUND", "Provider not found");
            }
            if (providerUser.getStatus() != UserStatus.ACTIVE) {
                throw new ApiException(HttpStatus.FORBIDDEN, "PROVIDER_NOT_APPROVED",
                        "This provider account is not active");
            }
        }
        if (providerVerificationFacade == null) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "PROVIDER_VERIFICATION_UNAVAILABLE",
                    "Provider verification service is unavailable");
        }
        if (!providerVerificationFacade.isApprovedProvider(providerUserId)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "PROVIDER_NOT_APPROVED",
                    "Messages can only be started with verified approved providers");
        }
        if (requirePublicProfile && profileModerationFacade != null
                && !profileModerationFacade.isProviderPubliclyVisible(providerUserId)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "PROVIDER_NOT_APPROVED",
                    "This provider profile is not available for messaging");
        }
    }

    private Conversation findOrCreatePreBookingConversation(PreBookingTarget target, Instant now) {
        Optional<Conversation> existing = conversationRepository.findByChatKey(target.chatKey());
        if (existing != null && existing.isPresent()) {
            return existing.get();
        }
        Conversation created = new Conversation();
        created.setChatKey(target.chatKey());
        created.setListingId(target.listingId());
        created.setCustomerId(target.customerId());
        created.setProviderId(target.providerId());
        created.setInitiationSource(target.initiationSource());
        created.setExpiresAt(retentionService.computePreBookingExpiry(now));
        created.setCreatedAt(now);
        created.setUpdatedAt(now);
        try {
            return conversationRepository.save(created);
        } catch (DuplicateKeyException e) {
            // An active MongoDB transaction cannot recover from a duplicate-key write.
            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                throw new ResourceConflictException(
                        "CONVERSATION_UPDATE_CONFLICT",
                        "A concurrent conversation update occurred. Please retry.");
            }

            return conversationRepository.findByChatKey(target.chatKey())
                    .orElseThrow(() -> new IllegalStateException("Conversation was duplicated but cannot be re-read", e));
        }
    }

    private Conversation loadAuthorizedConversation(String conversationId, String actorId) {
        String cleanId = trimToNull(conversationId);
        if (cleanId == null) {
            throw new ResourceNotFoundException("CONVERSATION_NOT_FOUND", "Conversation not found");
        }
        Conversation conversation = conversationRepository.findById(cleanId)
                .orElseThrow(() -> new ResourceNotFoundException("CONVERSATION_NOT_FOUND", "Conversation not found"));
        if (!actorId.equals(conversation.getCustomerId()) && !actorId.equals(conversation.getProviderId())) {
            throw new AccessDeniedException("Access denied: user is not a participant in this conversation");
        }
        return conversation;
    }

    private ConversationResponse enrichConversation(Conversation conversation, String viewerId) {
        return ConversationListEnricher.enrichOne(
                conversation,
                viewerId,
                bookingFacade,
                messageRepository,
                userInternalService,
                listingService
        );
    }

    private BookingStatus resolveBookingStatusSafely(String bookingId) {
        String cleanBookingId = trimToNull(bookingId);
        if (cleanBookingId == null || bookingFacade == null) {
            return null;
        }
        try {
            BookingParticipants participants = bookingFacade.getBookingParticipants(cleanBookingId);
            return participants != null ? participants.status() : null;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private UploadedAttachmentResult validateAndUploadAttachment(String scopeId, MultipartFile file) {
        ChatAttachmentValidator.ValidatedChatImage validated = attachmentValidator.validate(file);
        if (storagePort == null || !storagePort.isAvailable()) {
            throw new ApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "ATTACHMENT_STORAGE_UNAVAILABLE",
                    "Image uploads are temporarily unavailable. You can still send text messages."
            );
        }
        MessagingStoragePort.StoredChatImage stored = storagePort.store(scopeId, validated.content(), validated.type());
        String attachmentId = UUID.randomUUID().toString();
        MessageAttachment attachment = new MessageAttachment(
                attachmentId,
                stored.url(),
                stored.publicId(),
                // Do not disclose client-controlled filenames to chat participants: filenames can
                // contain phone numbers or email addresses before contact sharing is permitted.
                // OCR is not implemented; the neutral display name prevents contact details
                // embedded in filenames (e.g. "0771234567.jpg", "someone@mail.com.png") from leaking.
                "Image attachment." + validated.type().format(),
                validated.type().mimeType(),
                validated.sizeBytes()
        );
        UploadedAttachmentResult uploaded =
                new UploadedAttachmentResult(attachment, stored.publicId());

        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(
                    new TransactionSynchronization() {
                        @Override
                        public void afterCompletion(int status) {
                            if (status == TransactionSynchronization.STATUS_ROLLED_BACK) {
                                deleteUploadedAttachmentBestEffort(uploaded);
                            }
                        }
                    });
        }

        return uploaded;
    }

    private void deleteUploadedAttachmentBestEffort(UploadedAttachmentResult uploaded) {
        if (uploaded != null && storagePort != null) {
            storagePort.deleteBestEffort(uploaded.publicId());
        }
    }

    private static boolean hasUploadedFile(MultipartFile file) {
        return file != null && !file.isEmpty();
    }

    private String validateOptionalBody(String body) {
        String trimmed = body == null ? null : body.trim();
        if (trimmed == null || trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > MAX_BODY_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MESSAGE_TOO_LONG",
                    "Message body cannot exceed 2000 characters");
        }
        return trimmed;
    }

    private static String listingChatKey(String listingId, String customerId, String providerId) {
        return "listing:" + listingId + ":" + customerId + ":" + providerId;
    }

    private static String providerChatKey(String providerId, String customerId) {
        return "provider:" + providerId + ":" + customerId;
    }

    private static String trimToNull(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private Conversation findOrCreateConversation(String bookingId, BookingParticipants participants, Instant now) {
        String chatKey = chatKey(bookingId, participants);
        Optional<Conversation> existing = conversationRepository.findByChatKey(chatKey);
        if (existing.isPresent()) {
            Conversation conversation = existing.get();
            ensureConversationNotClaimed(conversation);
            return conversation;
        }
        Conversation created = new Conversation();
        created.setChatKey(chatKey);
        created.setBookingId(bookingId);
        created.setSeriesId(participants.seriesId());
        created.setListingId(participants.listingId());
        created.setCustomerId(participants.customerId());
        created.setProviderId(participants.providerId());
        created.setCreatedAt(now);
        created.setUpdatedAt(now);
        try {
            return conversationRepository.save(created);
        } catch (DuplicateKeyException e) {
            // An active MongoDB transaction cannot recover from a duplicate-key write.
            if (TransactionSynchronizationManager.isActualTransactionActive()) {
                throw new ResourceConflictException(
                        "CONVERSATION_UPDATE_CONFLICT",
                        "A concurrent conversation update occurred. Please retry.");
            }

            Conversation conversation = conversationRepository.findByChatKey(chatKey)
                    .orElseThrow(() -> new IllegalStateException("Conversation was duplicated but cannot be re-read", e));
            ensureConversationNotClaimed(conversation);
            return conversation;
        }
    }

    /**
     * Prevents mutations from revoking an active retention cleanup claim.
     * Database-backed mutations must coordinate through the same
     * conversation document within their transaction boundary.
     */
    private void ensureConversationNotClaimed(Conversation conversation) {
        if (conversation == null || conversation.getId() == null) {
            return;
        }

        if (mongoTemplate != null) {
            Query query = Query.query(
                    Criteria.where("_id").is(conversation.getId())
                            .and("cleanupState")
                            .ne(ConversationCleanupState.CLAIMED));
            query.addCriteria(Criteria.where("version").is(conversation.getVersion()));

            Update update = new Update()
                    .set("updatedAt", Instant.now());

            Conversation guarded = mongoTemplate.findAndModify(
                    query,
                    update,
                    FindAndModifyOptions.options().returnNew(true),
                    Conversation.class);

            if (guarded == null) {
                throw new ResourceConflictException(
                        "CONVERSATION_UPDATE_CONFLICT",
                        "Conversation cleanup is in progress or the conversation no longer exists.");
            }
            conversation.setVersion(guarded.getVersion());

            return;
        }

        if (conversation.getCleanupState() == ConversationCleanupState.CLAIMED) {
            throw new ResourceConflictException(
                    "CONVERSATION_UPDATE_CONFLICT",
                    "Conversation cleanup is in progress.");
        }
    }

    private String requireUser() {
        String userId = CurrentUser.getUserId();
        if (userId == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "Authentication is required");
        }
        return userId;
    }

    private void assertParticipant(String userId, BookingParticipants participants) {
        if (!isParticipant(participants, userId)) {
            throw new AccessDeniedException("Access denied: user is not a participant of this booking");
        }
    }

    private boolean isParticipant(BookingParticipants participants, String userId) {
        return userId.equals(participants.customerId()) || userId.equals(participants.providerId());
    }

    private String validateBody(String body) {
        String trimmed = body == null ? null : body.trim();
        if (trimmed == null || trimmed.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MESSAGE_EMPTY", "Message body cannot be blank");
        }
        if (trimmed.length() > MAX_BODY_LENGTH) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "MESSAGE_TOO_LONG",
                    "Message body cannot exceed 2000 characters");
        }
        return trimmed;
    }

    private String chatKey(String bookingId, BookingParticipants participants) {
        return participants.seriesId() != null ? participants.seriesId() : bookingId;
    }

    private Message findMessage(String messageId) {
        return messageRepository.findById(messageId)
                .orElseThrow(() -> new ResourceNotFoundException("MESSAGE_NOT_FOUND", "Message not found"));
    }

    /**
     * Initializes the version of a pre-optimistic-locking message before a moderation write.
     * The conditional update is safe under concurrent requests; normal optimistic locking applies
     * after the document is reloaded.
     */
    private Message findMessageForUpdate(String messageId) {
        Message message = findMessage(messageId);
        if (message.getVersion() != null) {
            return message;
        }
        Query legacyMessage = Query.query(new Criteria().andOperator(
                Criteria.where("_id").is(messageId),
                new Criteria().orOperator(Criteria.where("version").exists(false), Criteria.where("version").is(null))));
        mongoTemplate.updateFirst(legacyMessage, new Update().set("version", 0L), Message.class);
        return findMessage(messageId);
    }

    private String validateHideReason(String reason) {
        String trimmed = reason == null ? null : reason.trim();
        if (trimmed == null || trimmed.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "HIDE_REASON_REQUIRED",
                    "A reason is required when hiding a message");
        }
        if (trimmed.length() > 500) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "HIDE_REASON_TOO_LONG",
                    "Hide reason cannot exceed 500 characters");
        }
        return trimmed;
    }

    private int validPage(int page) {
        if (page < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_PAGINATION", "Page must not be negative");
        }
        return page;
    }

    private int normalizedPageSize(int size) {
        return size <= 0 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
    }

    private PageRequest historyPageRequest(int page, int size) {
        return PageRequest.of(page, size, Sort.by(Sort.Order.desc("createdAt"), Sort.Order.desc("id")));
    }

    private PageRequest conversationPageRequest(int page, int size) {
        return PageRequest.of(page, size, Sort.by(Sort.Order.desc("updatedAt"), Sort.Order.desc("id")));
    }

    private ApiException messageUpdateConflict() {
        return new ApiException(HttpStatus.CONFLICT, "MESSAGE_UPDATE_CONFLICT",
                "The message changed before this update");
    }

    private MessageResponse toResponse(Message message, BookingStatus currentStatus) {
        boolean hidden = message.getStatus() == MessageStatus.HIDDEN;
        String body = hidden ? null : message.getBody();
        if (body != null && (currentStatus == null || !currentStatus.isContactVisible())) {
            body = ContactMasker.mask(body);
        }
        List<MessageAttachmentResponse> attachmentResponses = hidden
                ? List.of()
                : message.getAttachments().stream()
                        .map(attachment -> MessageAttachmentResponse.from(attachment, message.getId()))
                        .toList();
        return new MessageResponse(
                message.getId(),
                message.getConversationId(),
                message.getSenderId(),
                body,
                message.getStatus(),
                message.getCreatedAt(),
                message.getType(),
                attachmentResponses
        );
    }

    private String resolveRecipientId(Conversation conversation, BookingParticipants participants, String senderId) {
        if (senderId == null) {
            return null;
        }
        if (participants != null) {
            String recipient = senderId.equals(participants.customerId())
                    ? participants.providerId()
                    : participants.customerId();
            if (recipient != null && !recipient.equals(senderId)) {
                return recipient;
            }
            return null;
        }
        if (conversation == null) {
            return null;
        }
        String recipient = senderId.equals(conversation.getCustomerId())
                ? conversation.getProviderId()
                : conversation.getCustomerId();
        if (recipient == null || recipient.equals(senderId)) {
            return null;
        }
        return recipient;
    }

    private void notifyRecipient(Message message, String recipient, String bookingId) {
        if (message == null || message.getStatus() == MessageStatus.HIDDEN || recipient == null) {
            return;
        }
        try {
            notificationService.notify(new NotificationEvent(
                    NotificationType.NEW_MESSAGE,
                    recipient,
                    bookingId,
                    Map.of("conversationId", message.getConversationId())
            ));
        } catch (Exception ignored) {
        }
    }

    private void scheduleRealTimeMessagePush(
            MessageResponse response,
            String recipient,
            String bookingId,
            String listingId
    ) {
        if (recipient == null || response == null) {
            return;
        }
        RealTimeMessagePayload payload = RealTimeMessagePayload.from(response, bookingId, listingId);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    pushRealTimeMessageSafely(recipient, payload);
                }
            });
        } else {
            pushRealTimeMessageSafely(recipient, payload);
        }
    }

    private void scheduleRealTimeSystemMarkerPush(MessageResponse response, Conversation conversation) {
        if (response == null || conversation == null) {
            return;
        }
        RealTimeMessagePayload payload = RealTimeMessagePayload.from(
                response, conversation.getBookingId(), conversation.getListingId());
        List<String> targets = new ArrayList<>(2);
        if (conversation.getCustomerId() != null) {
            targets.add(conversation.getCustomerId());
        }
        if (conversation.getProviderId() != null && !conversation.getProviderId().equals(conversation.getCustomerId())) {
            targets.add(conversation.getProviderId());
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    targets.forEach(recipient -> pushRealTimeMessageSafely(recipient, payload));
                }
            });
        } else {
            targets.forEach(recipient -> pushRealTimeMessageSafely(recipient, payload));
        }
    }

    private void pushRealTimeMessageSafely(String recipient, RealTimeMessagePayload payload) {
        try {
            realTimeDeliveryService.pushMessage(recipient, payload);
        } catch (Exception ex) {
            log.warn("Real-time message delivery failed for messageId={} errorType={}",
                    payload.id(), ex.getClass().getSimpleName());
        }
    }

    private void scheduleModerationScore(String messageId) {
        if (messageId == null || messageId.isBlank()) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    submitModerationScore(messageId);
                }
            });
        } else {
            submitModerationScore(messageId);
        }
    }

    private void submitModerationScore(String messageId) {
        try {
            moderationExecutor.execute(() -> runModerationScore(messageId));
        } catch (Exception ex) {
            log.warn("Moderation scoring submission failed for messageId={} errorType={}",
                    messageId, ex.getClass().getSimpleName());
        }
    }

    private void runModerationScore(String messageId) {
        try {
            moderationService.scoreMessage(messageId);
        } catch (Exception ex) {
            log.warn("Moderation scoring failed for messageId={} errorType={}",
                    messageId, ex.getClass().getSimpleName());
        }
    }

    private ModerationMessageResponse toModerationResponse(Message message, Conversation conversation) {
        List<MessageAttachmentResponse> attachmentResponses = message.getAttachments().stream()
                .map(attachment -> MessageAttachmentResponse.from(attachment, message.getId()))
                .toList();
        return new ModerationMessageResponse(
                message.getId(), message.getConversationId(),
                conversation == null ? null : conversation.getBookingId(),
                conversation == null ? null : conversation.getListingId(),
                message.getSenderId(), message.getBody(), message.getBody(), message.getStatus(), message.isFlagged(),
                message.getFlagSource(), message.getHideReason(), message.getHiddenBy(),
                message.getHiddenAt(), message.getCreatedAt(), message.getType(), attachmentResponses);
    }

    private record PreBookingTarget(
            String chatKey,
            String listingId,
            String customerId,
            String providerId,
            String initiationSource
    ) {
    }

    private record UploadedAttachmentResult(MessageAttachment attachment, String publicId) {
    }

    private record SentMessageResult(Conversation conversation, MessageResponse message) {
    }
}
