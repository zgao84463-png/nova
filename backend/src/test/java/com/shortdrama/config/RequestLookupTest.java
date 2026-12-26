package com.shortdrama.config;

import java.time.*;
import org.junit.jupiter.api.Test;
import org.springframework.session.MapSession;
import org.springframework.session.SessionRepository;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class RequestLookupTest {
    @SuppressWarnings("unchecked")
    @Test void onlyRepeatedReadsWithinTheSameRequestAreReused() {
        SessionRepository<MapSession> repository=mock(SessionRepository.class);
        MapSession session=new MapSession();
        String id=session.getId();
        when(repository.findById(id)).thenReturn(session,null);
        StudioSessionConfiguration.RequestLookup<MapSession> lookup=new StudioSessionConfiguration.RequestLookup<>(repository);
        assertSame(session,lookup.findById(id));
        lookup.save(session);
        assertSame(session,lookup.findById(id));
        verify(repository,times(1)).findById(id);
        assertNull(new StudioSessionConfiguration.RequestLookup<>(repository).findById(id));
        session.changeSessionId();
        assertNull(lookup.findById(id));
        verify(repository,times(3)).findById(id);
    }

    @SuppressWarnings("unchecked")
    @Test void invalidatedAndExpiredSessionsAreNotReused() {
        SessionRepository<MapSession> repository=mock(SessionRepository.class);
        MapSession session=new MapSession();
        String id=session.getId();
        when(repository.findById(id)).thenReturn(session,session,null);
        StudioSessionConfiguration.RequestLookup<MapSession> lookup=new StudioSessionConfiguration.RequestLookup<>(repository);
        assertSame(session,lookup.findById(id));
        lookup.deleteById(id);
        verify(repository).deleteById(id);
        assertSame(session,lookup.findById(id));
        session.setLastAccessedTime(Instant.EPOCH);
        assertNull(lookup.findById(id));
        verify(repository,times(3)).findById(id);
    }
}
