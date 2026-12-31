package com.shortdrama.service;

import java.util.Map;

/** A snapshot of the initial campaign episode, dated relative to navigation. */
public final class PlaybackStartup {
    public enum Stage { VISIT_ACK, PLAYER_OPEN, STREAM_REQUESTED, STREAM_READY, METADATA, AUTOPLAY, MUTED_RETRY, BLOCKED, MANUAL_PLAY, PLAYING, FRAME, STALL, OBSERVED, CACHE_HIT, CACHE_MISS }
    public enum Outcome { SLOW, PAGE_HIDDEN, AUTOPLAY_BLOCKED, CATALOG_ERROR, STREAM_ERROR, MEDIA_ERROR, VIEW_RECORDED, VIEW_EMPTY, VIEW_FAILED, QUALITY, PROMPT }
    public enum PromptStage {
        MOUNT, VISIBLE, OBSCURED, TOUCH, TAP, SOUND, RETRY, REJECTED, INTERRUPTED, TIMEOUT,
        PLAY_CONTROL, POSTER, CANCELLED, MULTI, DRAG, SWIPE, HOLD, MOVED, BUSY, INACTIVE, RELEASE,
        BACKGROUND, COVERED, OUTSIDE, UNPAINTED, OCCLUDED, REPOSITIONED, RESUMED
    }

    public String visitId;
    public int dramaId, episode, elapsedMs;
    public Outcome outcome;
    public Map<Stage, Integer> stages;
    // Optional elapsed times only. No touch coordinates, DOM text or URLs.
    public Map<PromptStage, Integer> prompt;
}
