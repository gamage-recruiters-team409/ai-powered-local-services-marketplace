
package com.gamagerecruiters.marketplace.modules.verification.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.mongodb.repository.Aggregation;
import org.springframework.data.mongodb.repository.MongoRepository;

import com.gamagerecruiters.marketplace.modules.verification.domain.VerificationDocument;

public interface VerificationDocumentRepository
        extends MongoRepository<VerificationDocument, String> {

    List<VerificationDocument> findAllByProviderIdOrderByUploadedAtDesc(
            String providerId
    );

    /**
     * Existing document count contract.
     * Retained for compatibility with previously approved code.
     */
    long countByProviderId(String providerId);

    /**
     * Count documents for multiple providers in one read-only
     * MongoDB aggregation.
     *
     * The final projection has explicit property names so
     * Spring Data can map the results to ProviderDocumentCount.
     */
    @Aggregation(pipeline = {
            "{ '$match': { 'providerId': { '$in': ?0 } } }",
            "{ '$group': { '_id': '$providerId', "
                    + "'documentCount': { '$sum': 1 } } }",
            "{ '$project': { '_id': 0, "
                    + "'providerId': '$_id', "
                    + "'documentCount': 1 } }"
    })
    List<ProviderDocumentCount> countGroupedByProviderIds(
            Collection<String> providerIds
    );

    /**
     * Typed aggregation result.
     * Contains only the provider ID and document count.
     */
    record ProviderDocumentCount(
            String providerId,
            long documentCount
    ) {
    }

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
