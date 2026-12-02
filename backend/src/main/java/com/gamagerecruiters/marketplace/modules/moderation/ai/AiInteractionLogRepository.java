package com.gamagerecruiters.marketplace.modules.moderation.ai;

import org.springframework.data.mongodb.repository.MongoRepository;

public interface AiInteractionLogRepository extends MongoRepository<AiInteractionLog, String> {
}
