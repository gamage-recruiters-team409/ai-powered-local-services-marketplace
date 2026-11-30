
package com.gamagerecruiters.marketplace.modules.verification.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.mongodb.repository.MongoRepository;

import com.gamagerecruiters.marketplace.modules.verification.domain.VerificationDocument;

public interface VerificationDocumentRepository
        extends MongoRepository<VerificationDocument, String> {

    List<VerificationDocument> findAllByProviderIdOrderByUploadedAtDesc(
            String providerId
    );

    /** Efficient count for the read-only Admin verification queue. */
    long countByProviderId(String providerId);

    Optional<VerificationDocument> findByIdAndProviderId(
            String id,
            String providerId
    );

    /** Conditional provider-scoped deletion protects against cross-account writes. */
    long deleteByIdAndProviderId(String id, String providerId);

    /**
     * Retrieves only the documents included in a specific
     * provider verification submission.
     */
    List<VerificationDocument>
            findAllByIdInAndProviderIdOrderByUploadedAtDesc(
                    Collection<String> ids,
                    String providerId
            );
}
