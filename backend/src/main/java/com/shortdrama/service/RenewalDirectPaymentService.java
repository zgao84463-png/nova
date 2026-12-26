package com.shortdrama.service;

import java.util.Map;

/** Called only while the shared per-invoice recovery database lock is held. */
public interface RenewalDirectPaymentService {
    boolean hasAttempt(String invoiceId);
    boolean readyForInvoiceRecovery(String invoiceId);
    void collect(Map<String,Object> recoveryTask);
}
