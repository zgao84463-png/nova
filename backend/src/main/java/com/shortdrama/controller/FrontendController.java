package com.shortdrama.controller;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Java 直连部署的前端页面入口。
 * 前端仍独立构建，生产时由内置 Tomcat 读取外部 dist 目录；刷新已知页面返回 Vue 入口。
 * 仅匹配页面路由，避免将接口、视频、未知静态文件错误地返回为 HTML。
 */
@Controller
@ConditionalOnProperty(name = "app.serve-frontend", havingValue = "true")
public class FrontendController {
    /** 返回 Vue 页面入口，具体页面由前端根据当前地址选择。 */
    @GetMapping({"/adminadmin", "/adminadmin/**", "/", "/discover", "/ranking", "/favorites", "/admin", "/admin/home",
        "/disputes", "/admin/disputes", "/admin/traffic", "/admin/logs", "/admin/storage", "/admin/billing", "/admin/orders", "/admin/comments", "/admin/watch", "/admin/marketing", "/admin/operators", "/admin/my-traffic", "/about", "/terms", "/privacy",
        "/cookies", "/copyright", "/youth-protection"})
    public String index() {
        return "forward:/index.html";
    }
}
