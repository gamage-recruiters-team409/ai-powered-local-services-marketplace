package com.gamagerecruiters.marketplace.modules.messaging.service;

import java.util.function.Supplier;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.data.mongodb.MongoTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.gamagerecruiters.marketplace.common.exception.ResourceConflictException;
import com.mongodb.MongoException;

/**
 * Coordinates messaging lifecycle mutations using the shared
 * MongoDB transaction manager.
 */
@Component
public class MessagingTransactions {

    private final ObjectProvider<MongoTransactionManager> transactionManager;

    public MessagingTransactions(
            ObjectProvider<MongoTransactionManager> transactionManager) {
        this.transactionManager = transactionManager;
    }

    public <T> T inTransaction(Supplier<T> work) {
        try {
            TransactionTemplate template =
                    new TransactionTemplate(transactionManager.getObject());

            return template.execute(status -> work.get());

        } catch (RuntimeException ex) {
            if (isConcurrentUpdate(ex)) {
                throw new ResourceConflictException(
                        "CONVERSATION_UPDATE_CONFLICT",
                        "The conversation is being updated. Please retry.");
            }

            throw ex;
        }
    }

    static boolean isConcurrentUpdate(Throwable failure) {
        for (Throwable cause = failure;
                cause != null;
                cause = cause.getCause()) {

            if (cause instanceof OptimisticLockingFailureException) {
                return true;
            }

            if (cause instanceof MongoException mongo
                    && (mongo.getCode() == 112
                    || mongo.hasErrorLabel("TransientTransactionError"))) {
                return true;
            }

            if (cause.getCause() == cause) {
                break;
            }
        }

        return false;
    }
}