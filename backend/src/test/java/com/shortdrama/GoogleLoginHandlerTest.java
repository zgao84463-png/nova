package com.shortdrama;

import com.shortdrama.config.GoogleLoginHandler;
import com.shortdrama.service.LibraryService;
import java.time.Instant;
import java.net.SocketTimeoutException;
import java.util.Collections;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.*;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** 验证 OAuth 回调结果处理，不连接真实 Google 或写入真实账户。 */
class GoogleLoginHandlerTest {
    @Test void verifiedUserIsSavedBeforeReturningToFrontend() throws Exception {
        LibraryService library = mock(LibraryService.class);
        DefaultOidcUser user = new DefaultOidcUser(Collections.singleton(new SimpleGrantedAuthority("ROLE_USER")),
            new OidcIdToken("test-only-token", Instant.now(), Instant.now().plusSeconds(3600), Collections.singletonMap("sub", "handler-test")));
        MockHttpServletResponse response = new MockHttpServletResponse();
        new GoogleLoginHandler(library, "http://localhost:5173").onAuthenticationSuccess(new MockHttpServletRequest(), response,
            new OAuth2AuthenticationToken(user, user.getAuthorities(), "google"));
        verify(library).user(user);
        assertEquals("http://localhost:5173/?login=success", response.getRedirectedUrl());
    }
    @Test void unavailableGoogleHasVisibleReasonWithoutExceptionDetails() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        new GoogleLoginHandler(mock(LibraryService.class), "http://localhost:5173").onAuthenticationFailure(
            new MockHttpServletRequest(), response, new OAuth2AuthenticationException(new OAuth2Error("invalid_token_response"),
                "test details must stay private", new SocketTimeoutException("test timeout")));
        assertEquals("http://localhost:5173/?login=error&reason=google_connection", response.getRedirectedUrl());
    }
    @Test void savingFailureDoesNotLeaveAnAuthenticatedSession() throws Exception {
        LibraryService library = mock(LibraryService.class);
        DefaultOidcUser user = new DefaultOidcUser(Collections.singleton(new SimpleGrantedAuthority("ROLE_USER")),
            new OidcIdToken("test-only-token", Instant.now(), Instant.now().plusSeconds(3600), Collections.singletonMap("sub", "handler-test")));
        when(library.user(user)).thenThrow(new IllegalStateException("test write failure"));
        MockHttpServletRequest request = new MockHttpServletRequest();
        MockHttpSession session = new MockHttpSession(); request.setSession(session);
        MockHttpServletResponse response = new MockHttpServletResponse();
        OAuth2AuthenticationToken auth = new OAuth2AuthenticationToken(user, user.getAuthorities(), "google");
        SecurityContextHolder.getContext().setAuthentication(auth);
        try {
            new GoogleLoginHandler(library, "http://localhost:5173").onAuthenticationSuccess(request, response, auth);
            assertTrue(session.isInvalid());
            assertNull(SecurityContextHolder.getContext().getAuthentication());
            assertEquals("http://localhost:5173/?login=error&reason=user_save_failed", response.getRedirectedUrl());
        } finally { SecurityContextHolder.clearContext(); }
    }
}
