package com.gamagerecruiters.marketplace.modules.provider.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.gamagerecruiters.marketplace.modules.provider.domain.ProviderType;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;

class CreateProviderProfileOptionalLocationTest {

    private static Validator validator;

    @BeforeAll
    static void initializeValidator() {
        validator = Validation.buildDefaultValidatorFactory().getValidator();
    }

    private CreateProviderProfileRequest request() {
        CreateProviderProfileRequest request = new CreateProviderProfileRequest();
        request.setProviderType(ProviderType.INDIVIDUAL);
        request.setDisplayName("Hiba Services");
        request.setServiceAreaDistricts(List.of("Colombo"));
        return request;
    }

    private boolean violationFor(
            Set<ConstraintViolation<CreateProviderProfileRequest>> violations,
            String field
    ) {
        return violations.stream().anyMatch(v -> field.equals(v.getPropertyPath().toString()));
    }

    @Test
    void createsWithoutPrimaryDistrictAndCity() {
        Set<ConstraintViolation<CreateProviderProfileRequest>> errors = validator.validate(request());
        assertThat(errors).isEmpty();
    }

    @Test
    void rejectsMissingProviderType() {
        CreateProviderProfileRequest request = request();
        request.setProviderType(null);
        assertThat(violationFor(validator.validate(request), "providerType")).isTrue();
    }

    @Test
    void rejectsMissingOrBlankDisplayName() {
        CreateProviderProfileRequest request = request();
        request.setDisplayName(null);
        assertThat(violationFor(validator.validate(request), "displayName")).isTrue();
        request.setDisplayName("   ");
        assertThat(violationFor(validator.validate(request), "displayName")).isTrue();
    }
}
