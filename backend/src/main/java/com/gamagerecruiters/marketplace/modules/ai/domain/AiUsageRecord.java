package com.gamagerecruiters.marketplace.modules.ai.domain;

import java.time.Instant;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.mapping.Document;

@Document(collection = "ai_usage")
public class AiUsageRecord {

    @Id
    private String id;
    private String userId;
    private String featureId;
    private String day;
    private int count;
    private Instant updatedAt;

    public AiUsageRecord() {
    }

    public AiUsageRecord(String userId, String featureId, String day, int count, Instant updatedAt) {
        this.userId = userId;
        this.featureId = featureId;
        this.day = day;
        this.count = count;
        this.updatedAt = updatedAt;
    }

    public String getId() {
        return id;
    }

    public void setId(String id) {
        this.id = id;
    }

    public String getUserId() {
        return userId;
    }

    public void setUserId(String userId) {
        this.userId = userId;
    }

    public String getFeatureId() {
        return featureId;
    }

    public void setFeatureId(String featureId) {
        this.featureId = featureId;
    }

    public String getDay() {
        return day;
    }

    public void setDay(String day) {
        this.day = day;
    }

    public int getCount() {
        return count;
    }

    public void setCount(int count) {
        this.count = count;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }
}
