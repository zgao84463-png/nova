package com.shortdrama.service;

import java.util.Objects;

/** Site-wide access and renewal visibility are separate. Snapshots and exports bind to both. */
public final class MarketingScope {
    public static final MarketingScope ADMIN = new MarketingScope(null, null, RevenueAccess.ADMIN);
    public final Long operatorId;
    public final RevenueAccess revenue;
    private final Long staffId;

    public static MarketingScope staff(long id) {
        return new MarketingScope(null, id, RevenueAccess.ACTIVE_ONLY);
    }

    public static MarketingScope operator(long id) {
        return new MarketingScope(id, null, RevenueAccess.ACTIVE_ONLY);
    }

    private MarketingScope(Long operatorId, Long staffId, RevenueAccess revenue) {
        this.operatorId = operatorId;
        this.staffId = staffId;
        this.revenue = revenue;
    }

    @Override public boolean equals(Object value) {
        if (!(value instanceof MarketingScope)) return false;
        MarketingScope other = (MarketingScope) value;
        return revenue == other.revenue && Objects.equals(operatorId, other.operatorId)
            && Objects.equals(staffId, other.staffId);
    }

    @Override public int hashCode() {
        return Objects.hash(operatorId, staffId, revenue);
    }
}
