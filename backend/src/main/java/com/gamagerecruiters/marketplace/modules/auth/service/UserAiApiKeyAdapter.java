package com.gamagerecruiters.marketplace.modules.auth.service;

import java.time.Instant;

import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Criteria;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;
import org.springframework.stereotype.Component;

import com.gamagerecruiters.marketplace.common.exception.ResourceNotFoundException;
import com.gamagerecruiters.marketplace.modules.ai.credentials.AiApiKeyPort;
import com.gamagerecruiters.marketplace.modules.auth.domain.User;

@Component
public class UserAiApiKeyAdapter implements AiApiKeyPort {

    private final MongoTemplate mongoTemplate;

    public UserAiApiKeyAdapter(MongoTemplate mongoTemplate) {
        this.mongoTemplate = mongoTemplate;
    }

    @Override
    public StoredAiApiKey find(String userId) {
        User user = mongoTemplate.findById(userId, User.class);
        if (user == null) {
            return null;
        }
        if (user.getAiApiKeyCiphertext() == null || user.getAiApiKeyCiphertext().isBlank()) {
            return null;
        }
        return new StoredAiApiKey(
                user.getAiApiKeyCiphertext(),
                user.getAiApiKeyHint(),
                user.getAiApiKeyUpdatedAt());
    }

    @Override
    public void save(String userId, String ciphertext, String hint, Instant updatedAt) {
        Update update = new Update()
                .set("aiApiKeyCiphertext", ciphertext)
                .set("aiApiKeyHint", hint)
                .set("aiApiKeyUpdatedAt", updatedAt);
        long matched = mongoTemplate.updateFirst(byId(userId), update, User.class).getMatchedCount();
        if (matched == 0) {
            throw userNotFound();
        }
    }

    @Override
    public void clear(String userId) {
        Update update = new Update()
                .unset("aiApiKeyCiphertext")
                .unset("aiApiKeyHint")
                .unset("aiApiKeyUpdatedAt");
        long matched = mongoTemplate.updateFirst(byId(userId), update, User.class).getMatchedCount();
        if (matched == 0) {
            throw userNotFound();
        }
    }

    private Query byId(String userId) {
        return Query.query(Criteria.where("id").is(userId));
    }

    private ResourceNotFoundException userNotFound() {
        return new ResourceNotFoundException("USER_NOT_FOUND", "User not found");
    }
}
