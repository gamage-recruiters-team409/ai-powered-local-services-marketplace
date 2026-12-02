package com.gamagerecruiters.marketplace.modules.moderation.repository;

import java.util.Optional;

import org.springframework.data.mongodb.repository.MongoRepository;

import com.gamagerecruiters.marketplace.modules.moderation.domain.CaseStatus;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ContentType;
import com.gamagerecruiters.marketplace.modules.moderation.domain.ModerationCase;

public interface ModerationCaseRepository extends MongoRepository<ModerationCase, String> {

    Optional<ModerationCase> findByContentTypeAndContentRefAndReporterIdAndStatus(
            ContentType contentType, String contentRef, String reporterId, CaseStatus status);

    long countByContentTypeAndContentRefAndStatus(ContentType contentType, String contentRef, CaseStatus status);

    long countByTargetIdAndStatus(String targetId, CaseStatus status);
}
