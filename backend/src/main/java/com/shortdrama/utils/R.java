package com.shortdrama.utils;
import java.util.LinkedHashMap;
/**
 * 统一业务响应结构，沿用参考项目的链式 Map 风格。
 * code 为业务状态码（0 表示成功），msg 为消息，data 为可选业务数据。
 * 此对象不直接设置 HTTP 状态，错误 HTTP 状态由控制器或异常处理器设置。
 */
public class R extends LinkedHashMap<String, Object> {
    /**
     * 初始化成功状态与默认消息。
     */
    public R() { put("code", 0); put("msg", "success"); }
    /**
     * 创建不含业务数据的成功响应。
     */
    public static R ok() { return new R(); }
    /**
     * 创建携带 data 字段的成功响应。
     */
    public static R data(Object value) { return ok().put("data", value); }
    /**
     * 创建指定业务错误码与提示消息的响应。
     */
    public static R error(int code, String msg) { return new R().put("code", code).put("msg", msg); }
    /**
     * 添加字段并返回当前响应对象，便于链式调用；与普通 Map.put 返回旧值的语义不同。
     */
    @Override public R put(String key, Object value) { super.put(key, value); return this; }
}
