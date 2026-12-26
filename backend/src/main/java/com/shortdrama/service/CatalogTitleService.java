package com.shortdrama.service;
import java.util.Map;
public interface CatalogTitleService {
    Map<Integer,String> titles();
    void translatePending();
}
