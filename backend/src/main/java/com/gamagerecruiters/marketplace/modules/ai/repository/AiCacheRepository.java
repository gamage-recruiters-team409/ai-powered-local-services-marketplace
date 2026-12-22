package com.gamagerecruiters.marketplace.modules.ai.repository;

import java.util.Optional;

import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.stereotype.Repository;

import com.gamagerecruiters.marketplace.modules.ai.domain.AiCacheRecord;

@Repository
public interface AiCacheRepository extends MongoRepository<AiCacheRecord, String> {

    Optional<AiCacheRecord> findByKey(String key);
}
