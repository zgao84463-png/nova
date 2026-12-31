package com.shortdrama.service;

import java.util.*;
import javax.servlet.http.HttpSession;

public interface StaffAccessService {
    String ID = "NOVA_STAFF_ID";
    String REVISION = "NOVA_STAFF_REVISION";

    class RoleForm {
        public String name, description;
        public Boolean enabled;
        public Long revision;
        public List<String> permissions;
    }

    class StaffForm {
        public String name, username, password;
        public Boolean enabled;
        public Long revision;
        public Map<String,List<Long>> assignments;
        public Map<Long,Long> roleRevisions;
    }

    boolean login(String username, String password, HttpSession session);
    boolean reserved(String username);
    Map<String,Object> current(HttpSession session);
    void requireAny(HttpSession session, String... permissions);
    Map<String,Object> directory();
    void saveRole(Long id, RoleForm form, String actor);
    void deleteRole(long id, long revision, String actor);
    void saveStaff(Long id, StaffForm form, String actor);
}
