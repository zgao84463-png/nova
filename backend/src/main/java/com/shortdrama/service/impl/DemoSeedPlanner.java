package com.shortdrama.service.impl;

import java.math.*;
import java.time.LocalDate;

/** Pure integer planning: never alters spend or copied payments. */
public final class DemoSeedPlanner {
    private DemoSeedPlanner(){}
    public static BigDecimal ratio(long revenue,long spend){return spend<=0?null:BigDecimal.valueOf(revenue).divide(BigDecimal.valueOf(spend),4,RoundingMode.HALF_UP);}
    public static boolean inRange(long revenue,long spend){BigDecimal r=ratio(revenue,spend);return r!=null&&r.compareTo(new BigDecimal("0.22"))>=0&&r.compareTo(new BigDecimal("0.25"))<=0;}
    public static long additionalRevenue(LocalDate day,long spend,long real){
        if(spend<=0)return 0;
        BigDecimal target=new BigDecimal("0.22").add(BigDecimal.valueOf(Math.floorMod(day.toString().hashCode(),30001),6));
        long amount=BigDecimal.valueOf(spend).multiply(target).setScale(0,RoundingMode.HALF_UP).longValueExact();
        if(ratio(amount,spend).compareTo(new BigDecimal("0.22"))<0)amount++;
        if(ratio(amount,spend).compareTo(new BigDecimal("0.25"))>0)amount--;
        if(!inRange(amount,spend))throw new IllegalArgumentException("Spend too small for a whole-cent ROI in range: "+day);
        return Math.max(0,amount-real);
    }
    /** Exact 2/5 target, at least five synthetic attempts, retaining every existing attempt. */
    public static long[] renewalAdditions(long successes,long attempts){
        if(successes<0||attempts<successes)throw new IllegalArgumentException("Invalid renewal counts");
        long groups=Math.max((successes+1)/2,(attempts-successes+2)/3);
        groups=Math.max(groups,(attempts+9)/5);
        return new long[]{Math.subtractExact(Math.multiplyExact(groups,2),successes),Math.subtractExact(Math.multiplyExact(groups,3),attempts-successes)};
    }
}
