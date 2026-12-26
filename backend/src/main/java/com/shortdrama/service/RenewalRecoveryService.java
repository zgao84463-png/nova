package com.shortdrama.service;

/** Recovery applies to one unpaid renewal invoice, never to the subscription's future price. */
public interface RenewalRecoveryService {
    void tick();
    void process(String invoiceId);
}
