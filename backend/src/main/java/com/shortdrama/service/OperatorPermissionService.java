package com.shortdrama.service;
import java.util.*;
public interface OperatorPermissionService {
    Map<String,Object> configuration(long operatorId);
    void save(long operatorId, Collection<String> permissions);
    Set<String> granted(long operatorId);
    void require(long operatorId, String permission);
}
