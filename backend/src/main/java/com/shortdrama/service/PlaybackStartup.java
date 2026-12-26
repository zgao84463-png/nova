package com.shortdrama.service;

import java.util.Map;

/** A snapshot of the initial campaign episode, dated relative to navigation. */
public final class PlaybackStartup {
    public enum Stage { VISIT_ACK, PLAYER_OPEN, STREAM_REQUESTED, STREAM_READY, METADATA, AUTOPLAY, MUTED_RETRY, BLOCKED, MANUAL_PLAY, PLAYING, FRAME, STALL, OBSERVED, CACHE_HIT, CACHE_MISS }
    public enum Outcome { SLOW, PAGE_HIDDEN, AUTOPLAY_BLOCKED, CATALOG_ERROR, STREAM_ERROR, MEDIA_ERROR, VIEW_RECORDED, VIEW_EMPTY, VIEW_FAILED, QUALITY }

    public String visitId;
    public int dramaId, episode, elapsedMs;
    public Outcome outcome;
    public Map<Stage, Integer> stages;
}
