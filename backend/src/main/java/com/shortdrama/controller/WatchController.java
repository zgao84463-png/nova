package com.shortdrama.controller;

import com.shortdrama.service.AccountIdentityService;
import com.shortdrama.service.WatchService;
import com.shortdrama.utils.R;
import java.util.Collections;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

@RestController
public class WatchController {
    private final AccountIdentityService identity;
    private final WatchService watches;
    public WatchController(AccountIdentityService identity, WatchService watches) { this.identity = identity; this.watches = watches; }

    /** Same-origin credentialed requests retain CSRF protection; identity is server-resolved. */
    @PostMapping("/api/me/playback")
    public R record(HttpServletRequest request, @RequestBody WatchService.Snapshot snapshot) {
        if (com.shortdrama.utils.MetaBotTraffic.excluded(request)) return R.ok(); // Meta 爬虫不计播放统计
        HttpSession session = request.getSession(false);
        if (session == null || !Boolean.FALSE.equals(session.getAttribute("NOVA_SITE_MEASUREMENT")))
            return R.data(Collections.singletonMap("views",watches.record(identity.subject(), snapshot)));
        return R.ok();
    }
}
