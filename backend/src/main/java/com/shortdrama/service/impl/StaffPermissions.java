package com.shortdrama.service.impl;

import com.shortdrama.config.SharedCatalogContext;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Only explicitly delegated business functions belong here. No wildcard or administrator grant. */
final class StaffPermissions {
    private StaffPermissions() {}

    private static final String[][] MENU = {
        {"library", "片库管理", "view", "查看资料", "preview", "分集预览", "create", "新增短剧", "edit", "编辑剧目与封面", "publish", "本站上下架"},
        {"home", "首页配置", "view", "查看配置", "edit", "编辑并发布首页"},
        {"taxonomy", "类型与标签", "view", "查看分类", "manage", "新增与改名"},
        {"comments", "评论审核", "view", "查看评论与作者", "review", "通过、拒绝与隐藏"},
        {"traffic", "投流分析", "view", "全站概览与趋势", "groups", "维度对比与剧集 ROI", "details", "行为与订单明细", "export", "导出当前页"},
        {"marketing", "消耗与 ROI", "view", "全站消耗、主动付款与 ROI", "returns", "主动回款与客户明细", "entry", "录入与修改全站消耗", "export", "导出报表"},
        {"watch", "观看数据分析", "view", "全站观看报表", "details", "观看会话明细", "export", "导出明细页"},
        {"quality", "播放质量监控", "view", "查看播放质量"},
        {"orders", "订单管理", "view", "订单、用户与收入报表", "export", "导出当前页"},
        {"users", "用户管理", "view", "查看用户与邮箱", "activity", "行为与消费记录", "rename", "修改昵称", "status", "停用与启用用户"},
        {"bot-traffic", "机器人拦截", "view", "查看拦截记录与统计"}
    };
    private static final Set<String> KNOWN = new LinkedHashSet<>();
    private static final Set<String> SHARED = new LinkedHashSet<>(Arrays.asList(
        "library.create", "library.edit", "taxonomy.manage", "comments.view", "comments.review"));
    static {
        for (String[] row : MENU)
            for (int i=2; i<row.length; i+=2) KNOWN.add(row[0]+"."+row[i]);
    }

    static Set<String> shared() {
        return SharedCatalogContext.enabled() ? SHARED : Collections.emptySet();
    }

    static List<Map<String,Object>> menus() {
        List<Map<String,Object>> menus = new ArrayList<>();
        for (String[] row : MENU) {
            Map<String,Object> menu = new LinkedHashMap<>();
            menu.put("id", row[0]);
            menu.put("name", row[1]);
            List<Map<String,String>> functions = new ArrayList<>();
            for (int i=2; i<row.length; i+=2) {
                Map<String,String> item = new LinkedHashMap<>();
                item.put("key", row[0]+"."+row[i]);
                item.put("name", row[i+1]);
                functions.add(item);
            }
            menu.put("functions", functions);
            menus.add(menu);
        }
        return menus;
    }

    static boolean valid(String key, Collection<String> keys) {
        if (!KNOWN.contains(key) || !keys.contains(key.substring(0,key.indexOf('.'))+".view")) return false;
        if ("watch.export".equals(key)) return keys.contains("watch.details");
        if ("traffic.export".equals(key)) return keys.contains("traffic.groups") || keys.contains("traffic.details");
        return true;
    }

    static Set<String> validate(List<String> input) {
        if (input == null || input.isEmpty() || input.size() > KNOWN.size())
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请至少选择一个有效菜单");
        Set<String> keys = new LinkedHashSet<>(input);
        for (String key : keys) if (!valid(key, keys))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "权限无效，请先开启所属菜单和对应明细或对比功能");
        return keys;
    }
}
