package com.shortdrama.service;

import com.shortdrama.config.DemoDataSourceContext;
import com.shortdrama.config.SiteWorkspaceContext;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.*;
import org.springframework.stereotype.Component;

/** Bounded node-local timings. Never store orders, identities, URLs, parameters or response bodies. */
@Component
public final class CheckoutMetrics {
    private static final long WINDOW=TimeUnit.MINUTES.toNanos(30);
    private static final int LIMIT=512;
    private final Map<String,Deque<Sample>> windows=new HashMap<>();
    private final LongSupplier time;
    public CheckoutMetrics(){this(System::nanoTime);}
    CheckoutMetrics(LongSupplier time){this.time=time;}

    private static String scope(boolean test){
        return SiteWorkspaceContext.current()+"/"+DemoDataSourceContext.isDemo()+"/"+test;
    }
    private static final class Sample {
        final long at,total,remote,commit;
        final boolean success;
        Sample(long at,long total,long remote,long commit,boolean success){
            this.at=at;this.total=total;this.remote=remote;this.commit=commit;this.success=success;
        }
    }
    public final class Attempt implements StripeClient,AutoCloseable {
        private final long start=time.getAsLong();
        private final String key;
        private final StripeClient client;
        private long remote,commit=-1;
        private boolean success;
        private Attempt(StripeClient client,boolean test){this.client=client;key=scope(test);}
        @Override public Map<String,Object> request(String method,String path,Map<String,String> values,String idempotencyKey){
            long began=time.getAsLong();
            try{return client.request(method,path,values,idempotencyKey);}
            finally{remote+=time.getAsLong()-began;}
        }
        public void commit(Runnable action){
            long began=time.getAsLong();
            try{action.run();}finally{commit=time.getAsLong()-began;}
        }
        public void succeeded(){success=true;}
        @Override public void close(){
            long end=time.getAsLong();
            record(key,new Sample(end,end-start,remote,commit,success));
        }
    }
    public Attempt begin(StripeClient client,boolean test){return new Attempt(client,test);}
    private synchronized void record(String key,Sample value){
        Deque<Sample> samples=windows.computeIfAbsent(key,k->new ArrayDeque<>());
        if(samples.size()>=LIMIT)samples.removeFirst();
        samples.addLast(value);
    }
    private static Map<String,Object> stats(List<Sample> samples,ToLongFunction<Sample> field){
        long[] values=samples.stream().mapToLong(field).filter(x->x>=0).sorted().toArray();
        Map<String,Object> out=new LinkedHashMap<>();
        out.put("count",values.length);
        for(int p:new int[]{50,95})if(values.length>0)
            out.put("p"+p,TimeUnit.NANOSECONDS.toMillis(values[(values.length*p+99)/100-1]));
        return out;
    }
    public Map<String,Object> report(boolean test){
        long end=time.getAsLong();
        List<Sample> samples=new ArrayList<>();
        synchronized(this){
            Deque<Sample> window=windows.get(scope(test));
            if(window!=null)for(Sample sample:window)if(end-sample.at<WINDOW)samples.add(sample);
        }
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("test",test);result.put("count",samples.size());
        result.put("failed",samples.stream().filter(s->!s.success).count());
        result.put("total",stats(samples,s->s.total));
        result.put("provider",stats(samples,s->s.remote>0?s.remote:-1));
        result.put("commit",stats(samples,s->s.commit));
        return result;
    }
}
