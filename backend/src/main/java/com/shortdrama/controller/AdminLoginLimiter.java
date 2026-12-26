package com.shortdrama.controller;

import java.util.*;
import javax.servlet.http.HttpServletRequest;

/** Shared by both sites. Bound expensive password checks before accessing the database. */
final class AdminLoginLimiter {
    private final LinkedHashMap<String,Bucket> sources=new LinkedHashMap<>(64,0.75f,true);
    private final Bucket total=new Bucket(6,System.nanoTime());
    private int active;
    static String source(HttpServletRequest request){
        String peer=request.getRemoteAddr();
        if("127.0.0.1".equals(peer)||"::1".equals(peer)||"0:0:0:0:0:0:0:1".equals(peer)){
            String addr=request.getHeader("X-Real-IP");
            if(addr!=null && addr.matches("[0-9A-Fa-f:.]{2,45}"))return addr;
        }
        return peer;
    }
    synchronized boolean acquire(String source,long now){
        if(active>=2)return false;
        Bucket local=sources.computeIfAbsent(source,k->new Bucket(10,now));
        if(sources.size()>8192)sources.remove(sources.keySet().iterator().next());
        local.refill(now,10,6_000_000_000L);
        total.refill(now,6,333_333_334L);
        if(local.tokens<1 || total.tokens<1)return false;
        local.tokens--;
        total.tokens--;
        active++;
        return true;
    }
    synchronized void release(String source,boolean success){
        active--;
        if(success){
            Bucket local=sources.get(source);
            if(local!=null)local.tokens=Math.min(10,local.tokens+1);
            total.tokens=Math.min(6,total.tokens+1);
        }
    }
    private static final class Bucket {
        double tokens;
        long last;
        Bucket(int capacity,long now){tokens=capacity;last=now;}
        void refill(long now,int capacity,long nanos){
            if(now>last){tokens=Math.min(capacity,tokens+(now-last)/(double)nanos);last=now;}
        }
    }
}
