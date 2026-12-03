package com.gamagerecruiters.marketplace.modules.ai.dto;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import org.junit.jupiter.api.Test;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;

class AiListingDescriptionRequestTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void multilineExistingDescriptionWithParagraphsAndTabsPasses() {
        AiListingDescriptionRequest req = new AiListingDescriptionRequest(
                "Plumbing Repair",
                "Home Services",
                "Licensed technician",
                "First paragraph.\n\nSecond paragraph.\r\n\tIndented line.",
                null,
                null,
                false
        );
        Set<ConstraintViolation<AiListingDescriptionRequest>> violations = validator.validate(req);
        assertTrue(violations.isEmpty(), violations.toString());
    }

    @Test
    void existingDescriptionAt3000CharsMultilinePasses() {
        String text3000 = ("Line one.\n" + "a".repeat(2990));
        AiListingDescriptionRequest req = new AiListingDescriptionRequest(
                "Plumbing Repair",
                "Home Services",
                null,
                text3000,
                null,
                null,
                false
        );
        Set<ConstraintViolation<AiListingDescriptionRequest>> violations = validator.validate(req);
        assertTrue(violations.isEmpty(), violations.toString());
    }

    @Test
    void controlCharactersOtherThanCrLfTabAreRejected() {
        AiListingDescriptionRequest req = new AiListingDescriptionRequest(
                "Plumbing Repair",
                "Home Services",
                null,
                "Bad\u0000text\u0007here",
                null,
                null,
                false
        );
        Set<ConstraintViolation<AiListingDescriptionRequest>> violations = validator.validate(req);
        assertFalse(violations.isEmpty());
    }

    @Test
    void existingDescriptionExceeding3000CharsIsRejected() {
        AiListingDescriptionRequest req = new AiListingDescriptionRequest(
                "Plumbing Repair",
                "Home Services",
                null,
                "a".repeat(3001),
                null,
                null,
                false
        );
        Set<ConstraintViolation<AiListingDescriptionRequest>> violations = validator.validate(req);
        assertFalse(violations.isEmpty());
    }
}
