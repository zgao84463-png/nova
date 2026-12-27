package com.shortdrama.service;

import java.time.*;
import java.util.*;
import javax.servlet.http.*;
import org.springframework.web.context.request.*;

/** TrafficService 业务契约。实现位于 service.impl，调用方依赖接口。 */
public interface TrafficService {
    Map<String, Object> options();

    void saveProduct(Long id, Map<String, Object> value);

    void savePixel(Long id, Map<String, Object> value);
    Map<String,Object> testPixel(long id, Long operatorId);

    void deleteProduct(long id);

    void deletePixel(long id);

    Map<String, Object> saveLink(Long id, Map<String, Object> value);

    Map<String, Object> saveLink(Long id, Map<String, Object> value, Long actingOperator);

    boolean deliveryEnabled();

    void deleteLink(long id);

    String landing(Map<String, Object> link);

    String macros(String p);

    List<Map<String, Object>> links(String from, String to, String p, String q);

    Map<String, Object> linksPage(String from, String to, String p, String q, int page, int size);

    Map<String, Object> linksPage(Map<String, String> values);

    Map<String, Object> decode(String value);

    String visitor(HttpServletRequest request);

    Map<String, Object> visit(HttpServletRequest request, HttpServletResponse response, Map<String, Object> value);

    void withdraw(HttpServletRequest request, HttpServletResponse response);

    String viewContent(HttpServletRequest request, int drama, int episode);
    void recordPlaybackStartup(HttpServletRequest request, PlaybackStartup value);

    String loginPopup(HttpServletRequest request, String requestKey);

    String paywall(HttpServletRequest request, String subject, String kind, String requestKey, int drama, int episode);

    void bindUser(String subject, boolean newlyRegistered);

    void bindUser(String subject, boolean newlyRegistered, String method);

    void orderCreated(String subject, String id);

    String checkoutClicked(HttpServletRequest request, String subject, String orderId, String requestKey);

    void orderPaid(String id);

    Map<String, Object> logs(int page, String traffic, String status);

    Map<String, Object> logs(int page, int size, String traffic, String status);

    void retry(long id);

    Map<String, Object> preview(long id, ConversionPayloadBuilder builder);

    public static final String COOKIE="NOVA_AD_VISITOR";
}
