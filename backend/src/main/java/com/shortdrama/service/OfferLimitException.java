package com.shortdrama.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Distinguish a completed purchase limit from other conflicts, such as a pending checkout. */
public final class OfferLimitException extends ResponseStatusException {
    private final int limit;

    public OfferLimitException(int limit) {
        super(HttpStatus.CONFLICT, "The $4.90 offer is limited to " + limit + " purchases per account.");
        this.limit = limit;
    }

    public int getLimit() { return limit; }
}
