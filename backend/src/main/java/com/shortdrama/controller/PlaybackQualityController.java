package com.shortdrama.controller;

import com.shortdrama.service.AdminAccessService;
import com.shortdrama.service.PlaybackQualityService;
import com.shortdrama.service.RevenueAccess;
import com.shortdrama.utils.R;
import java.util.Map;
import javax.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/playback-quality")
public class PlaybackQualityController {
    private final PlaybackQualityService quality;
    private final AdminAccessService access;
    public PlaybackQualityController(PlaybackQualityService quality, AdminAccessService access) {
        this.quality=quality;
        this.access=access;
    }
    @GetMapping public R report(HttpSession session, @RequestParam Map<String,String> filters) {
        access.requireAny(session,"quality.view");
        return R.data(quality.report(filters));
    }
    @GetMapping("/funnel") public R funnel(HttpSession session, @RequestParam Map<String,String> filters) {
        access.requireAny(session,"quality.view");
        return R.data(quality.funnel(filters,RevenueAccess.forAdmin(access.isAdmin(session))));
    }
    @GetMapping("/alerts") public R alerts(HttpSession session) {
        access.requireAny(session,"quality.view");
        return R.data(quality.alerts());
    }
}
