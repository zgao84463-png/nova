package com.shortdrama.service;

import java.util.Map;
import javax.servlet.http.HttpSession;

/** 投手账号、会话和管理员分配；业务观众账号与后台子账户隔离。 */
public interface OperatorService {
    boolean login(String username, String password, HttpSession session);
    Map<String,Object> current(HttpSession session);
    long requireOperator(HttpSession session);
    Map<String,Object> list(Map<String,String> filters);
    void save(Long id, Map<String,Object> value);
    Map<String,Object> links(Long operatorId, Map<String,String> filters);
    void assign(long linkId, Long operatorId);
    void assign(long linkId, Long operatorId, Long expectedOperatorId);
    Map<String,Object> options(long operatorId);
    Map<String,Object> trafficOptions(long operatorId);
    Map<String,Object> trafficLinks(long operatorId, Map<String,String> filters);
    Map<String,Object> saveTrafficResource(long operatorId, String resource, Long id, Map<String,Object> value);
    void deleteTrafficResource(long operatorId, String resource, long id);
    Map<String,Object> testTrafficPixel(long operatorId, long id);
}
