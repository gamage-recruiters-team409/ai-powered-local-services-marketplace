package com.gamagerecruiters.marketplace;

import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import com.gamagerecruiters.marketplace.modules.admin.repository.AdminAuditLogRepository;
import com.gamagerecruiters.marketplace.modules.admin.repository.PlatformSettingRepository;
import com.gamagerecruiters.marketplace.modules.ai.repository.AiCacheRepository;
import com.gamagerecruiters.marketplace.modules.ai.repository.AiUsageRepository;
import com.gamagerecruiters.marketplace.modules.availability.repository.AvailabilityRuleRepository;
import com.gamagerecruiters.marketplace.modules.availability.repository.BlockedDateRepository;
import com.gamagerecruiters.marketplace.modules.auth.repository.AuthTokenRepository;
import com.gamagerecruiters.marketplace.modules.auth.repository.UserRepository;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationFilter;
import com.gamagerecruiters.marketplace.modules.booking.repository.BookingRepository;
import com.gamagerecruiters.marketplace.modules.booking.repository.CalendarFeedTokenRepository;
import com.gamagerecruiters.marketplace.modules.catalog.repository.CategoryRepository;
import com.gamagerecruiters.marketplace.modules.completion.repository.ServiceCompletionRepository;
import com.gamagerecruiters.marketplace.modules.customer.repository.CustomerAddressRepository;
import com.gamagerecruiters.marketplace.modules.customer.repository.CustomerFavouriteRepository;
import com.gamagerecruiters.marketplace.modules.customer.repository.ProfileImageCleanupRepository;
import com.gamagerecruiters.marketplace.modules.dispute.repository.DisputeRepository;
import com.gamagerecruiters.marketplace.modules.listing.repository.ListingMediaAssetRepository;
import com.gamagerecruiters.marketplace.modules.listing.repository.ListingRepository;
import com.gamagerecruiters.marketplace.modules.messaging.repository.AttachmentCleanupRecordRepository;
import com.gamagerecruiters.marketplace.modules.messaging.repository.ConversationRepository;
import com.gamagerecruiters.marketplace.modules.messaging.repository.MessageRepository;
import com.gamagerecruiters.marketplace.modules.moderation.ai.AiInteractionLogRepository;
import com.gamagerecruiters.marketplace.modules.moderation.repository.ModerationCaseRepository;
import com.gamagerecruiters.marketplace.modules.notification.repository.NotificationPreferenceRepository;
import com.gamagerecruiters.marketplace.modules.notification.repository.NotificationRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.DisputePayoutHoldRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.EarningsLedgerRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.BookingCancellationSettlementRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.PayoutAllocationRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.PayoutRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.PaymentRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.ProviderEarningsStateRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.RefundOperationRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.StripeWebhookEventRepository;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;
import com.gamagerecruiters.marketplace.modules.review.repository.ReviewRepository;
import com.gamagerecruiters.marketplace.modules.verification.repository.VerificationDocumentRepository;
import com.gamagerecruiters.marketplace.modules.verification.repository.ProviderVerificationRepository;
import org.springframework.transaction.PlatformTransactionManager;

@SpringBootTest
@ActiveProfiles("test")
class ApplicationContextRealStartupTest {

    @MockitoBean
    private UserRepository userRepository;

    @MockitoBean
    private AuthTokenRepository authTokenRepository;

    @MockitoBean
    private AvailabilityRuleRepository availabilityRuleRepository;

    @MockitoBean
    private BlockedDateRepository blockedDateRepository;

    @MockitoBean
    private CustomerAddressRepository customerAddressRepository;

    @MockitoBean
    private AdminAuditLogRepository adminAuditLogRepository;

    @MockitoBean
    private PlatformSettingRepository platformSettingRepository;

    @MockitoBean
    private AiCacheRepository aiCacheRepository;

    @MockitoBean
    private AiUsageRepository aiUsageRepository;

    @MockitoBean
    private ProviderProfileRepository providerProfileRepository;

    @MockitoBean
    private BookingRepository bookingRepository;

    @MockitoBean
    private CalendarFeedTokenRepository calendarFeedTokenRepository;

    @MockitoBean
    private CategoryRepository categoryRepository;

    @MockitoBean
    private ServiceCompletionRepository serviceCompletionRepository;

    @MockitoBean
    private CustomerFavouriteRepository customerFavouriteRepository;

    @MockitoBean
    private ProfileImageCleanupRepository profileImageCleanupRepository;

    @MockitoBean
    private DisputeRepository disputeRepository;

    @MockitoBean
    private ListingMediaAssetRepository listingMediaAssetRepository;

    @MockitoBean
    private ListingRepository listingRepository;

    @MockitoBean
    private BookingCancellationSettlementRepository bookingCancellationSettlementRepository;

    @MockitoBean
    private ConversationRepository conversationRepository;

    @MockitoBean
    private MessageRepository messageRepository;

    @MockitoBean
    private AttachmentCleanupRecordRepository attachmentCleanupRecordRepository;

    @MockitoBean
    private AiInteractionLogRepository aiInteractionLogRepository;

    @MockitoBean
    private ModerationCaseRepository moderationCaseRepository;

    @MockitoBean
    private NotificationPreferenceRepository notificationPreferenceRepository;

    @MockitoBean
    private NotificationRepository notificationRepository;

    @MockitoBean
    private DisputePayoutHoldRepository disputePayoutHoldRepository;

    @MockitoBean
    private EarningsLedgerRepository earningsLedgerRepository;

    @MockitoBean
    private PayoutAllocationRepository payoutAllocationRepository;

    @MockitoBean
    private PayoutRepository payoutRepository;

    @MockitoBean
    private PaymentRepository paymentRepository;

    @MockitoBean
    private ProviderEarningsStateRepository providerEarningsStateRepository;

    @MockitoBean
    private RefundOperationRepository refundOperationRepository;

    @MockitoBean
    private StripeWebhookEventRepository stripeWebhookEventRepository;

    @MockitoBean
    private ReviewRepository reviewRepository;

    @MockitoBean
    private MongoTemplate mongoTemplate;

    @MockitoBean
    private ProviderVerificationRepository providerVerificationRepository;

    @MockitoBean
    private VerificationDocumentRepository verificationDocumentRepository;

    @MockitoBean
    private PlatformTransactionManager transactionManager;

    @Autowired
    private ApplicationContext applicationContext;

    @Test
    @DisplayName("Verify real Spring context loads without circular dependencies and key security beans exist")
    void contextLoadsAndKeySecurityBeansExist() {
        assertNotNull(applicationContext.getBean(PasswordEncoder.class), "PasswordEncoder bean must exist");
        assertNotNull(applicationContext.getBean(JwtAuthenticationFilter.class), "JwtAuthenticationFilter bean must exist");
        assertNotNull(applicationContext.getBean(SecurityFilterChain.class), "SecurityFilterChain bean must exist");
    }
}