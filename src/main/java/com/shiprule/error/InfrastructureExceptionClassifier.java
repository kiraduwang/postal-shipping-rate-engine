package com.shiprule.error;

import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.transaction.CannotCreateTransactionException;

import java.sql.SQLTransientException;

/**
 * Shared classifier for transient database/infrastructure outages across REST, SOAP, and Kafka.
 */
public final class InfrastructureExceptionClassifier {

    private InfrastructureExceptionClassifier() {
    }

    public static boolean isTransientDatabaseFailure(Throwable throwable) {
        Throwable cursor = throwable;
        int depth = 0;
        while (cursor != null && depth < 20) {
            if (cursor instanceof TransientDataAccessException
                    || cursor instanceof DataAccessResourceFailureException
                    || cursor instanceof QueryTimeoutException
                    || cursor instanceof CannotCreateTransactionException
                    || cursor instanceof SQLTransientException) {
                return true;
            }
            cursor = cursor.getCause();
            depth++;
        }
        return false;
    }
}
