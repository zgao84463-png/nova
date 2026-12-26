package com.shortdrama.utils;

import com.shortdrama.config.SharedCatalogContext;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;

/** Delegate to the original template so comment writes participate in the caller's existing transaction. */
public final class SharedCommentJdbc extends JdbcTemplate {
    private final JdbcTemplate delegate;
    public SharedCommentJdbc(JdbcTemplate delegate){this.delegate=delegate;}
    @Override public <T>T queryForObject(String sql,Class<T> type){return delegate.queryForObject(SharedCatalogContext.commentSql(sql),type);}
    @Override public <T>List<T> queryForList(String sql,Class<T> type){return delegate.queryForList(SharedCatalogContext.commentSql(sql),type);}
    @Override public List<Map<String,Object>> queryForList(String sql){return delegate.queryForList(SharedCatalogContext.commentSql(sql));}
    @Override public Map<String,Object> queryForMap(String sql){return delegate.queryForMap(SharedCatalogContext.commentSql(sql));}
    @Override public int update(String sql){return delegate.update(SharedCatalogContext.commentSql(sql));}
    @Override public <T>T queryForObject(String sql,Class<T> type,Object... args){return delegate.queryForObject(SharedCatalogContext.commentSql(sql),type,args);}
    @Override public <T>List<T> queryForList(String sql,Class<T> type,Object... args){return delegate.queryForList(SharedCatalogContext.commentSql(sql),type,args);}
    @Override public List<Map<String,Object>> queryForList(String sql,Object... args){return delegate.queryForList(SharedCatalogContext.commentSql(sql),args);}
    @Override public Map<String,Object> queryForMap(String sql,Object... args){return delegate.queryForMap(SharedCatalogContext.commentSql(sql),args);}
    @Override public int update(String sql,Object... args){return delegate.update(SharedCatalogContext.commentSql(sql),args);}
}
