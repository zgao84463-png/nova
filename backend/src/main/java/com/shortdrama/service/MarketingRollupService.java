package com.shortdrama.service;

import java.time.*;
import java.util.*;

public interface MarketingRollupService {
    /** Null means use the original, fully live path. A rollup never includes today. */
    History history(LocalDate from, LocalDate to, String currency, Long owner, boolean includeRenewals);
    void invalidate();
    void refresh();

    final class History {
        public final LocalDate cutoff;
        public final Instant built;
        public final long allActive, monthActive, monthChecked, period;
        public final List<Map<String,Object>> activeByDay;

        public History(LocalDate cutoff, Instant built, long allActive, long monthActive, long monthChecked, long period,
                       List<Map<String,Object>> activeByDay) {
            this.cutoff=cutoff;
            this.built=built;
            this.allActive=allActive;
            this.monthActive=monthActive;
            this.monthChecked=monthChecked;
            this.period=period;
            this.activeByDay=activeByDay;
        }
        public LocalDate liveFrom(LocalDate from) { return from.isBefore(cutoff) ? cutoff : from; }
    }
}
