package com.gamagerecruiters.marketplace.modules.verification.service;

import java.time.LocalDate;
import java.util.List;

import org.springframework.web.multipart.MultipartFile;

import com.gamagerecruiters.marketplace.modules.verification.domain.VerificationDocumentType;
import com.gamagerecruiters.marketplace.modules.verification.dto.VerificationDocumentResponse;
import com.gamagerecruiters.marketplace.modules.verification.dto.VerificationDocumentAccessResponse;

public interface VerificationDocumentService {

    VerificationDocumentResponse uploadMyDocument(
            VerificationDocumentType documentType,
            LocalDate issueDate,
            LocalDate expiryDate,
            MultipartFile file
    );

    /** Named certificate uploads; old four-argument API remains compatible. */
    default VerificationDocumentResponse uploadMyDocument(
            VerificationDocumentType documentType,
            LocalDate issueDate,
            LocalDate expiryDate,
            String documentName,
            MultipartFile file
    ) {
        return uploadMyDocument(documentType, issueDate, expiryDate, file);
    }

    List<VerificationDocumentResponse> getMyDocuments();

    VerificationDocumentAccessResponse getMyDocumentAccess(String documentId);

    /** Remove only an as-yet-unsubmitted document belonging to this provider. */
    void removeMyDocument(String documentId);
}