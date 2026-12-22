package com.gamagerecruiters.marketplace.modules.messaging.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.mongodb.repository.MongoRepository;

import com.gamagerecruiters.marketplace.modules.messaging.domain.AttachmentCleanupRecord;
import com.gamagerecruiters.marketplace.modules.messaging.domain.AttachmentCleanupStatus;

public interface AttachmentCleanupRecordRepository extends MongoRepository<AttachmentCleanupRecord, String> {
    List<AttachmentCleanupRecord> findTop100ByStatusOrderByLastAttemptAtAsc(AttachmentCleanupStatus status);
    Optional<AttachmentCleanupRecord> findFirstByPublicIdOrderByLastAttemptAtDesc(String publicId);
}
