package com.shortdrama;
import com.shortdrama.service.*;
import com.shortdrama.service.impl.HomepageServiceImpl;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
class HomeCacheTest {
 @Test void oneRankingPerSortAndOneBatchForAllHomepageCards() {
    CatalogService catalog=mock(CatalogService.class);
    HomepageService.Config home=new HomepageService.Config();
    HomepageService.Section top=new HomepageService.Section();
    top.limit=8;
    HomepageService.Section small=new HomepageService.Section();
    small.limit=3;
    HomepageService.Section manual=new HomepageService.Section();
    manual.mode="manual"; manual.limit=2; manual.dramaIds=Arrays.asList(100,9,3,2);
    home.sections=Arrays.asList(top,small,manual);
    HomepageServiceImpl service=new HomepageServiceImpl(null,null,catalog) {
        public Config config(){return home;}
    };
    when(catalog.leadingIds("", "popular",8)).thenReturn(Arrays.asList(1,2,3,4,5,6,7,8));
    List<Map<String,Object>> cards=new ArrayList<>();
    for(int i=1;i<=9;i++) cards.add(Collections.singletonMap("id",i));
    when(catalog.selected(anyList())).thenReturn(cards);
    Map<String,Object> page=service.home();
    verify(catalog).leadingIds("", "popular",8);
    verify(catalog).selected(Arrays.asList(100,9,3,2,1,4,5,6,7,8));
    verifyNoMoreInteractions(catalog);
    assertEquals(cards.subList(0,6), ((Map<?,?>)page.get("hero")).get("items"));
    assertEquals(cards.subList(0,6), ((Map<?,?>)page.get("exitRecommendations")).get("items"));
    List<?> sections=(List<?>)page.get("sections");
    assertEquals(cards.subList(0,8), ((Map<?,?>)sections.get(0)).get("items"));
    assertEquals(cards.subList(0,3), ((Map<?,?>)sections.get(1)).get("items"));
    assertEquals(Arrays.asList(cards.get(8),cards.get(2)), ((Map<?,?>)sections.get(2)).get("items"));
 }
 @Test void simultaneousRefreshBuildsOnce() throws Exception {
    CatalogService catalog=mock(CatalogService.class);
    HomepageServiceImpl service=new HomepageServiceImpl(null,null,catalog){
      public Config config(){return new Config();}
    };
    when(catalog.leadingIds("", "popular",6)).thenReturn(Collections.singletonList(42));
    ExecutorService pool=Executors.newFixedThreadPool(6);
    try{
        List<Future<Map<String,Object>>> results=new ArrayList<>();
        for(int i=0;i<10;i++)results.add(pool.submit(service::home));
        for(Future<Map<String,Object>> f:results)assertSame(results.get(0).get(),f.get());
        assertSame(results.get(0).get(),service.home());
        verify(catalog).leadingIds("", "popular",6);
        verify(catalog).selected(Collections.singletonList(42));
        verifyNoMoreInteractions(catalog);
    }finally{pool.shutdownNow();}
 }
}
