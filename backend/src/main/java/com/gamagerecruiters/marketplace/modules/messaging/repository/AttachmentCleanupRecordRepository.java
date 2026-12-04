package com.gamagerecruiters.marketplace.modules.messaging.repository;

import java.util.List;
import org.springframework.data.mongodb.repository.MongoRepository;
import com.gamagerecruiters.marketplace.modules.messaging.domain.AttachmentCleanupRecord;

public interface AttachmentCleanupRecordRepository extends MongoRepository<AttachmentCleanupRecord, String> {
    List<AttachmentCleanupRecord> findTop100ByOrderByLastAttemptAtAsc();
}
