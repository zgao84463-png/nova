package com.shortdrama.service.impl;

import com.shortdrama.service.CatalogService;
import com.shortdrama.service.WatchService;
import java.time.*;
import java.util.*;
import org.springframework.context.annotation.DependsOn;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@DependsOn("watchSchemaInitializer")
public class WatchServiceImpl implements WatchService {
    private static final Set<String> EVENTS = new HashSet<>(Arrays.asList("START", "HEARTBEAT", "PAUSE", "CLOSE", "EPISODE_CHANGE", "DRAMA_CHANGE", "ENDED", "PAGE_LEAVE", "BACKGROUND", "LOGOUT", "IDENTITY_CHANGE", "RELOAD", "ERROR"));
    private final JdbcTemplate jdbc;
    private final CatalogService catalog;
    public WatchServiceImpl(JdbcTemplate jdbc, CatalogService catalog) { this.jdbc = jdbc; this.catalog = catalog; }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public long record(String subject, Snapshot value) {
        long now = System.currentTimeMillis();
        validate(value, now);
        List<String> users = jdbc.queryForList("SELECT status FROM nova_user WHERE subject=? FOR UPDATE", String.class, subject);
        if (users.isEmpty() || !"ACTIVE".equals(users.get(0))) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Account unavailable.");
        catalog.validateEpisode(value.dramaId, value.episode);
        List<Map<String,Object>> rows = jdbc.queryForList("SELECT subject,drama_id,episode_number,sequence_number,ended_at,started_at,occurred_at FROM nova_watch_session WHERE id=? FOR UPDATE", value.sessionId);
        if (!rows.isEmpty()) {
            Map<String,Object> row = rows.get(0);
            if (!subject.equals(row.get("subject"))) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Watch session not found.");
            if (((Number)row.get("drama_id")).intValue() != value.dramaId || ((Number)row.get("episode_number")).intValue() != value.episode)
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Watch session does not match this episode.");
            if (row.get("ended_at") != null || ((Number)row.get("sequence_number")).intValue() >= value.sequence) return playCount(value.dramaId);
            long originalStart = millis(row.get("started_at"));
            long previousEvent = millis(row.get("occurred_at"));
            if (originalStart != value.startedAt || value.occurredAt < previousEvent) throw bad("Invalid watch timestamps.");
        } else if (jdbc.queryForObject("SELECT COUNT(*) FROM nova_watch_session WHERE subject=? AND received_at>=?", Integer.class, subject, utc(now - 3600000)) >= 300)
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many watch sessions.");

        boolean terminal = !Arrays.asList("START", "HEARTBEAT", "PAUSE").contains(value.event);
        LocalDateTime ended = terminal ? utc(value.occurredAt) : null;
        double duration = value.duration;
        double position = duration > 0 ? Math.min(value.position, duration) : value.position;
        // Cumulative foreground playback time is separate from the seekable playback position.
        double watched = Math.min(value.watchedSeconds, (value.occurredAt - value.startedAt) / 1000.0 + 1);
        if (rows.isEmpty()) {
            jdbc.update("INSERT INTO nova_watch_session(id,subject,drama_id,episode_number,sequence_number,position_seconds,max_position_seconds,duration_seconds,watched_seconds,last_event,exit_reason,started_at,occurred_at,ended_at,received_at,updated_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                value.sessionId, subject, value.dramaId, value.episode, value.sequence, position, position, duration, watched, value.event, terminal ? value.event : null, utc(value.startedAt), utc(value.occurredAt), ended, utc(now), utc(now));
            // One increment per persisted playback session, including natural/guest traffic.
            // Heartbeats, pause/resume and retried or out-of-order requests reuse this row.
            jdbc.update("UPDATE nova_drama SET views=views+1 WHERE id=?",value.dramaId);
        } else {
            jdbc.update("UPDATE nova_watch_session SET sequence_number=?,position_seconds=?,max_position_seconds=GREATEST(max_position_seconds,?),duration_seconds=IF(? > 0,?,duration_seconds),watched_seconds=GREATEST(watched_seconds,?),last_event=?,exit_reason=?,occurred_at=?,ended_at=?,updated_at=? WHERE id=?",
                value.sequence, position, position, duration, duration, watched, value.event, terminal ? value.event : null, utc(value.occurredAt), ended, utc(now), value.sessionId);
        }
        if (terminal) jdbc.update("INSERT INTO nova_account_activity(subject,event_name,content_id,created_at,watch_session_id) VALUES (?,?,?,?,?)", subject,
            "ENDED".equals(value.event) ? "WATCH_ENDED" : "WATCH_EXIT", value.dramaId + ":" + value.episode, ended, value.sessionId);
        return playCount(value.dramaId);
    }

    private long playCount(int dramaId) { return jdbc.queryForObject("SELECT IFNULL(views,0)+IFNULL(view_base,0) FROM nova_drama WHERE id=?",Long.class,dramaId); }

    private static void validate(Snapshot value, long now) {
        if (value == null || value.sessionId == null || !value.sessionId.matches("[a-f0-9]{32}") || !EVENTS.contains(value.event) || value.dramaId < 1 || value.episode < 1 || value.sequence < 1 || value.sequence > 100000 ||
            !finite(value.position) || !finite(value.duration) || !finite(value.watchedSeconds) ||
            value.startedAt < now - 7L * 86400000 || value.occurredAt < value.startedAt || value.occurredAt > now + 300000 || value.occurredAt - value.startedAt > 86400000)
            throw bad("Invalid playback measurement.");
    }
    private static boolean finite(double value) { return Double.isFinite(value) && value >= 0 && value <= 86400; }
    private static LocalDateTime utc(long millis) { return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), ZoneOffset.UTC); }
    private static long millis(Object value) { return (value instanceof LocalDateTime ? (LocalDateTime)value : ((java.sql.Timestamp)value).toLocalDateTime()).toInstant(ZoneOffset.UTC).toEpochMilli(); }
    private static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
}
