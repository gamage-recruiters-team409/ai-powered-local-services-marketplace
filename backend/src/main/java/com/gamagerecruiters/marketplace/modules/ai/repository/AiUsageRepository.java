package com.gamagerecruiters.marketplace.modules.ai.repository;

import java.util.Optional;

import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import com.gamagerecruiters.marketplace.modules.ai.domain.AiUsageRecord;

@Repository
public interface AiUsageRepository extends MongoRepository<AiUsageRecord, String> {

    Optional<AiUsageRecord> findByUserIdAndFeatureIdAndDay(String userId, String featureId, String day);
}
