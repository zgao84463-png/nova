package com.shortdrama.config;

import com.shortdrama.service.impl.StudioSessionRepository;
import com.shortdrama.utils.BillingSites;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Duration;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.servlet.*;
import javax.servlet.http.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnResource;
import org.springframework.boot.autoconfigure.web.ServerProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.*;
import org.springframework.core.Ordered;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.encrypt.*;
import org.springframework.session.Session;
import org.springframework.session.SessionRepository;
import org.springframework.session.web.http.*;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StreamUtils;

/** Key provisioned outside the application package. Development without a key keeps container sessions. */
@Configuration
@ConditionalOnResource(resources = StudioSessionConfiguration.KEY)
public class StudioSessionConfiguration {
    static final String KEY = "${app.studio.session-key-location:file:/opt/shortdrama/state/studio-session.key}";
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    public StudioSessionConfiguration(@Qualifier("productionDataSource") DataSource primary) {
        jdbc = new JdbcTemplate(primary);
        transactions = new TransactionTemplate(new DataSourceTransactionManager(primary));
        transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Bean
    public FilterRegistrationBean<Filter> studioSessions(ServerProperties server,
            @Value(KEY) Resource secret, @Value("${app.admin-username:}") String user,
            @Value("${app.admin-password:}") String password,
            @Value("${server.servlet.session.cookie.secure:false}") boolean secure) throws IOException, GeneralSecurityException {
        String material;
        try (InputStream in = secret.getInputStream()) {
            material = StreamUtils.copyToString(in, StandardCharsets.US_ASCII).trim();
        }
        if (!material.matches("[0-9a-f]{96}")) throw new IllegalStateException("Invalid studio session key file");
        BytesEncryptor cipher = Encryptors.stronger(material.substring(32), material.substring(0, 32));
        Mac revision = Mac.getInstance("HmacSHA256");
        revision.init(new SecretKeySpec(material.getBytes(StandardCharsets.US_ASCII), "HmacSHA256"));
        byte[] adminRevision = revision.doFinal((user.trim() + "\0" + password).getBytes(StandardCharsets.UTF_8));
        Duration idle = server.getServlet().getSession().getTimeout();
        StudioSessionRepository.prepare(jdbc);
        DefaultCookieSerializer serializer = new DefaultCookieSerializer();
        serializer.setCookieName("NOVA_SESSION");
        serializer.setCookiePath("/");
        serializer.setUseHttpOnlyCookie(true);
        if (secure) serializer.setUseSecureCookie(true);
        serializer.setSameSite("Lax");
        serializer.setUseBase64Encoding(false);
        CookieHttpSessionIdResolver cookies = new CookieHttpSessionIdResolver();
        cookies.setCookieSerializer(serializer);

        Map<String,StudioSessionRepository> origins = new HashMap<>();
        Set<String> hosts = new HashSet<>(BillingSites.keys());
        hosts.addAll(SiteWorkspaceContext.sites());
        hosts.addAll(Arrays.asList("localhost", "127.0.0.1", "0:0:0:0:0:0:0:1", "::1"));
        for (String host : hosts) {
            StudioSessionRepository store = new StudioSessionRepository(jdbc, transactions, host, idle, cipher,
                    adminRevision, System::currentTimeMillis);
            origins.put(host, store);
        }
        FilterRegistrationBean<Filter> registration = new FilterRegistrationBean<>();
        registration.setFilter((request, response, chain) -> {
            String host = request.getServerName().toLowerCase(Locale.ROOT);
            StudioSessionRepository store = origins.get(host.startsWith("www.") ? host.substring(4) : host);
            if (store == null) {
                ((HttpServletResponse) response).sendError(400, "Unknown website");
                return;
            }
            // Spring Session checks the same incoming id again on commit. Keep the lookup
            // bound to this filter invocation only, never to a pooled thread or a later request.
            SessionRepositoryFilter<StudioSessionRepository.Stored> filter =
                    new SessionRepositoryFilter<>(new RequestLookup<>(store));
            filter.setHttpSessionIdResolver(cookies);
            filter.doFilter(request, response, chain);
        });
        // SiteWorkspaceFilter (+2) authenticates the requested database before routing.
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 1);
        registration.setDispatcherTypes(DispatcherType.REQUEST, DispatcherType.ASYNC, DispatcherType.ERROR);
        registration.setAsyncSupported(true);
        return registration;
    }

    static final class RequestLookup<S extends Session> implements SessionRepository<S> {
        private final SessionRepository<S> store;
        private S loaded;
        RequestLookup(SessionRepository<S> store) { this.store=store; }
        @Override public S createSession() {
            loaded=null;
            return store.createSession();
        }
        @Override public S findById(String id) {
            if (loaded==null || !loaded.getId().equals(id) || loaded.isExpired()) loaded=store.findById(id);
            return loaded;
        }
        @Override public void save(S session) {
            store.save(session);
            if (session!=loaded) loaded=null;
        }
        @Override public void deleteById(String id) {
            loaded=null;
            store.deleteById(id);
        }
    }

    @Scheduled(fixedDelay = 60000, initialDelay = 30000)
    public void cleanup() {
        if (SiteWorkspaceContext.primary())
            jdbc.update("DELETE FROM studio_session WHERE expires<=? ORDER BY expires LIMIT 1000", System.currentTimeMillis());
    }
}
