package com.shortdrama.service;

/** Browser measurements never generate payments or advertising conversions. */
public interface WatchService {
    long record(String subject, Snapshot snapshot);

    class Snapshot {
        public String sessionId, event;
        public int dramaId, episode, sequence;
        public long startedAt, occurredAt;
        public double position, duration, watchedSeconds;
    }
}
