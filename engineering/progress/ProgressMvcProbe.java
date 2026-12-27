import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shortdrama.controller.AccountController;
import com.shortdrama.dao.EpisodeDao;
import com.shortdrama.dao.LibraryDao;
import com.shortdrama.service.impl.AccountIdentityServiceImpl;
import com.shortdrama.service.impl.CatalogServiceImpl;
import com.shortdrama.service.impl.LibraryServiceImpl;
import com.shortdrama.service.impl.SharedCatalogServiceImpl;
import java.util.Properties;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.transaction.support.TransactionTemplate;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/** Windows only. Execute the release's real controller and SQL via a private MySQL pipe. */
public final class ProgressMvcProbe {
    private static final String API = "/api/me/progress";
    private final JdbcTemplate jdbc;
    private final MockMvc mvc;
    private final TransactionTemplate tx;
    private final ObjectMapper json = new ObjectMapper();

    private ProgressMvcProbe(String pipe, String schema) throws Exception {
        if (!pipe.matches("[A-Za-z0-9_]+") || !schema.matches("test_prog_[ab][a-f0-9]{12}"))
            throw new IllegalArgumentException("Only isolated test fixtures are allowed");
        Properties props = new Properties();
        props.setProperty("user", "root");
        props.setProperty("socketFactory", "com.mysql.cj.protocol.NamedPipeSocketFactory");
        // This disposable Windows server has no TCP listener. Named pipes have no TLS transport.
        props.setProperty("sslMode", "DISABLED");
        props.setProperty("path", "\\\\.\\pipe\\" + pipe);
        props.setProperty("serverTimezone", "UTC");
        DriverManagerDataSource ds = new DriverManagerDataSource(
            "jdbc:mysql://localhost:1/" + schema, props);
        jdbc = new JdbcTemplate(ds);
        if (jdbc.queryForObject("SELECT @@skip_networking", Integer.class) != 1 ||
            !pipe.equals(jdbc.queryForObject("SELECT @@socket", String.class)))
            throw new IllegalStateException("Wrong test instance");
        tx = new TransactionTemplate(new DataSourceTransactionManager(ds));
        MybatisConfiguration cfg = new MybatisConfiguration();
        cfg.setMapUnderscoreToCamelCase(true);
        cfg.addMapper(EpisodeDao.class);
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setConfiguration(cfg);
        factory.setDataSource(ds);
        factory.setMapperLocations(new ClassPathResource("mapper/LibraryDao.xml"));
        SqlSessionTemplate session = new SqlSessionTemplate(factory.getObject());
        LibraryServiceImpl library = new LibraryServiceImpl(session.getMapper(LibraryDao.class), null, null);
        AccountIdentityServiceImpl identity = new AccountIdentityServiceImpl(jdbc, library, false, null);
        CatalogServiceImpl catalog = new CatalogServiceImpl(
            session.getMapper(EpisodeDao.class), json, null, null, null);
        ReflectionTestUtils.setField(catalog, "sharedCatalog", new SharedCatalogServiceImpl(jdbc));
        AccountController controller = new AccountController(library, null, catalog, identity, null, "", "");
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    private JsonNode request(MockHttpSession user, MockHttpServletRequestBuilder req, int status) {
        return tx.execute(transaction -> {
            try {
                MockHttpServletResponse response = mvc.perform(req.session(user)).andReturn().getResponse();
                if (response.getStatus() != status)
                    throw new AssertionError("Expected " + status + ", got " + response.getStatus());
                if (status != 200) {
                    transaction.setRollbackOnly();
                    return null;
                }
                JsonNode result = json.readTree(response.getContentAsByteArray());
                if (result.path("code").asInt(-1) != 0) throw new AssertionError("Business error");
                return result.path("data");
            } catch (Exception ex) {
                throw new IllegalStateException(ex);
            }
        });
    }

    private void save(MockHttpSession user, int episode, double seconds, int status) {
        request(user, put(API + "/10").contentType("application/json")
            .content("{\"episode\":" + episode + ",\"seconds\":" + seconds + "}"), status);
    }

    private void assertProgress(MockHttpSession user, int episode, double seconds) {
        JsonNode rows = request(user, get(API), 200);
        if (rows.size() != 1 || rows.get(0).path("dramaId").asInt() != 10 ||
            rows.get(0).path("episode").asInt() != episode ||
            rows.get(0).path("seconds").asDouble() != seconds)
            throw new AssertionError("Read-back mismatch");
    }

    private void test(boolean secondary) {
        MockHttpSession guest = new MockHttpSession();
        save(guest, 2, 13.25, 200);
        assertProgress(guest, 2, 13.25);
        int next = secondary ? 3 : 2;
        save(guest, next, 24.75, 200);
        assertProgress(guest, next, 24.75);
        save(guest, secondary ? 4 : 3, 25, 404);
        save(guest, 1, -1, 400);
        jdbc.update("UPDATE nova_catalog_local SET published=0 WHERE id=10");
        save(guest, 1, 20, 404);
        assertProgress(guest, next, 24.75);
        if (!request(new MockHttpSession(), get(API), 200).isEmpty())
            throw new AssertionError("Different guest can see existing progress");
        System.out.println("PASS MVC " + (secondary ? "secondary" : "primary"));
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("APP_SHARED_CATALOG_SCHEMA", args[1]);
        new ProgressMvcProbe(args[0], args[1]).test(false);
        new ProgressMvcProbe(args[0], args[2]).test(true);
    }
}
