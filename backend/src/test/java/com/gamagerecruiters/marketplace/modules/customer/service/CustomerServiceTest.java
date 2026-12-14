package com.gamagerecruiters.marketplace.modules.customer.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.web.multipart.MultipartFile;

import com.mongodb.client.result.UpdateResult;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.exception.ResourceConflictException;
import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.modules.auth.domain.Role;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.customer.domain.CustomerAddress;
import com.gamagerecruiters.marketplace.modules.customer.domain.ProfileImageCleanupReason;
import com.gamagerecruiters.marketplace.modules.customer.domain.ProfileImageCleanupTask;
import com.gamagerecruiters.marketplace.modules.customer.dto.ChangePasswordRequest;
import com.gamagerecruiters.marketplace.modules.customer.dto.CustomerAddressRequest;
import com.gamagerecruiters.marketplace.modules.customer.dto.CustomerAddressResponse;
import com.gamagerecruiters.marketplace.modules.customer.dto.CustomerProfileResponse;
import com.gamagerecruiters.marketplace.modules.customer.dto.UpdateCustomerProfileRequest;
import com.gamagerecruiters.marketplace.modules.customer.repository.CustomerAddressRepository;

@ExtendWith(MockitoExtension.class)
class CustomerServiceTest {

    @Mock
    private UserInternalService userInternalService;

    @Mock
    private CustomerAddressRepository customerAddressRepository;

    @Mock
    private DistrictCatalog districtCatalog;

    @Mock
    private ObjectProvider<OpenBookingsChecker> openBookingsCheckerProvider;

    @Mock
    private OpenBookingsChecker openBookingsChecker;

    @Mock
    private CustomerProfileImageStorage profileImageStorage;

    @Mock
    private ProfileImageCleanupService cleanupService;

    @Mock
    private MongoTemplate mongoTemplate;

    private CustomerServiceImpl customerService;
    private ListAppender<ILoggingEvent> logAppender;

    @BeforeEach
    void setUp() {
        Logger logger = (Logger) LoggerFactory.getLogger(CustomerServiceImpl.class);
        logAppender = new ListAppender<>();
        logAppender.start();
        logger.addAppender(logAppender);

        customerService = new CustomerServiceImpl(
                userInternalService,
                customerAddressRepository,
                districtCatalog,
                openBookingsCheckerProvider,
                profileImageStorage,
                cleanupService,
                mongoTemplate,
                10
        );
    }

    @AfterEach
    void tearDown() {
        Logger logger = (Logger) LoggerFactory.getLogger(CustomerServiceImpl.class);
        if (logAppender != null) {
            logger.detachAppender(logAppender);
            logAppender.stop();
        }
    }

    private void assertErrorLog(String expectedOwnerUserId, String expectedPublicId, String expectedContext, String expectedReason) {
        List<ILoggingEvent> errorEvents = logAppender.list.stream()
                .filter(event -> event.getLevel() == Level.ERROR)
                .toList();
        assertFalse(errorEvents.isEmpty(), "Expected at least one ERROR log");
        boolean matched = errorEvents.stream().anyMatch(event -> {
            String msg = event.getFormattedMessage();
            return msg.contains("event=PROFILE_IMAGE_ORPHAN_UNRECOVERABLE")
                    && msg.contains("ownerUserId=" + expectedOwnerUserId)
                    && msg.contains("publicId=" + expectedPublicId)
                    && msg.contains("context=" + expectedContext)
                    && msg.contains("reason=" + expectedReason);
        });
        assertTrue(matched, "Expected ERROR log containing event=PROFILE_IMAGE_ORPHAN_UNRECOVERABLE, "
                + "ownerUserId=" + expectedOwnerUserId + ", publicId=" + expectedPublicId
                + ", context=" + expectedContext + ", reason=" + expectedReason);
    }

    private void assertNoErrorLog() {
        long errorCount = logAppender.list.stream()
                .filter(event -> event.getLevel() == Level.ERROR)
                .count();
        assertEquals(0, errorCount, "Expected no ERROR log to be emitted");
    }

    @Test
    @DisplayName("getProfile: Returns profile matching user in database")
    void shouldReturnCustomerProfile() {
        User user = new User();
        user.setId("c-1");
        user.setName("Kamal Perera");
        user.setEmail("kamal@marketplace.local");
        user.setPhone("+94771234567");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setEmailVerified(true);

        when(userInternalService.getById("c-1")).thenReturn(user);

        CustomerProfileResponse res = customerService.getProfile("c-1");
        assertEquals("c-1", res.id());
        assertEquals("Kamal Perera", res.fullName());
        assertEquals("kamal@marketplace.local", res.email());
        assertEquals("+94771234567", res.phone());
        assertEquals(Role.CUSTOMER, res.role());
        assertEquals(UserStatus.ACTIVE, res.status());
        assertTrue(res.emailVerified());
    }

    @Test
    @DisplayName("updateProfile: Delegates contact details update to UserInternalService")
    void shouldUpdateProfile() {
        User updated = new User();
        updated.setId("c-1");
        updated.setName("Kamal Silva");
        updated.setEmail("kamal@marketplace.local");
        updated.setPhone("+94779876543");
        updated.setRole(Role.CUSTOMER);
        updated.setStatus(UserStatus.ACTIVE);
        updated.setEmailVerified(true);

        when(userInternalService.updateContactDetails("c-1", "Kamal Silva", "0779876543")).thenReturn(updated);

        CustomerProfileResponse res = customerService.updateProfile(
                "c-1",
                new UpdateCustomerProfileRequest("Kamal Silva", "0779876543")
        );

        assertEquals("Kamal Silva", res.fullName());
        assertEquals("+94779876543", res.phone());
        verify(userInternalService).updateContactDetails("c-1", "Kamal Silva", "0779876543");
    }

    @Test
    @DisplayName("changePassword: Delegates password change to UserInternalService")
    void shouldChangePassword() {
        customerService.changePassword("c-1", new ChangePasswordRequest("OldPass123!", "NewPass123!"));
        verify(userInternalService).changePassword("c-1", "OldPass123!", "NewPass123!");
    }

    @Test
    @DisplayName("changePassword: Throws 400 PASSWORD_NOT_SET for Google-only user without passwordHash")
    void shouldRejectChangePasswordWhenPasswordNotSet() {
        User googleUser = new User();
        googleUser.setId("c-google");
        googleUser.setPasswordHash(null);
        when(userInternalService.getById("c-google")).thenReturn(googleUser);

        ApiException ex = assertThrows(
                ApiException.class,
                () -> customerService.changePassword("c-google", new ChangePasswordRequest("OldPass123!", "NewPass123!"))
        );
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        assertEquals("PASSWORD_NOT_SET", ex.getErrorCode());
        verify(userInternalService, never()).changePassword(any(), any(), any());
    }

    @Test
    @DisplayName("deactivateAccount: Throws 400 PASSWORD_NOT_SET for Google-only user without passwordHash")
    void shouldRejectDeactivateWhenPasswordNotSet() {
        User googleUser = new User();
        googleUser.setId("c-google");
        googleUser.setPasswordHash(null);
        when(userInternalService.getById("c-google")).thenReturn(googleUser);

        ApiException ex = assertThrows(
                ApiException.class,
                () -> customerService.deactivateAccount("c-google", new com.gamagerecruiters.marketplace.modules.customer.dto.DeactivateAccountRequest("AnyPass123!"))
        );
        assertEquals(HttpStatus.BAD_REQUEST, ex.getStatus());
        assertEquals("PASSWORD_NOT_SET", ex.getErrorCode());
        verify(userInternalService, never()).verifyPassword(any(), any());
    }

