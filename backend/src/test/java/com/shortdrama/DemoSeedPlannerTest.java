package com.shortdrama;

import com.shortdrama.service.impl.DemoSeedPlanner;
import java.time.LocalDate;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class DemoSeedPlannerTest {
    @Test void dailyRoiUsesWholeCentsAndExistingFourDecimalRounding(){
        LocalDate start=LocalDate.of(2026,1,1);
        for(int i=0;i<366;i++)for(long spend:new long[]{4,100,999,10000,1234567,10000000000L}){
            long real=spend/10,added=DemoSeedPlanner.additionalRevenue(start.plusDays(i),spend,real);
            assertTrue(added>=0);assertTrue(DemoSeedPlanner.inRange(real+added,spend));
            assertEquals(added,DemoSeedPlanner.additionalRevenue(start.plusDays(i),spend,real));
        }
    }
    @Test void noSpendMeansNoFabricatedSpendOrRevenue(){assertEquals(0,DemoSeedPlanner.additionalRevenue(LocalDate.now(),0,500));assertNull(DemoSeedPlanner.ratio(500,0));}
    @Test void cannotReduceCopiedRevenueOrInventFractionalCents(){
        assertEquals(0,DemoSeedPlanner.additionalRevenue(LocalDate.now(),10000,9999));
        assertThrows(IllegalArgumentException.class,()->DemoSeedPlanner.additionalRevenue(LocalDate.now(),1,0));
    }
    @Test void retainedRealRenewalsCanAlwaysBeBalancedByAppendOnlyAttempts(){
        for(int all=0;all<=1000;all+=7)for(int paid=0;paid<=all;paid+=3){
            long[] added=DemoSeedPlanner.renewalAdditions(paid,all);
            assertTrue(added[0]>=0&&added[1]>=0);
            assertEquals(0.4,DemoSeedPlanner.ratio(paid+added[0],all+added[0]+added[1]).doubleValue(),0.00001);
        }
    }
}
