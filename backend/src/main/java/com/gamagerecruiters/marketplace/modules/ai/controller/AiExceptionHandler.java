package com.gamagerecruiters.marketplace.modules.ai.controller;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import com.gamagerecruiters.marketplace.common.dto.ErrorResponse;
import com.gamagerecruiters.marketplace.modules.ai.exception.AiLimitReachedException;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGatewayErrorCode;
import com.gamagerecruiters.marketplace.modules.ai.gateway.AiGatewayException;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Controller advice scoped strictly to AI endpoints.
 * Maps AI gateway errors, quota limits, and cool-downs to standard ErrorResponse format.
 * Other exceptions (such as dispute-level ApiException / AccessDeniedException) propagate to GlobalExceptionHandler.
 */
@RestControllerAdvice(basePackages = "com.gamagerecruiters.marketplace.modules.ai")
@Order(Ordered.HIGHEST_PRECEDENCE)
public class AiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(AiExceptionHandler.class);

    @ExceptionHandler(AiLimitReachedException.class)
    public ResponseEntity<ErrorResponse> handleLimitReached(
            AiLimitReachedException ex,
            HttpServletRequest request
    ) {
        log.warn("AI rate/usage limit reached on {}: {}", request.getRequestURI(), ex.getMessage());
        ErrorResponse response = new ErrorResponse(
                HttpStatus.TOO_MANY_REQUESTS.value(),
                "AI_LIMIT_REACHED",
                "AI generation limit reached. Please try again later.",
                request.getRequestURI()
        );
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(ex.getRetryAfterSeconds()))
                .body(response);
    }

    @ExceptionHandler(AiGatewayException.class)
    public ResponseEntity<ErrorResponse> handleGatewayException(
            AiGatewayException ex,
            HttpServletRequest request
    ) {
        AiGatewayErrorCode errorCode = ex.getErrorCode();
        log.warn("AI gateway exception on {}: errorCode={}", request.getRequestURI(), errorCode);

        if (errorCode == AiGatewayErrorCode.INVALID_REQUEST) {
            ErrorResponse response = new ErrorResponse(
                    HttpStatus.BAD_REQUEST.value(),
                    "AI_INVALID_REQUEST",
                    "The AI generation request is invalid.",
                    request.getRequestURI()
            );
            return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(response);
        }

        if (errorCode == AiGatewayErrorCode.RATE_LIMITED) {
            ErrorResponse response = new ErrorResponse(
                    HttpStatus.TOO_MANY_REQUESTS.value(),
                    "AI_LIMIT_REACHED",
                    "AI service is temporarily rate limited. Please try again later.",
                    request.getRequestURI()
            );
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                    .header(HttpHeaders.RETRY_AFTER, "60")
                    .body(response);
        }

        // NOT_CONFIGURED, UNAVAILABLE, TIMEOUT, PROVIDER_ERROR, FEATURE_NOT_ALLOWED
        ErrorResponse response = new ErrorResponse(
                HttpStatus.SERVICE_UNAVAILABLE.value(),
                "AI_UNAVAILABLE",
                "AI service is currently unavailable. Please try again later.",
                request.getRequestURI()
        );
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(response);
    }
}
