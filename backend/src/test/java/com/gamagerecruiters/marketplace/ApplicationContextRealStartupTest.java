package com.gamagerecruiters.marketplace;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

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
import org.springframework.transaction.PlatformTransactionManager;

import com.gamagerecruiters.marketplace.modules.admin.repository.AdminAuditLogRepository;
import com.gamagerecruiters.marketplace.modules.admin.repository.PlatformSettingRepository;
import com.gamagerecruiters.marketplace.modules.auth.repository.AuthTokenRepository;
import com.gamagerecruiters.marketplace.modules.auth.repository.UserRepository;
import com.gamagerecruiters.marketplace.modules.auth.security.JwtAuthenticationFilter;
import com.gamagerecruiters.marketplace.modules.auth.security.RateLimitExceededException;
import com.gamagerecruiters.marketplace.modules.auth.security.RateLimitService;
import com.gamagerecruiters.marketplace.modules.availability.repository.AvailabilityRuleRepository;
import com.gamagerecruiters.marketplace.modules.availability.repository.BlockedDateRepository;
import com.gamagerecruiters.marketplace.modules.booking.repository.BookingRepository;
import com.gamagerecruiters.marketplace.modules.booking.repository.CalendarFeedTokenRepository;
import com.gamagerecruiters.marketplace.modules.catalog.repository.CategoryRepository;
import com.gamagerecruiters.marketplace.modules.completion.repository.ServiceCompletionRepository;
import com.gamagerecruiters.marketplace.modules.customer.repository.CustomerAddressRepository;
import com.gamagerecruiters.marketplace.modules.customer.repository.CustomerFavouriteRepository;
import com.gamagerecruiters.marketplace.modules.customer.repository.ProfileImageCleanupRepository;
import com.gamagerecruiters.marketplace.modules.customer.service.BookingOpenBookingsChecker;
import com.gamagerecruiters.marketplace.modules.customer.service.CustomerProfileImageStorage;
import com.gamagerecruiters.marketplace.modules.customer.service.FavouriteListingLookupAdapter;
import com.gamagerecruiters.marketplace.modules.customer.service.ProfileImageCleanupService;
import com.gamagerecruiters.marketplace.modules.dispute.port.PayoutHoldPort;
import com.gamagerecruiters.marketplace.modules.dispute.repository.DisputeRepository;
import com.gamagerecruiters.marketplace.modules.listing.repository.ListingMediaAssetRepository;
import com.gamagerecruiters.marketplace.modules.listing.repository.ListingRepository;
import com.gamagerecruiters.marketplace.modules.listing.service.CatalogCategoryLookupAdapter;
import com.gamagerecruiters.marketplace.modules.listing.service.CloudinaryListingMediaStorageService;
import com.gamagerecruiters.marketplace.modules.listing.service.ListingMediaLifecycleCoordinator;
import com.gamagerecruiters.marketplace.modules.listing.service.ListingMediaUploadService;
import com.gamagerecruiters.marketplace.modules.listing.service.ListingRatingPort;
import com.gamagerecruiters.marketplace.modules.listing.service.ProviderVerificationLookupAdapter;
import com.gamagerecruiters.marketplace.modules.listing.service.ReviewListingRatingAdapter;
import com.gamagerecruiters.marketplace.modules.messaging.repository.ConversationRepository;
import com.gamagerecruiters.marketplace.modules.messaging.repository.MessageRepository;
import com.gamagerecruiters.marketplace.modules.moderation.ai.AiInteractionLogRepository;
import com.gamagerecruiters.marketplace.modules.moderation.repository.ModerationCaseRepository;
import com.gamagerecruiters.marketplace.modules.notification.repository.NotificationPreferenceRepository;
import com.gamagerecruiters.marketplace.modules.notification.repository.NotificationRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.DisputePayoutHoldRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.EarningsLedgerRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.PaymentRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.BookingCancellationSettlementRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.PayoutAllocationRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.PayoutRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.ProviderEarningsStateRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.RefundOperationRepository;
import com.gamagerecruiters.marketplace.modules.payment.repository.StripeWebhookEventRepository;
import com.gamagerecruiters.marketplace.modules.payment.service.DisputePayoutHoldAdapter;
import com.gamagerecruiters.marketplace.modules.provider.repository.ProviderProfileRepository;
import com.gamagerecruiters.marketplace.modules.review.repository.ReviewRepository;
import com.gamagerecruiters.marketplace.modules.review.service.ReviewRatingFacade;
import com.gamagerecruiters.marketplace.modules.verification.repository.ProviderVerificationRepository;
import com.gamagerecruiters.marketplace.modules.verification.repository.VerificationDocumentRepository;
import com.gamagerecruiters.marketplace.modules.verification.service.ProviderVerificationFacade;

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
        private DisputeRepository disputeRepository;

        @MockitoBean
        private CategoryRepository categoryRepository;

        @MockitoBean
        private BookingRepository bookingRepository;
        
        @MockitoBean
        private CalendarFeedTokenRepository calendarFeedTokenRepository;

        @MockitoBean
        private CustomerAddressRepository customerAddressRepository;

        @MockitoBean
        private CustomerFavouriteRepository customerFavouriteRepository;

        @MockitoBean
        private ProfileImageCleanupRepository profileImageCleanupRepository;

        @MockitoBean
        private ProviderProfileRepository providerProfileRepository;

        @MockitoBean
        private AdminAuditLogRepository adminAuditLogRepository;

        @MockitoBean
        private PlatformSettingRepository platformSettingRepository;

        @MockitoBean
        private ServiceCompletionRepository serviceCompletionRepository;

        @MockitoBean
        private ReviewRepository reviewRepository;

        @MockitoBean
        private VerificationDocumentRepository verificationDocumentRepository;

        @MockitoBean
        private ProviderVerificationRepository providerVerificationRepository;

        @MockitoBean
        private PaymentRepository paymentRepository;

    @MockitoBean
    private BookingCancellationSettlementRepository bookingCancellationSettlementRepository;

        @MockitoBean
        private DisputePayoutHoldRepository disputePayoutHoldRepository;

        @MockitoBean
        private ListingRepository listingRepository;

        @MockitoBean
        private ListingMediaAssetRepository listingMediaAssetRepository;

        @MockitoBean
        private ConversationRepository conversationRepository;

        @MockitoBean
        private MessageRepository messageRepository;

        @MockitoBean
        private AiInteractionLogRepository aiInteractionLogRepository;

        @MockitoBean
        private ModerationCaseRepository moderationCaseRepository;

        @MockitoBean
        private NotificationRepository notificationRepository;

        @MockitoBean
        private NotificationPreferenceRepository notificationPreferenceRepository;

        @MockitoBean
        private EarningsLedgerRepository earningsLedgerRepository;

        @MockitoBean
        private ProviderEarningsStateRepository providerEarningsStateRepository;

        // Isolates refund operation persistence in the startup test.
        @MockitoBean
        private RefundOperationRepository refundOperationRepository;

        // Isolates Stripe webhook persistence in the startup test.
        @MockitoBean
        private StripeWebhookEventRepository stripeWebhookEventRepository;

        @MockitoBean
        private PayoutRepository payoutRepository;

        @MockitoBean
        private PayoutAllocationRepository payoutAllocationRepository;

        // Provides a transaction manager dependency for the startup test context.
        @MockitoBean
        private PlatformTransactionManager transactionManager;

        @MockitoBean
        private MongoTemplate mongoTemplate;

        @Autowired
        private ApplicationContext applicationContext;

        @Test
        @DisplayName("Verify real Spring context loads without circular dependencies and key security beans exist")
        void contextLoadsAndKeySecurityBeansExist() {
                assertNotNull(
                                applicationContext.getBean(PasswordEncoder.class),
                                "PasswordEncoder bean must exist");

                assertNotNull(
                                applicationContext.getBean(JwtAuthenticationFilter.class),
                                "JwtAuthenticationFilter bean must exist");

                assertNotNull(
                                applicationContext.getBean(SecurityFilterChain.class),
                                "SecurityFilterChain bean must exist");

                assertNotNull(
                                applicationContext.getBean(RateLimitService.class),
                                "RateLimitService bean must exist");

                assertNotNull(
                                applicationContext.getBean(BookingOpenBookingsChecker.class),
                                "BookingOpenBookingsChecker bean must exist");

                assertNotNull(
                                applicationContext.getBean(CatalogCategoryLookupAdapter.class),
                                "CatalogCategoryLookupAdapter bean must exist");

                assertNotNull(
                                applicationContext.getBean(ProviderVerificationFacade.class),
                                "ProviderVerificationFacade bean must exist");

                assertNotNull(
                                applicationContext.getBean(ProviderVerificationLookupAdapter.class),
                                "ProviderVerificationLookupAdapter bean must exist");

                assertNotNull(
                                applicationContext.getBean(FavouriteListingLookupAdapter.class),
                                "FavouriteListingLookupAdapter bean must exist");

                assertNotNull(
                                applicationContext.getBean(CustomerProfileImageStorage.class),
                                "CustomerProfileImageStorage bean must exist");

                assertNotNull(
                                applicationContext.getBean(ProfileImageCleanupService.class),
                                "ProfileImageCleanupService bean must exist");

                assertInstanceOf(
                                DisputePayoutHoldAdapter.class,
                                applicationContext.getBean(PayoutHoldPort.class),
                                "WP06 must use the real WP07 payout hold adapter");

                assertNotNull(
                                applicationContext.getBean(ReviewRatingFacade.class),
                                "ReviewRatingFacade bean must exist");

                assertInstanceOf(
                                ReviewListingRatingAdapter.class,
                                applicationContext.getBean(ListingRatingPort.class),
                                "WP03 must wire the real WP08 review rating adapter");

                assertInstanceOf(
                                CloudinaryListingMediaStorageService.class,
                                applicationContext.getBean(ListingMediaUploadService.class),
                                "WP03 must wire the real Cloudinary listing media upload service");

                ListingMediaLifecycleCoordinator mediaCoordinator =
                                applicationContext.getBean(ListingMediaLifecycleCoordinator.class);
                assertNotNull(mediaCoordinator, "ListingMediaLifecycleCoordinator bean must exist");
                assertEquals(
                                true,
                                mediaCoordinator.isPersistentBacked(),
                                "ListingMediaLifecycleCoordinator must be backed by persistent ListingMediaAssetRepository");
        }

        @Test
        @DisplayName("RateLimitService bean uses real default properties (5 requests per 15 minutes for sensitive)")
        void rateLimitServiceUsesDefaultSensitiveProperties() {
                RateLimitService rateLimiter = applicationContext.getBean(RateLimitService.class);

                assertNotNull(
                                rateLimiter,
                                "RateLimitService bean must exist");

                String testUserId = "real-props-sensitive-user";

                for (int i = 0; i < 5; i++) {
                        assertDoesNotThrow(
                                        () -> rateLimiter.checkSensitive(testUserId));
                }

                RateLimitExceededException ex = assertThrows(
                                RateLimitExceededException.class,
                                () -> rateLimiter.checkSensitive(testUserId));

                assertEquals("RATE_LIMITED", ex.getErrorCode());
        }
}
