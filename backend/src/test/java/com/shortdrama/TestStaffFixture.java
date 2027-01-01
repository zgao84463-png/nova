package com.shortdrama;

import com.shortdrama.config.SiteWorkspaceContext;
import com.shortdrama.service.StaffAccessService;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

final class TestStaffFixture {
    private TestStaffFixture() {}

    static MockHttpSession committedSession(JdbcTemplate jdbc, String... grants) {
        if (!TransactionSynchronizationManager.isActualTransactionActive() || !SiteWorkspaceContext.primary())
            throw new IllegalStateException("Requires a primary-site transactional test");
        String key = "test"+UUID.randomUUID().toString().replace("-","");
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(jdbc.getDataSource()));
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        Long id = tx.execute(status -> {
            jdbc.update("INSERT INTO studio_role(name,description,enabled) VALUES (?,'',TRUE)",key);
            jdbc.update("INSERT INTO studio_staff(username,name,password_hash,enabled) VALUES (?,?,'disabled-login',TRUE)",key,key);
            long role = jdbc.queryForObject("SELECT id FROM studio_role WHERE name=?",Long.class,key);
            long staff = jdbc.queryForObject("SELECT id FROM studio_staff WHERE username=?",Long.class,key);
            for (String grant: grants)
                jdbc.update("INSERT INTO studio_role_permission(role_id,permission) VALUES (?,?)",role,grant);
            jdbc.update("INSERT INTO studio_staff_role(staff_id,site,role_id) VALUES (?,?,?)",staff,SiteWorkspaceContext.current(),role);
            return staff;
        });
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override public void afterCompletion(int status) {
                tx.executeWithoutResult(ignored -> {
                    jdbc.update("DELETE FROM studio_staff_role WHERE staff_id=?",id);
                    jdbc.update("DELETE FROM studio_staff WHERE id=?",id);
                    jdbc.update("DELETE FROM studio_role WHERE name=?",key);
                });
            }
        });
        MockHttpSession result = new MockHttpSession();
        result.setAttribute(StaffAccessService.ID,id);
        result.setAttribute(StaffAccessService.REVISION,1L);
        return result;
    }
}
