package com.gamagerecruiters.marketplace.modules.ai.credentials.dto;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

class SaveAiApiKeyRequestValidationTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    @Test
    void acceptsClassicAndNewGoogleKeyFormats() {
        assertThat(validator.validate(new SaveAiApiKeyRequest("AIzaSyTestKeyForValidation1234567890")))
                .isEmpty();
        assertThat(validator.validate(new SaveAiApiKeyRequest("AQ.Ab8RN6TestKeyForValidation1234567890")))
                .isEmpty();
    }

    @Test
    void trimsSurroundingWhitespaceBeforeValidation() {
        assertThat(validator.validate(new SaveAiApiKeyRequest("  AIzaSyTestKeyForValidation1234567890  ")))
                .isEmpty();
    }

    @Test
    void rejectsBlankShortOrWhitespaceContainingKeys() {
        assertRejected("   ");
        assertRejected("short");
        assertRejected("AIzaSyTest KeyWithSpace1234567890");
    }

    private void assertRejected(String apiKey) {
        assertThat(validator.validate(new SaveAiApiKeyRequest(apiKey)))
                .isNotEmpty();
    }
}
