package com.shortdrama.controller;

import com.shortdrama.service.AdminAccessService;
import com.shortdrama.service.BotTrafficService;
import com.shortdrama.utils.R;
import java.util.Map;
import javax.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

/** 管理员查看 Meta 机器人拦截/放行记录；只读，复用现有管理员会话鉴权。 */
@RestController
@RequestMapping("/api/admin/bot-traffic")
public class BotTrafficController {
    private final BotTrafficService bots;private final AdminAccessService access;
    public BotTrafficController(BotTrafficService bots,AdminAccessService access){this.bots=bots;this.access=access;}
    @GetMapping("/summary") public R summary(HttpSession session,@RequestParam Map<String,String> filters){access.requireAny(session,"bot-traffic.view");return R.data(bots.summary(filters));}
    @GetMapping("/ranking") public R ranking(HttpSession session, @RequestParam Map<String,String> filters) {
        access.requireAny(session,"bot-traffic.view");
        return R.data(bots.ranking(filters));
    }
    @GetMapping public R list(HttpSession session,@RequestParam Map<String,String> filters){access.requireAny(session,"bot-traffic.view");return R.data(bots.search(filters,session.getId()));}
}
