package com.gamagerecruiters.marketplace.modules.ai.domain;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Document(collection = "ai_cache")
public class AiCacheRecord {

    @Id
    private String id;
    private String key;
    private String content;
    private Instant createdAt;
    private Instant expiresAt;

    public AiCacheRecord() {
    }

    public AiCacheRecord(String key, String content, Instant createdAt) {
        this(key, content, createdAt, null);
    }

    public AiCacheRecord(String key, String content, Instant createdAt, Instant expiresAt) {
        this.key = key;
        this.content = content;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getKey() {
        return key;
    }

    public void setKey(String key) {
        this.key = key;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }

    public void setExpiresAt(Instant expiresAt) {
        this.expiresAt = expiresAt;
    }
}
