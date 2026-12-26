package com.shortdrama.service;

import com.shortdrama.config.SiteWorkspaceContext;
import java.util.concurrent.*;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Coalesce concurrent creation for the same local order without keeping a database
 * connection. Never share a client secret across requests. A waiter revalidates
 * the order and reads the committed session. Cross-process safety still relies
 * on the provider idempotency key and the locked final order check.
 */
public final class CheckoutGate {
    private static final class Slot {
        final ReentrantLock lock=new ReentrantLock(true);
        int users;
    }
    private final ConcurrentMap<String,Slot> slots=new ConcurrentHashMap<>();

    public <T> T run(String order,Supplier<T> request){
        String key=SiteWorkspaceContext.current()+"/"+order;
        Slot slot=slots.compute(key,(k,active)->{
            Slot result=active==null?new Slot():active;
            result.users++;
            return result;
        });
        try{
            if(!slot.lock.tryLock(15,TimeUnit.SECONDS))throw busy();
            try{return request.get();}finally{slot.lock.unlock();}
        }catch(InterruptedException e){
            Thread.currentThread().interrupt();
            throw busy();
        }finally{
            slots.compute(key,(k,active)->--active.users==0?null:active);
        }
    }
    private static ResponseStatusException busy(){
        return new ResponseStatusException(HttpStatus.CONFLICT,"Checkout is still being prepared. Please try again.");
    }
}
