package com.shortdrama.service.impl;

import com.shortdrama.service.*;

import java.time.*;
import java.util.*;
import javax.servlet.http.HttpServletRequest;
import javax.validation.constraints.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** 前台仅凭邮箱注册或登录；保留限流、禁用检查及历史权益认领，不合并 Google 身份。 */
@Service("emailAuthService")
public class EmailAuthServiceImpl implements EmailAuthService {
    private final JdbcTemplate jdbc;private final AccountIdentityService identity;private final TrafficService traffic;private final TransactionTemplate transactions;
    private final BCryptPasswordEncoder encoder=new BCryptPasswordEncoder(12);
    public EmailAuthServiceImpl(JdbcTemplate jdbc,AccountIdentityService identity,TrafficService traffic,org.springframework.transaction.PlatformTransactionManager manager){this.jdbc=jdbc;this.identity=identity;this.traffic=traffic;this.transactions=new TransactionTemplate(manager);transactions.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);}
    /** IP 和邮箱分别限流，不依赖可丢弃的浏览器会话；被拒绝的请求也保留尝试次数。 */
    @Override
    public void rate(HttpServletRequest request,String email){for(String value:Arrays.asList("ip:"+request.getRemoteAddr(),"email:"+normalize(email))){Integer attempts=transactions.execute(s->{String key=ConversionPayloadBuilder.hash(value);LocalDateTime now=LocalDateTime.now(ZoneOffset.UTC);jdbc.update("INSERT INTO nova_auth_rate(rate_key,window_at,attempts) VALUES (?,?,1) ON DUPLICATE KEY UPDATE attempts=IF(window_at<?,1,attempts+1),window_at=IF(window_at<?,VALUES(window_at),window_at)",key,now,now.minusMinutes(15),now.minusMinutes(15));return jdbc.queryForObject("SELECT attempts FROM nova_auth_rate WHERE rate_key=?",Integer.class,key);});if(attempts>30)throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"Too many attempts. Please try again in 15 minutes.");}}
    @Override
    @Transactional public String register(Credentials value){String email=normalize(value.email);if(identity.authenticated())throw new ResponseStatusException(HttpStatus.CONFLICT,"Please sign out before creating another account.");
        String subject=identity.subject();
        try{jdbc.update("INSERT INTO nova_email_account(email,subject,password_hash) VALUES (?,?,?)",email,subject,unusedPassword());}catch(DuplicateKeyException e){throw new ResponseStatusException(HttpStatus.CONFLICT,"Unable to register this email. Try signing in.");}
        jdbc.update("UPDATE nova_user SET email=?,display_name=?,account_kind='EMAIL',created_at=CURRENT_TIMESTAMP WHERE subject=?",email,email.substring(0,email.indexOf('@')),subject);
        identity.claimGuest(subject);traffic.bindUser(subject,true,"email");identity.activity(subject,"REGISTER","");return subject;
    }
    /** 统一邮箱入口：新邮箱创建账户，已有邮箱直接登录，不读取或覆盖原密码。 */
    @Override
    @Transactional public LoginResult login(Credentials value){if(identity.authenticated())throw new ResponseStatusException(HttpStatus.CONFLICT,"You are already signed in.");
        String email=normalize(value.email);
        List<Map<String,Object>> rows=emailAccount(email,false);
        if(rows.isEmpty()){
            String subject=identity.subject();
            boolean created=false;
            try{jdbc.update("INSERT INTO nova_email_account(email,subject,password_hash) VALUES (?,?,?)",email,subject,unusedPassword());created=true;}
            catch(DuplicateKeyException duplicate){
                // 并发请求可能已创建同邮箱；当前读取得唯一账户，不重复创建或记录注册。
                rows=emailAccount(email,true);
                if(rows.isEmpty())throw new ResponseStatusException(HttpStatus.CONFLICT,"Unable to create your account. Please try again.");
            }
            if(created){
                jdbc.update("UPDATE nova_user SET email=?,display_name=?,account_kind='EMAIL',created_at=CURRENT_TIMESTAMP WHERE subject=?",email,email.substring(0,email.indexOf('@')),subject);
                identity.claimGuest(subject);traffic.bindUser(subject,true,"email");identity.activity(subject,"REGISTER","");
                return new LoginResult(subject,true);
            }
        }
        String subject=rows.get(0).get("subject").toString();identity.check(subject);identity.claimGuest(subject);traffic.bindUser(subject,false,"email");identity.activity(subject,"LOGIN","");return new LoginResult(subject,false);
    }
    private List<Map<String,Object>> emailAccount(String email,boolean currentRead){return jdbc.queryForList("SELECT subject FROM nova_email_account WHERE email=?"+(currentRead?" FOR UPDATE":""),email);}
    
    private String normalize(String email){return email==null?"":email.trim().toLowerCase(Locale.ROOT);}
    /** 兼容历史非空列；新账户存随机值的哈希，原账户哈希不改动，不作为登录凭据。 */
    private String unusedPassword(){return encoder.encode(UUID.randomUUID().toString()+UUID.randomUUID().toString());}
    /** 只要求邮箱；旧客户端传来的 password 被忽略。 */
    
}
