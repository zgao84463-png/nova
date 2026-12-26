package com.shortdrama.controller;

import com.shortdrama.service.TrafficService;
import com.shortdrama.service.AccountIdentityService;
import com.shortdrama.service.CatalogService;
import com.shortdrama.service.PlaybackStartup;
import com.shortdrama.utils.R;
import java.util.Map;
import javax.servlet.http.*;
import org.springframework.web.bind.annotation.*;

/** 归因接口：浏览、观看与展示仅作站内统计；付费点击校验登录及订单归属，成交由服务器产生。 */
@RestController
@RequestMapping("/api/traffic")
@org.springframework.transaction.annotation.Transactional
public class TrafficController {
    @org.springframework.beans.factory.annotation.Autowired private com.shortdrama.service.ManualAttributionService attribution;
    private final TrafficService traffic;
    private final AccountIdentityService identity;
    private final CatalogService catalog;
    public TrafficController(TrafficService traffic,AccountIdentityService identity,CatalogService catalog){this.traffic=traffic;this.identity=identity;this.catalog=catalog;}
    /** 默认记录所有游客和登录用户的本站行为，广告归因仍只关联有效投流链接。 */
    @PostMapping("/visit") public R visit(HttpServletRequest req,HttpServletResponse res,@RequestBody Map<String,Object> value){Map<String,Object> result=traffic.visit(req,res,value);req.getSession().setAttribute("NOVA_SITE_MEASUREMENT",Boolean.TRUE);String subject=identity.subject();
        if(Boolean.TRUE.equals(result.get("attributed")) && !java.util.Objects.toString(value.get("trafficId"),"").trim().isEmpty())
            attribution.rememberVisit(subject,(String)req.getSession().getAttribute("NOVA_AD_CURRENT_VISIT"));
        identity.activity(subject,"PAGE_VIEW","");return R.data(result);}
    @PostMapping("/view") public R view(HttpServletRequest req,@RequestBody View value){String event=traffic.viewContent(req,value.dramaId,value.episode);catalog.validateEpisode(value.dramaId,value.episode);identity.activity(identity.subject(),"PLAY",value.dramaId+":"+value.episode);return R.data(event);}
    @PostMapping("/playback-startup")
    public R playbackStartup(HttpServletRequest request, @RequestBody PlaybackStartup value) {
        traffic.recordPlaybackStartup(request, value);
        return R.ok();
    }
    @PostMapping("/login-popup")
    public R loginPopup(HttpServletRequest request, @RequestBody LoginPopup value) {
        return R.data(traffic.loginPopup(request, value.requestKey));
    }
    /** 展示类型和剧集编号使用白名单校验，身份来自游客 Cookie 或登录会话。 */
    @PostMapping("/paywall") public R paywall(HttpServletRequest req,@RequestBody Paywall value){return R.data(traffic.paywall(req,identity.subject(),value.kind,value.requestKey,value.dramaId,value.episode));}
    @PostMapping("/withdraw") public R withdraw(HttpServletRequest req,HttpServletResponse res){traffic.withdraw(req,res);req.getSession().setAttribute("NOVA_SITE_MEASUREMENT",Boolean.FALSE);return R.ok();}
    @PostMapping("/checkout") public R checkout(HttpServletRequest req,@RequestBody Checkout value){return R.data(traffic.checkoutClicked(req,identity.purchaseSubject(),value.orderId,value.requestKey));}
    /** 不接收客户端事件名、用户 ID、金额或像素密钥，防止伪造购买事件。 */
    public static class View {public int dramaId,episode;}
    public static class LoginPopup {public String requestKey;}
    /** 单次真实展示对应一个请求键，重试沿用该键，不接收金额或任意事件名称。 */
    public static class Paywall {public String kind,requestKey;public int dramaId,episode;}
    public static class Checkout {public String orderId,requestKey;}
}
