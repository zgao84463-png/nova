package com.shortdrama.service;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 管理查询统一校验页码和每页条数，并在删除最后一页数据后回到有效页。 */
public final class Pagination {
    private Pagination() {}
    public static void validate(int page,int size) {
        if(page<1||page>100000||size<1||size>100)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"分页参数无效（每页 1–100 条）");
    }
    public static int current(int page,int size,long total) {return Math.min(page,(int)Math.max(1,(total+size-1)/size));}
}
