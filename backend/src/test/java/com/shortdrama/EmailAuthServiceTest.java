package com.shortdrama;
import com.shortdrama.service.impl.EmailAuthServiceImpl;
import com.shortdrama.service.impl.EmailAuthServiceImpl;

import com.shortdrama.service.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;

/** 同邮箱并发创建只进入唯一账户，禁用身份仍拒绝登录，不重复记录注册。 */
class EmailAuthServiceTest {
    @Test void concurrentEmailCreationSignsIntoWinnerWithoutPassword() { verifyConflict(true); }
    @Test void concurrentEmailCreationDoesNotBypassDisabledAccount() { verifyConflict(false); }
    private void verifyConflict(boolean allowed) {
        JdbcTemplate jdbc=mock(JdbcTemplate.class);
        AccountIdentityService identity=mock(AccountIdentityService.class);TrafficService traffic=mock(TrafficService.class);
        EmailAuthService service=new EmailAuthServiceImpl(jdbc,identity,traffic,mock(PlatformTransactionManager.class));
        when(identity.subject()).thenReturn("guest:loser");
        String email="new@example.test";
        when(jdbc.queryForList("SELECT subject FROM nova_email_account WHERE email=?",email)).thenReturn(Collections.emptyList());
        Map<String,Object> existing=Collections.singletonMap("subject","winner");
        when(jdbc.queryForList("SELECT subject FROM nova_email_account WHERE email=? FOR UPDATE",email)).thenReturn(Collections.singletonList(existing));
        when(jdbc.update(eq("INSERT INTO nova_email_account(email,subject,password_hash) VALUES (?,?,?)"),eq(email),eq("guest:loser"),anyString())).thenThrow(new DuplicateKeyException("concurrent email"));
        EmailAuthService.Credentials value=new EmailAuthService.Credentials();value.email=email;
        if(!allowed)doThrow(new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,"This account is unavailable.")).when(identity).check("winner");
        if(allowed){EmailAuthService.LoginResult result=service.login(value);assertFalse(result.newAccount);assertEquals("winner",result.subject);verify(identity).check("winner");verify(identity).claimGuest("winner");verify(traffic).bindUser("winner",false,"email");verify(identity).activity("winner","LOGIN","");}
        else {assertEquals(403,assertThrows(ResponseStatusException.class,()->service.login(value)).getRawStatusCode());verifyNoInteractions(traffic);verify(identity,never()).claimGuest(anyString());}
        verify(identity,never()).activity(anyString(),eq("REGISTER"),anyString());
        verify(jdbc,never()).update(startsWith("UPDATE nova_user"),any(),any(),any());
    }
}
