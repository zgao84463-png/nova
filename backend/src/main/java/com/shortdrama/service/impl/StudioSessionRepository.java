package com.shortdrama.service.impl;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.function.LongSupplier;
import org.springframework.core.serializer.DefaultDeserializer;
import org.springframework.core.serializer.DefaultSerializer;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.encrypt.BytesEncryptor;
import org.springframework.session.MapSession;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.transaction.support.TransactionOperations;

/**
 * Spring Session store for one browser origin. Always uses the physical primary
 * datasource, never the selected workspace or the demonstration database.
 * Only authenticated ciphertext is deserialized. The database lookup key is
 * not a credential, and moving a payload to another session row fails binding.
 */
public final class StudioSessionRepository implements SessionRepository<StudioSessionRepository.Stored> {
    private final JdbcTemplate jdbc;
    private final TransactionOperations transactions;
    private final String origin;
    private final Duration timeout;
    private final BytesEncryptor cipher;
    private final byte[] adminRevision;
    private final LongSupplier clock;
    private final DefaultSerializer writer = new DefaultSerializer();
    private final DefaultDeserializer reader = new DefaultDeserializer(getClass().getClassLoader());

    public StudioSessionRepository(JdbcTemplate jdbc, TransactionOperations transactions, String origin,
                                   Duration timeout, BytesEncryptor cipher, byte[] adminRevision, LongSupplier clock) {
        this.jdbc = jdbc;
        this.transactions = transactions;
        this.origin = origin;
        this.timeout = timeout;
        this.cipher = cipher;
        this.adminRevision = adminRevision.clone();
        this.clock = clock;
    }

    public static void prepare(JdbcTemplate jdbc) {
        jdbc.execute("CREATE TABLE IF NOT EXISTS studio_session (" +
                "session_key BINARY(32) PRIMARY KEY, touched BIGINT NOT NULL, expires BIGINT NOT NULL," +
                "payload MEDIUMBLOB NOT NULL, INDEX ix_studio_expiry(expires)) ENGINE=InnoDB");
    }

