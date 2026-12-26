package com.shortdrama.controller;

import com.shortdrama.service.SystemLogService;
import com.shortdrama.utils.R;
import java.util.Map;
import javax.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** 前端未捕获运行时错误上报：同源 CSRF 防护及会话限速，禁止把浏览器请求体/令牌写入日志。 */
@RestController
public class ClientErrorController {
    private final SystemLogService logs;
    public ClientErrorController(SystemLogService logs){this.logs=logs;}
    @PostMapping("/api/client-errors") public R error(HttpSession session,@RequestBody Map<String,String> value){
        synchronized(session){long now=System.currentTimeMillis();Long start=(Long)session.getAttribute("NOVA_ERROR_WINDOW");Integer count=(Integer)session.getAttribute("NOVA_ERROR_COUNT");if(start==null||now-start>3600000){start=now;count=0;}if(count>=30)throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"错误上报过于频繁");session.setAttribute("NOVA_ERROR_WINDOW",start);session.setAttribute("NOVA_ERROR_COUNT",count+1);}
        String message=value.getOrDefault("message",""),stack=value.getOrDefault("stack","");if(message.length()>2000||stack.length()>8000)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"错误信息过长");
        logs.record("ERROR","FRONTEND","Vue / Browser",message,null,0,0,stack);return R.ok();
    }
}