    @Test
    @DisplayName("createAddress: First address automatically becomes default and gets slot 1")
    void shouldMakeFirstAddressDefaultWithSlotOne() {
        when(districtCatalog.isValidDistrict("Colombo")).thenReturn(true);
        when(customerAddressRepository.findByCustomerIdOrderByCreatedAtAsc("c-1"))
                .thenReturn(List.of());
        when(customerAddressRepository.save(any(CustomerAddress.class))).thenAnswer(inv -> {
            CustomerAddress a = inv.getArgument(0);
            a.setId("addr-1");
            return a;
        });

        CustomerAddressRequest req = new CustomerAddressRequest(
                "Home",
                "123 Galle Road",
                "Apt 4B",
                "Colombo 03",
                "Colombo",
                "00300",
                false // Explicitly passed false, but first address must be default!
        );

        CustomerAddressResponse res = customerService.createAddress("c-1", req);
        assertNotNull(res);
        assertTrue(res.isDefault(), "First saved address must automatically be marked as default");
    }

    @Test
    @DisplayName("createAddress: Subsequent default address unsets previous default and allocates free slot")
    void shouldUnsetPreviousDefaultWhenNewDefaultCreated() {
        when(districtCatalog.isValidDistrict("Gampaha")).thenReturn(true);

        CustomerAddress existingDefault = new CustomerAddress();
        existingDefault.setId("addr-1");
        existingDefault.setCustomerId("c-1");
        existingDefault.setDefault(true);
        existingDefault.setSlot(1);

        when(customerAddressRepository.findByCustomerIdOrderByCreatedAtAsc("c-1"))
                .thenReturn(List.of(existingDefault));
        when(customerAddressRepository.save(any(CustomerAddress.class))).thenAnswer(inv -> {
            CustomerAddress a = inv.getArgument(0);
            if (a.getId() == null) {
                a.setId("addr-2");
            }
            return a;
        });

        CustomerAddressRequest req = new CustomerAddressRequest(
                "Office",
                "456 Kandy Road",
                null,
                "Kelaniya",
                "Gampaha",
                "11600",
                true
        );

        CustomerAddressResponse res = customerService.createAddress("c-1", req);
        assertTrue(res.isDefault());
        assertFalse(existingDefault.isDefault(), "Previous default address must be unset");
        verify(customerAddressRepository).save(existingDefault);
    }

    @Test
    @DisplayName("createAddress: Exceeding max addresses limit returns 409 Conflict")
    void shouldRejectAddressWhenLimitReached() {
        when(districtCatalog.isValidDistrict("Colombo")).thenReturn(true);

        List<CustomerAddress> tenAddresses = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            CustomerAddress a = new CustomerAddress();
            a.setId("addr-" + i);
            a.setCustomerId("c-1");
            a.setSlot(i);
            a.setDefault(i == 1);
            tenAddresses.add(a);
        }

        when(customerAddressRepository.findByCustomerIdOrderByCreatedAtAsc("c-1")).thenReturn(tenAddresses);

        CustomerAddressRequest req = new CustomerAddressRequest(
                "Work", "100 High Level Rd", null, "Nugegoda", "Colombo", null, false
        );