    private byte[] key(String id) {
        try {
            return MessageDigest.getInstance("SHA-256").digest((origin + "/" + id).getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override public Stored createSession() {
        MapSession data = new MapSession();
        data.setMaxInactiveInterval(timeout);
        data.setCreationTime(Instant.ofEpochMilli(clock.getAsLong()));
        data.setLastAccessedTime(data.getCreationTime());
        return new Stored(data, true);
    }

    @Override public Stored findById(String id) {
        if (id == null || id.length() != 36) return null;
        return read(id, false);
    }

    private Stored read(String id, boolean lock) {
        byte[] hash = key(id);
        return jdbc.query("SELECT payload,touched FROM studio_session WHERE session_key=? AND expires>?"
                + (lock ? " FOR UPDATE" : ""), rs -> {
            if (!rs.next()) return null;
            try {
                byte[] plain = cipher.decrypt(rs.getBytes(1));
                if (plain.length <= hash.length || !MessageDigest.isEqual(hash, Arrays.copyOf(plain, hash.length))) return null;
                ByteArrayInputStream in = new ByteArrayInputStream(plain, hash.length, plain.length - hash.length);
                Envelope saved = (Envelope) reader.deserialize(in);
                MapSession data = saved.session;
                if (!id.equals(data.getId())) return null;
                if (data.getAttribute("NOVA_ADMIN_AUTH") != null &&
                        !MessageDigest.isEqual(adminRevision, saved.adminRevision)) return null;
                data.setLastAccessedTime(Instant.ofEpochMilli(rs.getLong(2)));
                return new Stored(data, false);
            } catch (IOException | RuntimeException unreadable) {
                // Rotated key or incompatible session. Never fall back to plaintext.
                return null;
            }
        }, hash, clock.getAsLong());
    }

    private byte[] encode(MapSession data) {
        try {
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            buffer.write(key(data.getId()));
            writer.serialize(new Envelope(new MapSession(data), adminRevision), buffer);
            return cipher.encrypt(buffer.toByteArray());
        } catch (IOException failure) {
            throw new IllegalStateException("Could not persist session", failure);
        }
    }

    private static long expiry(long touched, Duration idle) {
        return idle.isNegative() ? Long.MAX_VALUE : Math.addExact(touched, idle.toMillis());
    }

    @Override public void save(Stored state) {
        long touched = state.getLastAccessedTime().toEpochMilli();
        long expires = expiry(touched, state.getMaxInactiveInterval());
        byte[] hash = key(state.getId());
        if (state.fresh) {
            jdbc.update("INSERT INTO studio_session(session_key,touched,expires,payload) VALUES (?,?,?,?)",
                    hash, touched, expires, encode(state.data));
        } else if (!state.dirty()) {
            // An ordinary request cannot restore a prior id after rotation or reinsert a logged-out session.
            long granularity = Math.min(30000L, Math.max(0L, state.getMaxInactiveInterval().toMillis() / 10));
            if (touched - state.lastTouch < granularity) return;
            jdbc.update("UPDATE studio_session SET touched=?, expires=? WHERE session_key=? AND touched<? AND expires>?",
                    touched, expires, hash, touched, clock.getAsLong());
        } else {
            transactions.executeWithoutResult(status -> {
                Stored latest = read(state.original, true);
                if (latest == null) return;
                // Merge only this request's changes under the lock; concurrent reads must
                // not write stale authentication flags back after a logout.
                MapSession merged = latest.data;
                for (String name : state.changes) merged.setAttribute(name, state.getAttribute(name));
                if (state.intervalChanged) merged.setMaxInactiveInterval(state.getMaxInactiveInterval());
                merged.setId(state.getId());
                long last = Math.max(touched, latest.lastTouch);
                jdbc.update("UPDATE studio_session SET session_key=?, touched=?, expires=?, payload=? WHERE session_key=?",
                        hash, last, expiry(last, merged.getMaxInactiveInterval()), encode(merged), key(state.original));
            });
        }
        state.saved();
    }

    @Override public void deleteById(String id) {
        if (id != null) jdbc.update("DELETE FROM studio_session WHERE session_key=?", key(id));
    }

    private static final class Envelope implements Serializable {
        private static final long serialVersionUID = 1L;
        final MapSession session;
        final byte[] adminRevision;
        Envelope(MapSession session, byte[] revision) {
            this.session = session;
            this.adminRevision = session.getAttribute("NOVA_ADMIN_AUTH") == null ? null : revision;
        }
    }

    public final class Stored implements Session {
        private final MapSession data;
        private final Set<String> changes = new HashSet<>();
        private boolean fresh, intervalChanged;
        private String original;
        private long lastTouch;

        Stored(MapSession data, boolean fresh) {
            this.data = data;
            saved();
            this.fresh = fresh;
        }
        private void saved() {
            original = data.getId();
            lastTouch = data.getLastAccessedTime().toEpochMilli();
            changes.clear();
            fresh = intervalChanged = false;
        }
        private boolean dirty() { return !changes.isEmpty() || intervalChanged || !original.equals(getId()); }
        @Override public String getId() { return data.getId(); }
        @Override public String changeSessionId() {
            String id = data.changeSessionId();
            // Also covers an OAuth redirect that invalidates this session before response commit.
            if (!fresh) save(this);
            return id;
        }
        @Override public <T> T getAttribute(String name) { return data.getAttribute(name); }
        @Override public Set<String> getAttributeNames() { return data.getAttributeNames(); }
        @Override public void setAttribute(String name, Object value) { data.setAttribute(name, value); changes.add(name); }
        @Override public void removeAttribute(String name) { data.removeAttribute(name); changes.add(name); }
        @Override public Instant getCreationTime() { return data.getCreationTime(); }
        @Override public Instant getLastAccessedTime() { return data.getLastAccessedTime(); }
        @Override public void setLastAccessedTime(Instant t) { data.setLastAccessedTime(t); }
        @Override public Duration getMaxInactiveInterval() { return data.getMaxInactiveInterval(); }
        @Override public void setMaxInactiveInterval(Duration d) { data.setMaxInactiveInterval(d); intervalChanged = true; }
        @Override public boolean isExpired() { return data.isExpired(); }
    }
}
