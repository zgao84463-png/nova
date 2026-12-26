package com.shortdrama.service;

import org.springframework.security.core.Authentication;

public interface FrontendLoginService {
    String issue(String origin,String challenge,Authentication authentication);
    Authentication consume(String origin,String code,String verifier);
}
