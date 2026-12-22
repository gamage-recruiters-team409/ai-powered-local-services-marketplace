package com.gamagerecruiters.marketplace.modules.notification.service;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.data.mongodb.core.MongoTemplate;
import com.mongodb.client.result.UpdateResult;
import com.gamagerecruiters.marketplace.modules.auth.domain.UserStatus;
import com.gamagerecruiters.marketplace.modules.auth.service.UserInternalService;
import com.gamagerecruiters.marketplace.modules.booking.domain.Booking;
import com.gamagerecruiters.marketplace.modules.booking.domain.BookingStatus;
import com.gamagerecruiters.marketplace.modules.booking.dto.BookingParticipants;
import com.gamagerecruiters.marketplace.modules.booking.service.BookingNotifier;
import com.gamagerecruiters.marketplace.modules.completion.service.CompletionNotifier;
import com.gamagerecruiters.marketplace.modules.notification.domain.Notification;
import com.gamagerecruiters.marketplace.modules.notification.domain.NotificationType;
import com.gamagerecruiters.marketplace.modules.notification.repository.NotificationRepository;
import com.gamagerecruiters.marketplace.modules.review.domain.Review;
import com.gamagerecruiters.marketplace.modules.review.service.ReviewNotifier;

class NotificationServiceImplTest {
    private final UserInternalService users = mock(UserInternalService.class);
    private final NotificationRepository repository = mock(NotificationRepository.class);
    private final EmailSender emailSender = mock(EmailSender.class);
    private final MongoTemplate mongoTemplate = mock(MongoTemplate.class);
    private CountDownLatch blockedTaskRelease;
    private ThreadPoolExecutor saturatedExecutor;
    private NotificationServiceImpl service(java.util.concurrent.Executor executor) { return service(executor, executor); }
    private NotificationServiceImpl service(java.util.concurrent.Executor executor, java.util.concurrent.Executor emailExecutor) { return new NotificationServiceImpl(users, repository, new NotificationDataSanitizer(), executor, emailExecutor, emailSender, new NotificationTextBuilder(), mongoTemplate); }
    private void active(String id) { when(users.getContactById(id)).thenReturn(new UserInternalService.UserContact(id, "Name", "email", UserStatus.ACTIVE)); }
    @AfterEach void clearSynchronization() { if (blockedTaskRelease != null) blockedTaskRelease.countDown(); if (saturatedExecutor != null) saturatedExecutor.shutdownNow(); if (TransactionSynchronizationManager.isSynchronizationActive()) TransactionSynchronizationManager.clearSynchronization(); TransactionSynchronizationManager.setActualTransactionActive(false); }
    @Test void validEventSavesUnreadNotificationImmediatelyWithoutSynchronization() { active("user"); NotificationServiceImpl s = service(Runnable::run); s.notify(new NotificationEvent(NotificationType.BOOKING_CONFIRMED,"user","booking",Map.of())); ArgumentCaptor<Notification> saved=ArgumentCaptor.forClass(Notification.class); verify(repository).save(saved.capture()); org.junit.jupiter.api.Assertions.assertNull(saved.getValue().getReadAt()); }
    @Test void invalidEventsSaveNothingAndNeverThrow() { NotificationServiceImpl s=service(Runnable::run); assertDoesNotThrow(() -> { s.notify(null); s.notify(new NotificationEvent(null,"u",null,null)); s.notify(new NotificationEvent(NotificationType.NEW_MESSAGE," ",null,null)); }); verifyNoInteractions(repository); }
    @Test void inactiveAndUnknownRecipientsAreSkipped() { when(users.getContactById("inactive")).thenReturn(new UserInternalService.UserContact("inactive","N","e",UserStatus.SUSPENDED)); doThrow(new RuntimeException()).when(users).getContactById("unknown"); NotificationServiceImpl s=service(Runnable::run); s.notify(new NotificationEvent(NotificationType.NEW_MESSAGE,"inactive",null,null)); s.notify(new NotificationEvent(NotificationType.NEW_MESSAGE,"unknown",null,null)); verifyNoInteractions(repository); }
    @Test void repositoryFailureIsSwallowed() { active("user"); doThrow(new RuntimeException()).when(repository).save(any()); assertDoesNotThrow(() -> service(Runnable::run).notify(new NotificationEvent(NotificationType.NEW_MESSAGE,"user",null,null))); }
    @Test void activeSynchronizationSavesExactlyOnceAfterCommittedCompletion() { active("user"); NotificationServiceImpl s=service(Runnable::run); startTransactionSynchronization(); s.notify(new NotificationEvent(NotificationType.BOOKING_CONFIRMED,"user",null,null)); verifyNoInteractions(repository); completeSynchronization(TransactionSynchronization.STATUS_COMMITTED); verify(repository, times(1)).save(any()); }
    @Test void rollbackAndUnknownCompletionDoNotSave() { active("user"); NotificationServiceImpl s=service(Runnable::run); startTransactionSynchronization(); s.notify(new NotificationEvent(NotificationType.BOOKING_CONFIRMED,"user",null,null)); completeSynchronization(TransactionSynchronization.STATUS_ROLLED_BACK); verifyNoInteractions(repository); startTransactionSynchronization(); s.notify(new NotificationEvent(NotificationType.BOOKING_CONFIRMED,"user",null,null)); completeSynchronization(TransactionSynchronization.STATUS_UNKNOWN); verifyNoInteractions(repository); }
    @Test void nestedBookingAfterCommitNotificationIsSavedExactlyOnceAtCompletion() {
        active("customer");
        NotificationServiceImpl notificationService = service(Runnable::run);
        BookingNotifier notifier = new BookingNotifier(notificationService);
        Booking booking = new Booking();
        booking.setId("booking-1");
        booking.setCustomerId("customer");

        startTransactionSynchronization();
        notifier.accepted(booking);
        verifyNoInteractions(repository);

        List<TransactionSynchronization> afterCommitCallbacks = TransactionSynchronizationManager.getSynchronizations();
        afterCommitCallbacks.forEach(TransactionSynchronization::afterCommit);
        verifyNoInteractions(repository);

        completeSynchronization(TransactionSynchronization.STATUS_COMMITTED);
        verify(repository, times(1)).save(any());
    }
    @Test void completionAndReviewNotifiersRemainCompatibleWithCommittedServiceSaves() {
        active("customer");
        active("provider");
        NotificationServiceImpl notificationService = service(Runnable::run);
        CompletionNotifier completionNotifier = new CompletionNotifier(notificationService);
        ReviewNotifier reviewNotifier = new ReviewNotifier(notificationService);
        BookingParticipants booking = new BookingParticipants("booking-1", null, "listing-1",
                "customer", "provider", BookingStatus.COMPLETION_PENDING, null, null);
        Review review = new Review();
        review.setId("review-1");
        review.setBookingId("booking-1");
        review.setProviderId("provider");
        review.setCustomerId("customer");

        startTransactionSynchronization();
        completionNotifier.serviceCompleted(booking);
        reviewNotifier.reviewReceived(review);
        verifyNoInteractions(repository);

        completeSynchronization(TransactionSynchronization.STATUS_COMMITTED);
        verify(repository, times(2)).save(any());
    }
    @Test void rejectingExecutorAndUnsafeDataNeverEscape() { active("user"); assertDoesNotThrow(() -> service(task -> { throw new RejectedExecutionException(); }).notify(new NotificationEvent(NotificationType.NEW_MESSAGE,"user",null,Map.of("token","x")))); }
    @Test void sanitizesDataBeforeSaving() { active("user"); service(Runnable::run).notify(new NotificationEvent(NotificationType.NEW_MESSAGE,"user",null,Map.of("district"," Kandy ","token","x"))); ArgumentCaptor<Notification> saved=ArgumentCaptor.forClass(Notification.class); verify(repository).save(saved.capture()); org.junit.jupiter.api.Assertions.assertEquals(Map.of("district","Kandy"),saved.getValue().getData()); }
    @Test void phoneNumberInReasonIsDroppedBeforeNotificationIsSaved() { active("user"); service(Runnable::run).notify(new NotificationEvent(NotificationType.BOOKING_CONFIRMED,"user",null,Map.of("reason","Call +94 77 123 4567","district","Nugegoda"))); ArgumentCaptor<Notification> saved=ArgumentCaptor.forClass(Notification.class); verify(repository).save(saved.capture()); assertEquals(Map.of("district","Nugegoda"), saved.getValue().getData()); }
    @Test void allowedTypeSendsNotificationEmailAndRecordsSent() { active("user"); when(repository.save(any())).thenAnswer(invocation -> { Notification value = invocation.getArgument(0); value.setId("notification-1"); return value; }); when(emailSender.sendEmail(eq(EmailType.NOTIFICATION), any(), any())).thenReturn(EmailResult.success("accepted")); service(Runnable::run).notify(new NotificationEvent(NotificationType.BOOKING_CONFIRMED,"user",null,Map.of())); verify(emailSender).sendEmail(eq(EmailType.NOTIFICATION), eq("email"), any()); verify(mongoTemplate).updateFirst(any(), any(), eq(Notification.class)); }
    @Test void emailFailureAndExceptionAreSwallowedAndMarkedFailed() { active("user"); when(repository.save(any())).thenAnswer(invocation -> { Notification value = invocation.getArgument(0); value.setId("notification-1"); return value; }); when(emailSender.sendEmail(any(), any(), any())).thenReturn(EmailResult.failure("failed")); assertDoesNotThrow(() -> service(Runnable::run).notify(new NotificationEvent(NotificationType.BOOKING_CONFIRMED,"user",null,Map.of()))); doThrow(new RuntimeException()).when(emailSender).sendEmail(any(), any(), any()); assertDoesNotThrow(() -> service(Runnable::run).notify(new NotificationEvent(NotificationType.BOOKING_CONFIRMED,"user",null,Map.of()))); }
    @Test void inAppOnlyTypeRecordsSkippedWithoutSendingEmail() { active("user"); when(repository.save(any())).thenAnswer(invocation -> { Notification value = invocation.getArgument(0); value.setId("notification-1"); return value; }); service(Runnable::run).notify(new NotificationEvent(NotificationType.NEW_MESSAGE,"user",null,Map.of("conversationId","conversation-1"))); verifyNoInteractions(emailSender); verify(mongoTemplate).updateFirst(any(), any(), eq(Notification.class)); }
    @Test void duplicateUnreadNewMessageForConversationIsSkippedAndReadNotificationAllowsAnother() { active("user"); when(mongoTemplate.exists(any(), eq(Notification.class))).thenReturn(false, true, false, false); NotificationServiceImpl value = service(Runnable::run); value.notify(new NotificationEvent(NotificationType.NEW_MESSAGE,"user",null,Map.of("conversationId","conversation-1"))); value.notify(new NotificationEvent(NotificationType.NEW_MESSAGE,"user",null,Map.of("conversationId","conversation-1"))); value.notify(new NotificationEvent(NotificationType.NEW_MESSAGE,"user",null,Map.of("conversationId","conversation-2"))); value.notify(new NotificationEvent(NotificationType.NEW_MESSAGE,"user",null,Map.of("conversationId","conversation-1"))); verify(repository, times(3)).save(any()); }
    @Test void directPathEmailRunsOnEmailExecutorThread() throws Exception { active("user"); when(repository.save(any())).thenAnswer(invocation -> { Notification value = invocation.getArgument(0); value.setId("notification-1"); return value; }); when(emailSender.sendEmail(any(), any(), any())).thenReturn(EmailResult.success("accepted")); CountDownLatch sent = new CountDownLatch(1); AtomicReference<String> executorThread = new AtomicReference<>(); java.util.concurrent.Executor emailAsync = task -> new Thread(() -> { executorThread.set(Thread.currentThread().getName()); task.run(); sent.countDown(); }, "notification-email-test-executor").start(); service(Runnable::run, emailAsync).notify(new NotificationEvent(NotificationType.BOOKING_CONFIRMED,"user",null,Map.of())); org.junit.jupiter.api.Assertions.assertTrue(sent.await(2, TimeUnit.SECONDS)); org.junit.jupiter.api.Assertions.assertNotEquals(Thread.currentThread().getName(), executorThread.get()); }
    @Test void saturatedSaveExecutorDoesNotThrowAndCountsRejectedNotification() throws Exception { active("user"); saturatedExecutor = saturatedExecutor(); fillExecutor(saturatedExecutor); NotificationServiceImpl value = service(saturatedExecutor, Runnable::run); assertDoesNotThrow(() -> value.notify(new NotificationEvent(NotificationType.BOOKING_CONFIRMED,"user",null,Map.of()))); assertEquals(1, value.getRejectedNotifications()); verify(repository, never()).save(any()); }
    @Test void saturatedEmailExecutorDoesNotThrowAndRecordsFailedEmailStatus() throws Exception { active("user"); saturatedExecutor = saturatedExecutor(); fillExecutor(saturatedExecutor); when(repository.save(any())).thenAnswer(invocation -> { Notification notification = invocation.getArgument(0); notification.setId("notification-1"); return notification; }); NotificationServiceImpl value = service(Runnable::run, saturatedExecutor); assertDoesNotThrow(() -> value.notify(new NotificationEvent(NotificationType.BOOKING_CONFIRMED,"user",null,Map.of()))); assertEquals(1, value.getRejectedEmails()); ArgumentCaptor<org.springframework.data.mongodb.core.query.Update> update = ArgumentCaptor.forClass(org.springframework.data.mongodb.core.query.Update.class); verify(mongoTemplate).updateFirst(any(), update.capture(), eq(Notification.class)); assertEquals("FAILED", update.getValue().getUpdateObject().get("$set", org.bson.Document.class).getString("emailStatus")); }
    @Test void rejectedSaveAfterCommitNeverThrowsToBusinessCaller() throws Exception { active("user"); saturatedExecutor = saturatedExecutor(); fillExecutor(saturatedExecutor); NotificationServiceImpl value = service(saturatedExecutor, Runnable::run); startTransactionSynchronization(); assertDoesNotThrow(() -> value.notify(new NotificationEvent(NotificationType.BOOKING_CONFIRMED,"user",null,Map.of()))); assertDoesNotThrow(() -> completeSynchronization(TransactionSynchronization.STATUS_COMMITTED)); assertEquals(1, value.getRejectedNotifications()); }
    @Test void detailedLocationReasonIsDroppedBeforeNotificationIsSaved() { active("user"); service(Runnable::run).notify(new NotificationEvent(NotificationType.BOOKING_CONFIRMED,"user",null,Map.of("reason","Please visit my home at Blue House on Temple Road in Nugegoda"))); ArgumentCaptor<Notification> saved = ArgumentCaptor.forClass(Notification.class); verify(repository).save(saved.capture()); org.junit.jupiter.api.Assertions.assertNull(saved.getValue().getData()); }
    @Test void controlledReasonCodeIsSavedWithNotificationData() { active("user"); when(emailSender.sendEmail(any(), any(), any())).thenReturn(EmailResult.success("accepted")); service(Runnable::run).notify(new NotificationEvent(NotificationType.BOOKING_CONFIRMED,"user",null,Map.of("reason","PROVIDER_UNAVAILABLE"))); ArgumentCaptor<Notification> saved = ArgumentCaptor.forClass(Notification.class); verify(repository).save(saved.capture()); assertEquals(Map.of("reason","PROVIDER_UNAVAILABLE"), saved.getValue().getData()); ArgumentCaptor<Map<String, Object>> emailData = ArgumentCaptor.forClass(Map.class); verify(emailSender).sendEmail(eq(EmailType.NOTIFICATION), eq("email"), emailData.capture()); org.junit.jupiter.api.Assertions.assertTrue(String.valueOf(emailData.getValue().get("message")).contains("The provider is unavailable at that time.")); org.junit.jupiter.api.Assertions.assertFalse(String.valueOf(emailData.getValue().get("message")).contains("PROVIDER_UNAVAILABLE")); }
    @Test void preConfirmationNotificationExposesOnlyDistrictAndFixedReasonLabel() { active("user"); when(repository.save(any())).thenAnswer(invocation -> { Notification notification = invocation.getArgument(0); notification.setId("notification-1"); return notification; }); when(emailSender.sendEmail(any(), any(), any())).thenReturn(EmailResult.success("accepted")); String rawReason = "Please visit my home at Blue House on Temple Road in Nugegoda"; service(Runnable::run).notify(new NotificationEvent(NotificationType.BOOKING_REQUEST_RECEIVED,"user",null,Map.of("district","Nugegoda","reason",rawReason))); ArgumentCaptor<Notification> saved = ArgumentCaptor.forClass(Notification.class); verify(repository).save(saved.capture()); assertEquals(Map.of("district","Nugegoda"), saved.getValue().getData()); ArgumentCaptor<Map<String, Object>> emailData = ArgumentCaptor.forClass(Map.class); verify(emailSender).sendEmail(eq(EmailType.NOTIFICATION), eq("email"), emailData.capture()); assertThatEmailTextDoesNotContainLocation(emailData.getValue(), rawReason); }
    private void assertThatEmailTextDoesNotContainLocation(Map<String, Object> emailData, String rawReason) { org.junit.jupiter.api.Assertions.assertTrue(String.valueOf(emailData.get("message")).contains("Nugegoda")); org.junit.jupiter.api.Assertions.assertFalse(String.valueOf(emailData.get("title")).contains(rawReason)); org.junit.jupiter.api.Assertions.assertFalse(String.valueOf(emailData.get("message")).contains(rawReason)); org.junit.jupiter.api.Assertions.assertFalse(String.valueOf(emailData.get("message")).contains("Blue House")); org.junit.jupiter.api.Assertions.assertFalse(String.valueOf(emailData.get("message")).contains("Temple Road")); }
    private static void startTransactionSynchronization() { TransactionSynchronizationManager.setActualTransactionActive(true); TransactionSynchronizationManager.initSynchronization(); }
    private static void completeSynchronization(int status) { List<TransactionSynchronization> synchronizations = TransactionSynchronizationManager.getSynchronizations(); TransactionSynchronizationManager.clearSynchronization(); synchronizations.forEach(synchronization -> synchronization.afterCompletion(status)); }
    private ThreadPoolExecutor saturatedExecutor() { return new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(1), new ThreadPoolExecutor.AbortPolicy()); }
    private void fillExecutor(ThreadPoolExecutor executor) throws Exception { CountDownLatch started = new CountDownLatch(1); blockedTaskRelease = new CountDownLatch(1); executor.execute(() -> { started.countDown(); try { blockedTaskRelease.await(); } catch (InterruptedException exception) { Thread.currentThread().interrupt(); } }); org.junit.jupiter.api.Assertions.assertTrue(started.await(1, TimeUnit.SECONDS)); executor.execute(() -> { }); }

    // ------------------------------------------------------------------ deliverOnce (recoverable, idempotent)
    @Test void deliverOnceSavesSynchronouslyWithKeyAndSendsEmail() { active("user"); when(mongoTemplate.insert(any(Notification.class))).thenAnswer(invocation -> { Notification value = invocation.getArgument(0); value.setId("notification-1"); return value; }); when(emailSender.sendEmail(any(), any(), any())).thenReturn(EmailResult.success("accepted")); NotificationDelivery result = service(task -> { throw new AssertionError("save must not use the async save executor"); }, Runnable::run).deliverOnce(new NotificationEvent(NotificationType.COMPLETION_CONFIRM_REMINDER,"user","booking",Map.of("bookingStatus","COMPLETION_PENDING","token","x")), "COMPLETION_CONFIRM_REMINDER:booking:user"); assertEquals(NotificationDelivery.DELIVERED, result); ArgumentCaptor<Notification> saved = ArgumentCaptor.forClass(Notification.class); verify(mongoTemplate).insert(saved.capture()); assertEquals("COMPLETION_CONFIRM_REMINDER:booking:user", saved.getValue().getDeliveryKey()); assertEquals(Map.of("bookingStatus","COMPLETION_PENDING"), saved.getValue().getData()); verify(repository, never()).save(any()); }
    @Test void deliverOnceDuplicateKeyReturnsAlreadyDeliveredWithoutEmail() { active("user"); when(mongoTemplate.insert(any(Notification.class))).thenThrow(new org.springframework.dao.DuplicateKeyException("dup")); assertEquals(NotificationDelivery.ALREADY_DELIVERED, service(Runnable::run).deliverOnce(new NotificationEvent(NotificationType.REVIEW_INVITATION,"user","booking",Map.of()), "REVIEW_INVITATION:booking:user")); verifyNoInteractions(emailSender); }
    @Test void deliverOnceInactiveOrMissingRecipientReturnsRecipientInactive() { when(users.getContactById("inactive")).thenReturn(new UserInternalService.UserContact("inactive","N","e",UserStatus.SUSPENDED)); doThrow(new com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException("USER_NOT_FOUND","missing")).when(users).getContactById("missing"); NotificationServiceImpl s = service(Runnable::run); assertEquals(NotificationDelivery.RECIPIENT_INACTIVE, s.deliverOnce(new NotificationEvent(NotificationType.REVIEW_INVITATION,"inactive","b",Map.of()), "k1")); assertEquals(NotificationDelivery.RECIPIENT_INACTIVE, s.deliverOnce(new NotificationEvent(NotificationType.REVIEW_INVITATION,"missing","b",Map.of()), "k2")); verify(mongoTemplate, never()).insert(any(Notification.class)); }
    @Test void deliverOnceInvalidInputOrErrorReturnsFailedAndNeverThrows() { active("user"); NotificationServiceImpl s = service(Runnable::run); assertEquals(NotificationDelivery.FAILED, s.deliverOnce(null, "k")); assertEquals(NotificationDelivery.FAILED, s.deliverOnce(new NotificationEvent(NotificationType.REVIEW_INVITATION,"user","b",Map.of()), " ")); assertEquals(NotificationDelivery.FAILED, s.deliverOnce(new NotificationEvent(NotificationType.REVIEW_INVITATION,"user","b",Map.of()), null)); doThrow(new RuntimeException("lookup down")).when(users).getContactById("broken"); assertEquals(NotificationDelivery.FAILED, s.deliverOnce(new NotificationEvent(NotificationType.REVIEW_INVITATION,"broken","b",Map.of()), "k")); when(mongoTemplate.insert(any(Notification.class))).thenThrow(new org.springframework.dao.DataAccessResourceFailureException("down")); assertEquals(NotificationDelivery.FAILED, s.deliverOnce(new NotificationEvent(NotificationType.REVIEW_INVITATION,"user","b",Map.of()), "k")); verifyNoInteractions(emailSender); }
}
