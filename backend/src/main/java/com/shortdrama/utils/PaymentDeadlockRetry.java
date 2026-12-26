package com.shortdrama.utils;

import java.util.concurrent.ThreadLocalRandom;
import java.util.function.Supplier;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Only wrap idempotent operations whose transaction is owned by the called Spring proxy. */
public final class PaymentDeadlockRetry {
    private PaymentDeadlockRetry() {}

    public static <T> T run(Supplier<T> operation) {
        for(int attempt=1;;attempt++) {
            try {
                return operation.get();
            } catch(DeadlockLoserDataAccessException error) {
                // A joined transaction is already invalid. Only retry after an independent rollback.
                if(attempt>=3 || TransactionSynchronizationManager.isActualTransactionActive()) throw error;
                try {
                    Thread.sleep(ThreadLocalRandom.current().nextLong(40,101)*attempt);
                } catch(InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw error;
                }
            }
        }
    }
}