        ResourceConflictException ex = assertThrows(
                ResourceConflictException.class,
                () -> customerService.createAddress("c-1", req)
        );
        assertEquals("MAX_ADDRESSES_REACHED", ex.getErrorCode());
    }

    @Test
    @DisplayName("createAddress: Retries next slot on DuplicateKeyException for slot index")
    void shouldRetryNextSlotOnSlotDuplicateKeyException() {
        when(districtCatalog.isValidDistrict("Colombo")).thenReturn(true);

        CustomerAddress existing1 = new CustomerAddress();
        existing1.setId("addr-1");
        existing1.setCustomerId("c-1");
        existing1.setSlot(1);
        existing1.setDefault(true);

        CustomerAddress existing2 = new CustomerAddress();
        existing2.setId("addr-2");
        existing2.setCustomerId("c-1");
        existing2.setSlot(2);
        existing2.setDefault(false);

        // First attempt sees only existing1; tries slot 2, which conflicts
        // Second attempt sees both existing1 and existing2; tries slot 3 and succeeds
        when(customerAddressRepository.findByCustomerIdOrderByCreatedAtAsc("c-1"))
                .thenReturn(List.of(existing1))
                .thenReturn(List.of(existing1, existing2));

        when(customerAddressRepository.save(any(CustomerAddress.class)))
                .thenThrow(new DuplicateKeyException("E11000 duplicate key error collection: marketplace.customer_addresses index: " +
                        CustomerServiceImpl.SLOT_INDEX_NAME + " dup key: { customerId: \"c-1\", slot: 2 }"))
                .thenAnswer(inv -> {
                    CustomerAddress a = inv.getArgument(0);
                    a.setId("addr-3");
                    return a;
                });

        CustomerAddressRequest req = new CustomerAddressRequest(
                "Third", "300 Lake Rd", null, "Colombo", "Colombo", null, false
        );

        CustomerAddressResponse res = customerService.createAddress("c-1", req);
        assertNotNull(res);
        assertEquals("addr-3", res.id());
    }

    @Test
    @DisplayName("createAddress: Rethrows unknown duplicate key exception unchanged")
    void shouldRethrowUnknownDuplicateKeyException() {
        when(districtCatalog.isValidDistrict("Colombo")).thenReturn(true);
        when(customerAddressRepository.findByCustomerIdOrderByCreatedAtAsc("c-1")).thenReturn(List.of());
        when(customerAddressRepository.save(any(CustomerAddress.class)))
                .thenThrow(new DuplicateKeyException("E11000 duplicate key error collection: other_collection index: unknown_index_1"));

        CustomerAddressRequest req = new CustomerAddressRequest(
                "Home", "123 Galle Road", null, "Colombo", "Colombo", null, false
        );

        assertThrows(DuplicateKeyException.class, () -> customerService.createAddress("c-1", req));
    }

    @Test
    @DisplayName("createAddress: Lazily backfills legacy addresses without slots")
    void shouldLazilyBackfillLegacyAddressesWithoutSlots() {
        when(districtCatalog.isValidDistrict("Colombo")).thenReturn(true);

        CustomerAddress legacy1 = new CustomerAddress();
        legacy1.setId("legacy-1");
        legacy1.setCustomerId("c-1");
        legacy1.setSlot(null);
        legacy1.setDefault(true);

        when(customerAddressRepository.findByCustomerIdOrderByCreatedAtAsc("c-1"))
                .thenReturn(List.of(legacy1));

        when(customerAddressRepository.save(any(CustomerAddress.class))).thenAnswer(inv -> {
            CustomerAddress a = inv.getArgument(0);
            if (a.getId() == null) {
                a.setId("addr-new");
            }
            return a;
        });

        CustomerAddressRequest req = new CustomerAddressRequest(
                "New", "200 Baseline Rd", null, "Colombo", "Colombo", null, false
        );

        CustomerAddressResponse res = customerService.createAddress("c-1", req);
        assertNotNull(res);
        assertEquals(1, legacy1.getSlot(), "Legacy address must be assigned lowest free slot 1");
        verify(customerAddressRepository, times(2)).save(any(CustomerAddress.class)); // 1 backfill + 1 create
    }

    @Test
    @DisplayName("setDefaultAddress: Unsets previous default and marks target address default")
    void shouldSetTargetAddressAsDefault() {
        CustomerAddress currentDefault = new CustomerAddress();
        currentDefault.setId("addr-1");
        currentDefault.setCustomerId("c-1");
        currentDefault.setDefault(true);

        CustomerAddress target = new CustomerAddress();
        target.setId("addr-2");
        target.setCustomerId("c-1");
        target.setDefault(false);

        when(customerAddressRepository.findByIdAndCustomerId("addr-2", "c-1")).thenReturn(Optional.of(target));
        when(customerAddressRepository.findByCustomerIdAndIsDefaultTrue("c-1")).thenReturn(List.of(currentDefault));
        when(customerAddressRepository.save(any(CustomerAddress.class))).thenAnswer(inv -> inv.getArgument(0));

        CustomerAddressResponse res = customerService.setDefaultAddress("c-1", "addr-2");

        assertTrue(target.isDefault());
        assertFalse(currentDefault.isDefault());
        verify(customerAddressRepository).save(currentDefault);
        verify(customerAddressRepository).save(target);
    }

    @Test
    @DisplayName("setDefaultAddress: Retries up to 3 times on default index race and returns 409 if exhausted")
    void shouldReturn409WhenDefaultAddressRaceExhaustsRetries() {
        when(customerAddressRepository.findByIdAndCustomerId("addr-2", "c-1")).thenAnswer(inv -> {
            CustomerAddress a = new CustomerAddress();
            a.setId("addr-2");
            a.setCustomerId("c-1");
            a.setDefault(false);
            return Optional.of(a);
        });
        when(customerAddressRepository.findByCustomerIdAndIsDefaultTrue("c-1")).thenReturn(List.of());
        when(customerAddressRepository.findByCustomerIdOrderByCreatedAtAsc("c-1")).thenAnswer(inv -> {
            CustomerAddress a = new CustomerAddress();
            a.setId("addr-2");
            a.setCustomerId("c-1");
            a.setDefault(false);
            return List.of(a);
        });

        // Stub with doThrow on any(CustomerAddress.class) matching default index name
        org.mockito.Mockito.doThrow(new DuplicateKeyException("E11000 duplicate key error collection: marketplace.customer_addresses index: " +
                CustomerServiceImpl.DEFAULT_ADDRESS_INDEX_NAME + " dup key: { customerId: \"c-1\", isDefault: true }"))
                .when(customerAddressRepository).save(any(CustomerAddress.class));

        ApiException ex = assertThrows(
                ApiException.class,
                () -> customerService.setDefaultAddress("c-1", "addr-2")
        );
        assertEquals(HttpStatus.CONFLICT, ex.getStatus());
        assertEquals("CONCURRENT_MODIFICATION", ex.getErrorCode());
        // Exactly 4 save attempts: 3 retries to set target as default + 1 post-exhaustion self-heal attempt
        verify(customerAddressRepository, times(4)).save(any(CustomerAddress.class));
    }

    @Test
    @DisplayName("loweringLimit: Lowering limit hides or deletes nothing; existing addresses remain and new creates rejected")
    void shouldKeepAndReturnAllAddressesWhenLimitLowered() {
        // Customer already has 8 addresses, but service instance is configured with lower limit of 5
        CustomerServiceImpl restrictedService = new CustomerServiceImpl(
                userInternalService,
                customerAddressRepository,
                districtCatalog,
                openBookingsCheckerProvider,
                profileImageStorage,
                cleanupService,
                mongoTemplate,
                5 // Lower limit
        );

        List<CustomerAddress> eightAddresses = new ArrayList<>();
        for (int i = 1; i <= 8; i++) {
            CustomerAddress a = new CustomerAddress();
            a.setId("addr-" + i);
            a.setCustomerId("c-1");
            a.setSlot(i);
            a.setDefault(i == 1);
            eightAddresses.add(a);
        }

        when(customerAddressRepository.findByCustomerIdOrderByCreatedAtAsc("c-1")).thenReturn(eightAddresses);

        // All 8 addresses are still returned, none hidden or deleted
        List<CustomerAddressResponse> returned = restrictedService.getAddresses("c-1");
        assertEquals(8, returned.size(), "Lowering the limit must never hide existing addresses");

        // Attempting to create an address is rejected because count >= lower limit
        when(districtCatalog.isValidDistrict("Colombo")).thenReturn(true);
        ResourceConflictException ex = assertThrows(
                ResourceConflictException.class,
                () -> restrictedService.createAddress("c-1", new CustomerAddressRequest(
                        "New", "Street", null, "City", "Colombo", null, false
                ))
        );
        assertEquals("MAX_ADDRESSES_REACHED", ex.getErrorCode());
        verify(customerAddressRepository, never()).delete(any());
    }

    @Test
    @DisplayName("deleteAddress: Deleting default address promotes oldest remaining address")
    void shouldPromoteOldestRemainingAddressOnDefaultDelete() {
        CustomerAddress addressToDelete = new CustomerAddress();
        addressToDelete.setId("addr-1");
        addressToDelete.setCustomerId("c-1");
        addressToDelete.setDefault(true);

        CustomerAddress oldestRemaining = new CustomerAddress();
        oldestRemaining.setId("addr-2");
        oldestRemaining.setCustomerId("c-1");
        oldestRemaining.setDefault(false);
        oldestRemaining.setCreatedAt(Instant.parse("2026-11-01T10:00:00Z"));

        when(customerAddressRepository.findByIdAndCustomerId("addr-1", "c-1")).thenReturn(Optional.of(addressToDelete));
        when(customerAddressRepository.findFirstByCustomerIdOrderByCreatedAtAsc("c-1")).thenReturn(Optional.of(oldestRemaining));

        customerService.deleteAddress("c-1", "addr-1");

        verify(customerAddressRepository).delete(addressToDelete);
        assertTrue(oldestRemaining.isDefault(), "Oldest remaining address must be promoted to default");
        verify(customerAddressRepository).save(oldestRemaining);
    }

    @Test
    @DisplayName("uploadProfilePhoto: successfully uploads photo, updates DB with targeted set, and deletes old photo")
    void uploadProfilePhoto_success() {
        User userBefore = new User();
        userBefore.setId("c-1");
        userBefore.setName("Kamal");
        userBefore.setEmail("kamal@test.com");
        userBefore.setRole(Role.CUSTOMER);
        userBefore.setStatus(UserStatus.ACTIVE);
        userBefore.setProfileImagePublicId("old-public-id");
        userBefore.setProfileImageUrl("https://old.url/old.jpg");

        User userAfter = new User();
        userAfter.setId("c-1");
        userAfter.setName("Kamal");
        userAfter.setEmail("kamal@test.com");
        userAfter.setRole(Role.CUSTOMER);
        userAfter.setStatus(UserStatus.ACTIVE);
        userAfter.setProfileImagePublicId("new-public-id");
        userAfter.setProfileImageUrl("https://new.url/new.jpg");

        when(userInternalService.getById("c-1")).thenReturn(userBefore, userAfter);
        MockMultipartFile file = new MockMultipartFile("file", "photo.jpg", "image/jpeg", new byte[] { 1, 2, 3 });
        when(profileImageStorage.upload("c-1", file)).thenReturn(new StoredProfileImage("new-public-id", "https://new.url/new.jpg"));
        ProfileImageCleanupTask oldCleanupTask = new ProfileImageCleanupTask("old-public-id", "c-1", ProfileImageCleanupReason.REPLACED);
        when(cleanupService.schedule("old-public-id", "c-1", ProfileImageCleanupReason.REPLACED)).thenReturn(oldCleanupTask);
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(User.class)))
                .thenReturn(UpdateResult.acknowledged(1, 1L, null));

        CustomerProfileResponse res = customerService.uploadProfilePhoto("c-1", file);

        assertEquals("https://new.url/new.jpg", res.profileImageUrl());
        verify(cleanupService).attempt(oldCleanupTask);
    }

    @Test
    @DisplayName("uploadProfilePhoto: initial upload when expectedOldPublicId is null criteria checks profileImagePublicId is null")
    void uploadProfilePhoto_initialUpload_criteriaIncludesNullPublicId() {
        User userBefore = new User();
        userBefore.setId("c-1");
        userBefore.setRole(Role.CUSTOMER);
        userBefore.setStatus(UserStatus.ACTIVE);
        userBefore.setProfileImagePublicId(null);

        User userAfter = new User();
        userAfter.setId("c-1");
        userAfter.setRole(Role.CUSTOMER);
        userAfter.setStatus(UserStatus.ACTIVE);
        userAfter.setProfileImagePublicId("first-photo-id");
        userAfter.setProfileImageUrl("https://img.url/first.jpg");

        when(userInternalService.getById("c-1")).thenReturn(userBefore, userAfter);
        MockMultipartFile file = new MockMultipartFile("file", "photo.jpg", "image/jpeg", new byte[] { 1, 2, 3 });
        when(profileImageStorage.upload("c-1", file)).thenReturn(new StoredProfileImage("first-photo-id", "https://img.url/first.jpg"));
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(User.class)))
                .thenReturn(UpdateResult.acknowledged(1, 1L, null));

        customerService.uploadProfilePhoto("c-1", file);

        ArgumentCaptor<Query> queryCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).updateFirst(queryCaptor.capture(), any(Update.class), eq(User.class));
        Query captured = queryCaptor.getValue();
        assertEquals("c-1", captured.getQueryObject().get("_id"));
        assertEquals(Role.CUSTOMER, captured.getQueryObject().get("role"));
        assertEquals(UserStatus.ACTIVE, captured.getQueryObject().get("status"));
        assertTrue(captured.getQueryObject().containsKey("profileImagePublicId"));
        assertNull(captured.getQueryObject().get("profileImagePublicId"));
        verify(cleanupService, never()).schedule(any(), any(), eq(ProfileImageCleanupReason.REPLACED));
    }

    @Test
    @DisplayName("uploadProfilePhoto: replace existing photo criteria includes old public id and attempts cleanup")
    void uploadProfilePhoto_replaceExistingPhoto_criteriaIncludesOldPublicIdAndAttemptsCleanup() {
        User userBefore = new User();
        userBefore.setId("c-1");
        userBefore.setRole(Role.CUSTOMER);
        userBefore.setStatus(UserStatus.ACTIVE);
        userBefore.setProfileImagePublicId("old-1");

        User userAfter = new User();
        userAfter.setId("c-1");
        userAfter.setRole(Role.CUSTOMER);
        userAfter.setStatus(UserStatus.ACTIVE);
        userAfter.setProfileImagePublicId("new-2");
        userAfter.setProfileImageUrl("https://img.url/new-2.jpg");

        when(userInternalService.getById("c-1")).thenReturn(userBefore, userAfter);
        MockMultipartFile file = new MockMultipartFile("file", "photo.jpg", "image/jpeg", new byte[] { 1, 2, 3 });
        when(profileImageStorage.upload("c-1", file)).thenReturn(new StoredProfileImage("new-2", "https://img.url/new-2.jpg"));
        ProfileImageCleanupTask oldTask = new ProfileImageCleanupTask("old-1", "c-1", ProfileImageCleanupReason.REPLACED);
        when(cleanupService.schedule("old-1", "c-1", ProfileImageCleanupReason.REPLACED)).thenReturn(oldTask);
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(User.class)))
                .thenReturn(UpdateResult.acknowledged(1, 1L, null));

        CustomerProfileResponse response = customerService.uploadProfilePhoto("c-1", file);
        assertEquals("https://img.url/new-2.jpg", response.profileImageUrl());

        ArgumentCaptor<Query> queryCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).updateFirst(queryCaptor.capture(), any(Update.class), eq(User.class));
        assertEquals("old-1", queryCaptor.getValue().getQueryObject().get("profileImagePublicId"));
        verify(cleanupService).attempt(oldTask);
    }

    @Test
    @DisplayName("uploadProfilePhoto: rejects upload if customer account is not ACTIVE")
    void uploadProfilePhoto_inactiveAccount_throws403() {
        User suspendedUser = new User();
        suspendedUser.setId("c-1");
        suspendedUser.setRole(Role.CUSTOMER);
        suspendedUser.setStatus(UserStatus.SUSPENDED);
        when(userInternalService.getById("c-1")).thenReturn(suspendedUser);

        MockMultipartFile file = new MockMultipartFile("file", "photo.jpg", "image/jpeg", new byte[] { 1, 2, 3 });

        ApiException ex = assertThrows(ApiException.class, () -> customerService.uploadProfilePhoto("c-1", file));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
        assertEquals("ACCOUNT_INACTIVE", ex.getErrorCode());

        verify(profileImageStorage, never()).upload(any(), any());
        verify(mongoTemplate, never()).updateFirst(any(Query.class), any(Update.class), eq(User.class));
    }

    @Test
    @DisplayName("uploadProfilePhoto: DB update failure before applying triggers rollback of new image and throws 503")
    void uploadProfilePhoto_dbFailure_cleansUpNewImageAndThrows503() {
        User user = new User();
        user.setId("c-1");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setProfileImagePublicId("old-1");
        when(userInternalService.getById("c-1")).thenReturn(user);

        MockMultipartFile file = new MockMultipartFile("file", "photo.jpg", "image/jpeg", new byte[] { 1, 2, 3 });
        when(profileImageStorage.upload("c-1", file)).thenReturn(new StoredProfileImage("new-public-id", "https://new.url/new.jpg"));
        ProfileImageCleanupTask oldCleanupTask = new ProfileImageCleanupTask("old-1", "c-1", ProfileImageCleanupReason.REPLACED);
        when(cleanupService.schedule("old-1", "c-1", ProfileImageCleanupReason.REPLACED)).thenReturn(oldCleanupTask);
        ProfileImageCleanupTask rollbackTask = new ProfileImageCleanupTask("new-public-id", "c-1", ProfileImageCleanupReason.UPLOAD_ROLLBACK);
        when(cleanupService.schedule("new-public-id", "c-1", ProfileImageCleanupReason.UPLOAD_ROLLBACK)).thenReturn(rollbackTask);
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(User.class)))
                .thenThrow(new RuntimeException("Mongo connection drop"));

        User currentStillOld = new User();
        currentStillOld.setId("c-1");
        currentStillOld.setProfileImagePublicId("old-1");
        when(mongoTemplate.findOne(any(Query.class), eq(User.class))).thenReturn(currentStillOld);

        ApiException ex = assertThrows(ApiException.class, () -> customerService.uploadProfilePhoto("c-1", file));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());
        assertEquals("PROFILE_PHOTO_UPDATE_FAILED", ex.getErrorCode());

        ArgumentCaptor<Query> queryCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).updateFirst(queryCaptor.capture(), any(Update.class), eq(User.class));
        assertEquals("old-1", queryCaptor.getValue().getQueryObject().get("profileImagePublicId"));
        assertEquals(Role.CUSTOMER, queryCaptor.getValue().getQueryObject().get("role"));
        assertEquals(UserStatus.ACTIVE, queryCaptor.getValue().getQueryObject().get("status"));

        verify(cleanupService).attempt(rollbackTask);
    }

    @Test
    @DisplayName("uploadProfilePhoto: updateFirst throws AFTER applying (committed) treats as success and cleans up old image")
    void uploadProfilePhoto_updateFirstThrowsAfterApplying_successAndCleansUpOldImage() {
        User userBefore = new User();
        userBefore.setId("c-1");
        userBefore.setName("Kamal");
        userBefore.setEmail("kamal@test.com");
        userBefore.setRole(Role.CUSTOMER);
        userBefore.setStatus(UserStatus.ACTIVE);
        userBefore.setProfileImagePublicId("old-1");
        when(userInternalService.getById("c-1")).thenReturn(userBefore);

        MockMultipartFile file = new MockMultipartFile("file", "photo.jpg", "image/jpeg", new byte[] { 1, 2, 3 });
        when(profileImageStorage.upload("c-1", file)).thenReturn(new StoredProfileImage("new-public-id", "https://new.url/new.jpg"));
        ProfileImageCleanupTask oldCleanupTask = new ProfileImageCleanupTask("old-1", "c-1", ProfileImageCleanupReason.REPLACED);
        when(cleanupService.schedule("old-1", "c-1", ProfileImageCleanupReason.REPLACED)).thenReturn(oldCleanupTask);
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(User.class)))
                .thenThrow(new RuntimeException("Network timeout after write committed"));

        User currentCommitted = new User();
        currentCommitted.setId("c-1");
        currentCommitted.setName("Kamal");
        currentCommitted.setEmail("kamal@test.com");
        currentCommitted.setRole(Role.CUSTOMER);
        currentCommitted.setStatus(UserStatus.ACTIVE);
        currentCommitted.setProfileImagePublicId("new-public-id");
        currentCommitted.setProfileImageUrl("https://new.url/new.jpg");
        when(mongoTemplate.findOne(any(Query.class), eq(User.class))).thenReturn(currentCommitted);

        CustomerProfileResponse res = customerService.uploadProfilePhoto("c-1", file);
        assertEquals("https://new.url/new.jpg", res.profileImageUrl());

        // Verifies new image was NOT deleted or scheduled for rollback, and old image was attempted
        verify(cleanupService, never()).schedule(eq("new-public-id"), any(), any());
        verify(profileImageStorage, never()).delete("new-public-id");
        verify(cleanupService).attempt(oldCleanupTask);
    }

    @Test
    @DisplayName("uploadProfilePhoto: updateFirst throws and verification read throws leaves task PENDING and throws 503")
    void uploadProfilePhoto_updateFirstThrowsAndVerificationReadThrows_leavesPendingAndThrows503() {
        User user = new User();
        user.setId("c-1");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setProfileImagePublicId("old-1");
        when(userInternalService.getById("c-1")).thenReturn(user);

        MockMultipartFile file = new MockMultipartFile("file", "photo.jpg", "image/jpeg", new byte[] { 1, 2, 3 });
        when(profileImageStorage.upload("c-1", file)).thenReturn(new StoredProfileImage("new-public-id", "https://new.url/new.jpg"));
        ProfileImageCleanupTask oldCleanupTask = new ProfileImageCleanupTask("old-1", "c-1", ProfileImageCleanupReason.REPLACED);
        when(cleanupService.schedule("old-1", "c-1", ProfileImageCleanupReason.REPLACED)).thenReturn(oldCleanupTask);
        ProfileImageCleanupTask rollbackTask = new ProfileImageCleanupTask("new-public-id", "c-1", ProfileImageCleanupReason.UPLOAD_ROLLBACK);
        when(cleanupService.schedule("new-public-id", "c-1", ProfileImageCleanupReason.UPLOAD_ROLLBACK)).thenReturn(rollbackTask);
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(User.class)))
                .thenThrow(new RuntimeException("DB down"));
        when(mongoTemplate.findOne(any(Query.class), eq(User.class)))
                .thenThrow(new RuntimeException("DB still down"));

        ApiException ex = assertThrows(ApiException.class, () -> customerService.uploadProfilePhoto("c-1", file));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());
        assertEquals("PROFILE_PHOTO_UPDATE_FAILED", ex.getErrorCode());

        // Under uncertain DB outcome where verification read fails, NEVER delete the new image immediately
        verify(cleanupService, never()).attempt(rollbackTask);
    }

    @Test
    @DisplayName("uploadProfilePhoto: DB update matches 0 documents (race) rolls back new photo and throws 409 without cancelling old")
    void uploadProfilePhoto_raceConflict_rollsBackNewAndThrows409() {
        User userBefore = new User();
        userBefore.setId("c-1");
        userBefore.setRole(Role.CUSTOMER);
        userBefore.setStatus(UserStatus.ACTIVE);
        userBefore.setProfileImagePublicId("old-1");

        User userReloaded = new User();
        userReloaded.setId("c-1");
        userReloaded.setRole(Role.CUSTOMER);
        userReloaded.setStatus(UserStatus.ACTIVE);
        userReloaded.setProfileImagePublicId("concurrently-uploaded-id");

        when(userInternalService.getById("c-1")).thenReturn(userBefore, userReloaded);

        MockMultipartFile file = new MockMultipartFile("file", "photo.jpg", "image/jpeg", new byte[] { 1, 2, 3 });
        when(profileImageStorage.upload("c-1", file)).thenReturn(new StoredProfileImage("stale-new-id", "https://new.url/new.jpg"));
        ProfileImageCleanupTask oldCleanupTask = new ProfileImageCleanupTask("old-1", "c-1", ProfileImageCleanupReason.REPLACED);
        when(cleanupService.schedule("old-1", "c-1", ProfileImageCleanupReason.REPLACED)).thenReturn(oldCleanupTask);
        ProfileImageCleanupTask rollbackTask = new ProfileImageCleanupTask("stale-new-id", "c-1", ProfileImageCleanupReason.CONFLICT_ROLLBACK);
        when(cleanupService.schedule("stale-new-id", "c-1", ProfileImageCleanupReason.CONFLICT_ROLLBACK)).thenReturn(rollbackTask);
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(User.class)))
                .thenReturn(UpdateResult.acknowledged(0, 0L, null));

        ResourceConflictException ex = assertThrows(ResourceConflictException.class, () -> customerService.uploadProfilePhoto("c-1", file));
        assertEquals("PROFILE_PHOTO_CONFLICT", ex.getErrorCode());

        ArgumentCaptor<Query> queryCaptor = ArgumentCaptor.forClass(Query.class);
        verify(mongoTemplate).updateFirst(queryCaptor.capture(), any(Update.class), eq(User.class));
        assertEquals("old-1", queryCaptor.getValue().getQueryObject().get("profileImagePublicId"));
        assertEquals(Role.CUSTOMER, queryCaptor.getValue().getQueryObject().get("role"));
        assertEquals(UserStatus.ACTIVE, queryCaptor.getValue().getQueryObject().get("status"));

        verify(cleanupService).attempt(rollbackTask);
    }

    @Test
    @DisplayName("deleteProfilePhoto: unsets fields in DB and deletes image via cleanupService")
    void deleteProfilePhoto_withExistingPhoto_unsetsAndDeletes() {
        User user = new User();
        user.setId("c-1");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setProfileImagePublicId("existing-public-id");
        when(userInternalService.getById("c-1")).thenReturn(user);

        ProfileImageCleanupTask cleanupTask = new ProfileImageCleanupTask("existing-public-id", "c-1", ProfileImageCleanupReason.REMOVED);
        when(cleanupService.schedule("existing-public-id", "c-1", ProfileImageCleanupReason.REMOVED)).thenReturn(cleanupTask);
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(User.class)))
                .thenReturn(UpdateResult.acknowledged(1, 1L, null));

        customerService.deleteProfilePhoto("c-1");

        verify(mongoTemplate).updateFirst(any(Query.class), any(Update.class), eq(User.class));
        verify(cleanupService).attempt(cleanupTask);
    }

    @Test
    @DisplayName("deleteProfilePhoto: matchedCount 0 when photo already removed concurrently returns 204 no-op")
    void deleteProfilePhoto_matchedCount0_alreadyRemovedConcurrently_noop() {
        User userBefore = new User();
        userBefore.setId("c-1");
        userBefore.setRole(Role.CUSTOMER);
        userBefore.setStatus(UserStatus.ACTIVE);
        userBefore.setProfileImagePublicId("existing-public-id");

        User userReloaded = new User();
        userReloaded.setId("c-1");
        userReloaded.setRole(Role.CUSTOMER);
        userReloaded.setStatus(UserStatus.ACTIVE);
        userReloaded.setProfileImagePublicId(null);

        when(userInternalService.getById("c-1")).thenReturn(userBefore, userReloaded);
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(User.class)))
                .thenReturn(UpdateResult.acknowledged(0, 0L, null));

        assertDoesNotThrow(() -> customerService.deleteProfilePhoto("c-1"));
    }

    @Test
    @DisplayName("deleteProfilePhoto: matchedCount 0 when photo changed concurrently throws 409 without cancelling cleanup")
    void deleteProfilePhoto_matchedCount0_changedConcurrently_throws409() {
        User userBefore = new User();
        userBefore.setId("c-1");
        userBefore.setRole(Role.CUSTOMER);
        userBefore.setStatus(UserStatus.ACTIVE);
        userBefore.setProfileImagePublicId("old-public-id");

        User userReloaded = new User();
        userReloaded.setId("c-1");
        userReloaded.setRole(Role.CUSTOMER);
        userReloaded.setStatus(UserStatus.ACTIVE);
        userReloaded.setProfileImagePublicId("concurrent-different-id");

        when(userInternalService.getById("c-1")).thenReturn(userBefore, userReloaded);
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(User.class)))
                .thenReturn(UpdateResult.acknowledged(0, 0L, null));

        ResourceConflictException ex = assertThrows(ResourceConflictException.class, () -> customerService.deleteProfilePhoto("c-1"));
        assertEquals("PROFILE_PHOTO_CONFLICT", ex.getErrorCode());
    }

    @Test
    @DisplayName("deleteProfilePhoto: no existing photo is a no-op")
    void deleteProfilePhoto_noExistingPhoto_noop() {
        User user = new User();
        user.setId("c-1");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setProfileImagePublicId(null);
        when(userInternalService.getById("c-1")).thenReturn(user);

        customerService.deleteProfilePhoto("c-1");

        verify(mongoTemplate, never()).updateFirst(any(Query.class), any(Update.class), eq(User.class));
        verify(cleanupService, never()).schedule(any(), any(), any());
    }

    @Test
    @DisplayName("deleteProfilePhoto: rejects deletion if customer account is not ACTIVE")
    void deleteProfilePhoto_inactiveAccount_throws403() {
        User deactivated = new User();
        deactivated.setId("c-1");
        deactivated.setRole(Role.CUSTOMER);
        deactivated.setStatus(UserStatus.DEACTIVATED);
        when(userInternalService.getById("c-1")).thenReturn(deactivated);

        ApiException ex = assertThrows(ApiException.class, () -> customerService.deleteProfilePhoto("c-1"));
        assertEquals(HttpStatus.FORBIDDEN, ex.getStatus());
        assertEquals("ACCOUNT_INACTIVE", ex.getErrorCode());

        verify(mongoTemplate, never()).updateFirst(any(Query.class), any(Update.class), eq(User.class));
        verify(cleanupService, never()).schedule(any(), any(), any());
    }

    @Test
    @DisplayName("getProfile: includes profileImageUrl when set on User")
    void getProfile_includesProfileImageUrl() {
        User user = new User();
        user.setId("c-1");
        user.setName("Kamal");
        user.setEmail("kamal@test.com");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setProfileImageUrl("https://img.url/photo.jpg");

        when(userInternalService.getById("c-1")).thenReturn(user);

        CustomerProfileResponse res = customerService.getProfile("c-1");
        assertEquals("https://img.url/photo.jpg", res.profileImageUrl());
    }

    @Test
    @DisplayName("F2-B: deleteProfilePhoto fails safely when scheduling fails: no unset, photo preserved, throws 503")
    void deleteProfilePhoto_scheduleFails_doesNotUnsetAndThrows503() {
        User user = new User();
        user.setId("c-1");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setProfileImagePublicId("existing-public-id");
        when(userInternalService.getById("c-1")).thenReturn(user);

        when(cleanupService.schedule("existing-public-id", "c-1", ProfileImageCleanupReason.REMOVED))
                .thenThrow(new ProfileImageCleanupScheduleException("Mongo write failed"));

        ApiException ex = assertThrows(ApiException.class, () -> customerService.deleteProfilePhoto("c-1"));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());
        assertEquals("PROFILE_PHOTO_UPDATE_FAILED", ex.getErrorCode());

        verify(mongoTemplate, never()).updateFirst(any(Query.class), any(Update.class), eq(User.class));
    }

    @Test
    @DisplayName("F2-B (a): uploadProfilePhoto when scheduling old fails and delete returns false: logs ERROR with DELETE_RETURNED_FALSE and throws 503")
    void uploadProfilePhoto_scheduleOldFails_deleteReturnsFalse_logsErrorAndThrows503() {
        User user = new User();
        user.setId("c-1");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setProfileImagePublicId("old-1");
        when(userInternalService.getById("c-1")).thenReturn(user);

        MockMultipartFile file = new MockMultipartFile("file", "photo.jpg", "image/jpeg", new byte[] { 1, 2, 3 });
        when(profileImageStorage.upload("c-1", file)).thenReturn(new StoredProfileImage("new-2", "https://img.url/new-2.jpg"));
        when(cleanupService.schedule("old-1", "c-1", ProfileImageCleanupReason.REPLACED))
                .thenThrow(new ProfileImageCleanupScheduleException("Scheduling old photo cleanup failed"));
        when(profileImageStorage.delete("new-2")).thenReturn(false);

        ApiException ex = assertThrows(ApiException.class, () -> customerService.uploadProfilePhoto("c-1", file));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());
        assertEquals("PROFILE_PHOTO_UPDATE_FAILED", ex.getErrorCode());

        verify(profileImageStorage).delete("new-2");
        verify(mongoTemplate, never()).updateFirst(any(Query.class), any(Update.class), eq(User.class));
        assertErrorLog("c-1", "new-2", "REPLACE_SCHEDULE_FAILED", "DELETE_RETURNED_FALSE");
    }

    @Test
    @DisplayName("F2-B (d-replace): uploadProfilePhoto when scheduling old fails and delete returns true: no ERROR log and throws 503")
    void uploadProfilePhoto_scheduleOldFails_deleteReturnsTrue_noErrorLogAndThrows503() {
        User user = new User();
        user.setId("c-1");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setProfileImagePublicId("old-1");
        when(userInternalService.getById("c-1")).thenReturn(user);

        MockMultipartFile file = new MockMultipartFile("file", "photo.jpg", "image/jpeg", new byte[] { 1, 2, 3 });
        when(profileImageStorage.upload("c-1", file)).thenReturn(new StoredProfileImage("new-2", "https://img.url/new-2.jpg"));
        when(cleanupService.schedule("old-1", "c-1", ProfileImageCleanupReason.REPLACED))
                .thenThrow(new ProfileImageCleanupScheduleException("Scheduling old photo cleanup failed"));
        when(profileImageStorage.delete("new-2")).thenReturn(true);

        ApiException ex = assertThrows(ApiException.class, () -> customerService.uploadProfilePhoto("c-1", file));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());
        assertEquals("PROFILE_PHOTO_UPDATE_FAILED", ex.getErrorCode());

        verify(profileImageStorage).delete("new-2");
        verify(mongoTemplate, never()).updateFirst(any(Query.class), any(Update.class), eq(User.class));
        assertNoErrorLog();
    }

    @Test
    @DisplayName("F2-B (e): uploadProfilePhoto when scheduling old fails and delete throws: logs ERROR with exception class and throws 503")
    void uploadProfilePhoto_scheduleOldFails_deleteThrows_logsErrorWithClassNameAndThrows503() {
        User user = new User();
        user.setId("c-1");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setProfileImagePublicId("old-1");
        when(userInternalService.getById("c-1")).thenReturn(user);

        MockMultipartFile file = new MockMultipartFile("file", "photo.jpg", "image/jpeg", new byte[] { 1, 2, 3 });
        when(profileImageStorage.upload("c-1", file)).thenReturn(new StoredProfileImage("new-2", "https://img.url/new-2.jpg"));
        when(cleanupService.schedule("old-1", "c-1", ProfileImageCleanupReason.REPLACED))
                .thenThrow(new ProfileImageCleanupScheduleException("Scheduling old photo cleanup failed"));
        when(profileImageStorage.delete("new-2")).thenThrow(new RuntimeException("Cloudinary timeout"));

        ApiException ex = assertThrows(ApiException.class, () -> customerService.uploadProfilePhoto("c-1", file));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());
        assertEquals("PROFILE_PHOTO_UPDATE_FAILED", ex.getErrorCode());

        verify(mongoTemplate, never()).updateFirst(any(Query.class), any(Update.class), eq(User.class));
        assertErrorLog("c-1", "new-2", "REPLACE_SCHEDULE_FAILED", "RuntimeException");
        assertTrue(logAppender.list.stream().noneMatch(e -> e.getFormattedMessage().contains("Cloudinary timeout")));
    }

    @Test
    @DisplayName("F2-B (b): uploadProfilePhoto conflict rollback schedule fails and delete returns false: logs ERROR and throws 409")
    void uploadProfilePhoto_conflictRollbackScheduleFails_deleteReturnsFalse_logsErrorAndThrows409() {
        User userBefore = new User();
        userBefore.setId("c-1");
        userBefore.setRole(Role.CUSTOMER);
        userBefore.setStatus(UserStatus.ACTIVE);
        userBefore.setProfileImagePublicId("old-1");

        User userReloaded = new User();
        userReloaded.setId("c-1");
        userReloaded.setRole(Role.CUSTOMER);
        userReloaded.setStatus(UserStatus.ACTIVE);
        userReloaded.setProfileImagePublicId("concurrent-id");

        when(userInternalService.getById("c-1")).thenReturn(userBefore, userReloaded);

        MockMultipartFile file = new MockMultipartFile("file", "photo.jpg", "image/jpeg", new byte[] { 1, 2, 3 });
        when(profileImageStorage.upload("c-1", file)).thenReturn(new StoredProfileImage("stale-new-id", "https://new.url/new.jpg"));
        ProfileImageCleanupTask oldCleanupTask = new ProfileImageCleanupTask("old-1", "c-1", ProfileImageCleanupReason.REPLACED);
        when(cleanupService.schedule("old-1", "c-1", ProfileImageCleanupReason.REPLACED)).thenReturn(oldCleanupTask);
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(User.class)))
                .thenReturn(UpdateResult.acknowledged(0, 0L, null));
        when(cleanupService.schedule("stale-new-id", "c-1", ProfileImageCleanupReason.CONFLICT_ROLLBACK))
                .thenThrow(new ProfileImageCleanupScheduleException("Mongo dropped"));
        when(profileImageStorage.delete("stale-new-id")).thenReturn(false);

        ResourceConflictException ex = assertThrows(ResourceConflictException.class, () -> customerService.uploadProfilePhoto("c-1", file));
        assertEquals("PROFILE_PHOTO_CONFLICT", ex.getErrorCode());

        verify(profileImageStorage).delete("stale-new-id");
        assertErrorLog("c-1", "stale-new-id", "CONFLICT_ROLLBACK_SCHEDULE_FAILED", "DELETE_RETURNED_FALSE");
    }

    @Test
    @DisplayName("F2-B (d-conflict): uploadProfilePhoto conflict rollback schedule fails and delete returns true: no ERROR log and throws 409")
    void uploadProfilePhoto_conflictRollbackScheduleFails_deleteReturnsTrue_noErrorLogAndThrows409() {
        User userBefore = new User();
        userBefore.setId("c-1");
        userBefore.setRole(Role.CUSTOMER);
        userBefore.setStatus(UserStatus.ACTIVE);
        userBefore.setProfileImagePublicId("old-1");

        User userReloaded = new User();
        userReloaded.setId("c-1");
        userReloaded.setRole(Role.CUSTOMER);
        userReloaded.setStatus(UserStatus.ACTIVE);
        userReloaded.setProfileImagePublicId("concurrent-id");

        when(userInternalService.getById("c-1")).thenReturn(userBefore, userReloaded);

        MockMultipartFile file = new MockMultipartFile("file", "photo.jpg", "image/jpeg", new byte[] { 1, 2, 3 });
        when(profileImageStorage.upload("c-1", file)).thenReturn(new StoredProfileImage("stale-new-id", "https://new.url/new.jpg"));
        ProfileImageCleanupTask oldCleanupTask = new ProfileImageCleanupTask("old-1", "c-1", ProfileImageCleanupReason.REPLACED);
        when(cleanupService.schedule("old-1", "c-1", ProfileImageCleanupReason.REPLACED)).thenReturn(oldCleanupTask);
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(User.class)))
                .thenReturn(UpdateResult.acknowledged(0, 0L, null));
        when(cleanupService.schedule("stale-new-id", "c-1", ProfileImageCleanupReason.CONFLICT_ROLLBACK))
                .thenThrow(new ProfileImageCleanupScheduleException("Mongo dropped"));
        when(profileImageStorage.delete("stale-new-id")).thenReturn(true);

        ResourceConflictException ex = assertThrows(ResourceConflictException.class, () -> customerService.uploadProfilePhoto("c-1", file));
        assertEquals("PROFILE_PHOTO_CONFLICT", ex.getErrorCode());

        verify(profileImageStorage).delete("stale-new-id");
        assertNoErrorLog();
    }

    @Test
    @DisplayName("F2-B (c): uploadProfilePhoto uncertain write unapplied schedule fails and delete returns false: logs ERROR and throws 503")
    void uploadProfilePhoto_uncertainWriteUnapplied_scheduleFails_deleteReturnsFalse_logsErrorAndThrows503() {
        User user = new User();
        user.setId("c-1");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setProfileImagePublicId("old-1");
        when(userInternalService.getById("c-1")).thenReturn(user);

        MockMultipartFile file = new MockMultipartFile("file", "photo.jpg", "image/jpeg", new byte[] { 1, 2, 3 });
        when(profileImageStorage.upload("c-1", file)).thenReturn(new StoredProfileImage("new-public-id", "https://new.url/new.jpg"));
        ProfileImageCleanupTask oldCleanupTask = new ProfileImageCleanupTask("old-1", "c-1", ProfileImageCleanupReason.REPLACED);
        when(cleanupService.schedule("old-1", "c-1", ProfileImageCleanupReason.REPLACED)).thenReturn(oldCleanupTask);
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(User.class)))
                .thenThrow(new RuntimeException("DB dropped write"));

        User currentStillOld = new User();
        currentStillOld.setId("c-1");
        currentStillOld.setRole(Role.CUSTOMER);
        currentStillOld.setStatus(UserStatus.ACTIVE);
        currentStillOld.setProfileImagePublicId("old-1");
        when(mongoTemplate.findOne(any(Query.class), eq(User.class))).thenReturn(currentStillOld);

        when(cleanupService.schedule("new-public-id", "c-1", ProfileImageCleanupReason.UPLOAD_ROLLBACK))
                .thenThrow(new ProfileImageCleanupScheduleException("Mongo write failed"));
        when(profileImageStorage.delete("new-public-id")).thenReturn(false);

        ApiException ex = assertThrows(ApiException.class, () -> customerService.uploadProfilePhoto("c-1", file));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());
        assertEquals("PROFILE_PHOTO_UPDATE_FAILED", ex.getErrorCode());

        verify(profileImageStorage).delete("new-public-id");
        assertErrorLog("c-1", "new-public-id", "UNCERTAIN_WRITE_UNAPPLIED_SCHEDULE_FAILED", "DELETE_RETURNED_FALSE");
    }

    @Test
    @DisplayName("F2-B (d-uncertain): uploadProfilePhoto uncertain write unapplied schedule fails and delete returns true: no ERROR log and throws 503")
    void uploadProfilePhoto_uncertainWriteUnapplied_scheduleFails_deleteReturnsTrue_noErrorLogAndThrows503() {
        User user = new User();
        user.setId("c-1");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setProfileImagePublicId("old-1");
        when(userInternalService.getById("c-1")).thenReturn(user);

        MockMultipartFile file = new MockMultipartFile("file", "photo.jpg", "image/jpeg", new byte[] { 1, 2, 3 });
        when(profileImageStorage.upload("c-1", file)).thenReturn(new StoredProfileImage("new-public-id", "https://new.url/new.jpg"));
        ProfileImageCleanupTask oldCleanupTask = new ProfileImageCleanupTask("old-1", "c-1", ProfileImageCleanupReason.REPLACED);
        when(cleanupService.schedule("old-1", "c-1", ProfileImageCleanupReason.REPLACED)).thenReturn(oldCleanupTask);
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(User.class)))
                .thenThrow(new RuntimeException("DB dropped write"));

        User currentStillOld = new User();
        currentStillOld.setId("c-1");
        currentStillOld.setRole(Role.CUSTOMER);
        currentStillOld.setStatus(UserStatus.ACTIVE);
        currentStillOld.setProfileImagePublicId("old-1");
        when(mongoTemplate.findOne(any(Query.class), eq(User.class))).thenReturn(currentStillOld);

        when(cleanupService.schedule("new-public-id", "c-1", ProfileImageCleanupReason.UPLOAD_ROLLBACK))
                .thenThrow(new ProfileImageCleanupScheduleException("Mongo write failed"));
        when(profileImageStorage.delete("new-public-id")).thenReturn(true);

        ApiException ex = assertThrows(ApiException.class, () -> customerService.uploadProfilePhoto("c-1", file));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());
        assertEquals("PROFILE_PHOTO_UPDATE_FAILED", ex.getErrorCode());

        verify(profileImageStorage).delete("new-public-id");
        assertNoErrorLog();
    }

    @Test
    @DisplayName("F2-B: uploadProfilePhoto uncertain write read fails and schedule fails: does NOT delete new photo and throws 503")
    void uploadProfilePhoto_uncertainWrite_readFailsAndScheduleFails_doesNotDeleteNewAndThrows503() {
        User user = new User();
        user.setId("c-1");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setProfileImagePublicId("old-1");
        when(userInternalService.getById("c-1")).thenReturn(user);

        MockMultipartFile file = new MockMultipartFile("file", "photo.jpg", "image/jpeg", new byte[] { 1, 2, 3 });
        when(profileImageStorage.upload("c-1", file)).thenReturn(new StoredProfileImage("new-public-id", "https://new.url/new.jpg"));
        ProfileImageCleanupTask oldCleanupTask = new ProfileImageCleanupTask("old-1", "c-1", ProfileImageCleanupReason.REPLACED);
        when(cleanupService.schedule("old-1", "c-1", ProfileImageCleanupReason.REPLACED)).thenReturn(oldCleanupTask);
        when(mongoTemplate.updateFirst(any(Query.class), any(Update.class), eq(User.class)))
                .thenThrow(new RuntimeException("DB down"));
        when(mongoTemplate.findOne(any(Query.class), eq(User.class)))
                .thenThrow(new RuntimeException("DB still down"));
        when(cleanupService.schedule("new-public-id", "c-1", ProfileImageCleanupReason.UPLOAD_ROLLBACK))
                .thenThrow(new ProfileImageCleanupScheduleException("Mongo write failed"));

        ApiException ex = assertThrows(ApiException.class, () -> customerService.uploadProfilePhoto("c-1", file));
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, ex.getStatus());
        assertEquals("PROFILE_PHOTO_UPDATE_FAILED", ex.getErrorCode());

        verify(profileImageStorage, never()).delete("new-public-id");
    }

    @Test
    @DisplayName("getProfile returns passwordSet=false when passwordHash is null")
    void getProfile_nullPasswordHash_returnsPasswordSetFalse() {
        User user = new User();
        user.setId("c-null-pw");
        user.setName("Google User");
        user.setEmail("google@example.com");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setPasswordHash(null);

        when(userInternalService.getById("c-null-pw")).thenReturn(user);

        CustomerProfileResponse res = customerService.getProfile("c-null-pw");
        assertFalse(res.passwordSet());
    }

    @Test
    @DisplayName("getProfile returns passwordSet=false when passwordHash is blank")
    void getProfile_blankPasswordHash_returnsPasswordSetFalse() {
        User user = new User();
        user.setId("c-blank-pw");
        user.setName("Blank Pw");
        user.setEmail("blank@example.com");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setPasswordHash("   ");

        when(userInternalService.getById("c-blank-pw")).thenReturn(user);

        CustomerProfileResponse res = customerService.getProfile("c-blank-pw");
        assertFalse(res.passwordSet());
    }

    @Test
    @DisplayName("getProfile returns passwordSet=true when passwordHash is non-blank")
    void getProfile_nonBlankPasswordHash_returnsPasswordSetTrue() {
        User user = new User();
        user.setId("c-set-pw");
        user.setName("Pw User");
        user.setEmail("pw@example.com");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setPasswordHash("hashed-value");

        when(userInternalService.getById("c-set-pw")).thenReturn(user);

        CustomerProfileResponse res = customerService.getProfile("c-set-pw");
        assertTrue(res.passwordSet());
    }

    @Test
    @DisplayName("updateProfile preserves passwordSet=false when passwordHash is null")
    void updateProfile_nullPasswordHash_returnsPasswordSetFalse() {
        User user = new User();
        user.setId("c-upd-pw");
        user.setName("Old Name");
        user.setEmail("upd@example.com");
        user.setRole(Role.CUSTOMER);
        user.setStatus(UserStatus.ACTIVE);
        user.setPasswordHash(null);

        when(userInternalService.updateContactDetails("c-upd-pw", "New Name", null)).thenReturn(user);

        CustomerProfileResponse res = customerService.updateProfile(
                "c-upd-pw",
                new com.gamagerecruiters.marketplace.modules.customer.dto.UpdateCustomerProfileRequest("New Name", null)
        );
        assertFalse(res.passwordSet());
    }
}
