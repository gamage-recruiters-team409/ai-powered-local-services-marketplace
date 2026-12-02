package com.gamagerecruiters.marketplace.modules.ai.credentials.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.gamagerecruiters.marketplace.common.exception.ApiException;
import com.gamagerecruiters.marketplace.common.util.ApiPaths;
import com.gamagerecruiters.marketplace.modules.ai.credentials.AiApiKeyService;
import com.gamagerecruiters.marketplace.modules.ai.credentials.dto.AiApiKeyStatusResponse;
import com.gamagerecruiters.marketplace.modules.ai.credentials.dto.SaveAiApiKeyRequest;
import com.gamagerecruiters.marketplace.modules.auth.security.CurrentUser;

import jakarta.validation.Valid;

@RestController
@RequestMapping(ApiPaths.API_V1 + "/users/me/ai-key")
public class AiApiKeyController {

    private final AiApiKeyService aiApiKeyService;

    public AiApiKeyController(AiApiKeyService aiApiKeyService) {
        this.aiApiKeyService = aiApiKeyService;
    }

    @GetMapping
    public ResponseEntity<AiApiKeyStatusResponse> status() {
        return ResponseEntity.ok(aiApiKeyService.status(currentUserId()));
    }

    @PutMapping
    public ResponseEntity<AiApiKeyStatusResponse> save(@Valid @RequestBody SaveAiApiKeyRequest request) {
        return ResponseEntity.ok(aiApiKeyService.save(currentUserId(), request.apiKey()));
    }

    @DeleteMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public ResponseEntity<Void> clear() {
        aiApiKeyService.clear(currentUserId());
        return ResponseEntity.noContent().build();
    }

    private String currentUserId() {
        String userId = CurrentUser.getUserId();
        if (userId == null) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "User is not authenticated");
        }
        return userId;
    }
}
