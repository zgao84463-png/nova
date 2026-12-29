package com.shortdrama;

import com.shortdrama.config.*;
import com.shortdrama.entity.*;
import com.shortdrama.service.*;
import com.shortdrama.utils.BillingSites;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real loopback MySQL schemas, no production data, external payment calls mocked. */
@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.logs.enabled=false","app.catalog.translation-enabled=false","app.traffic.queue-enabled=false","app.traffic.delivery-enabled=false"})
@EnabledIfEnvironmentVariable(named="APP_SHARED_CATALOG_SCHEMA",matches="t450_adminadmin_test_[0-9_]+")
class SharedCatalogIntegrationTest {
    static final String NOVA=BillingSites.PRIMARY,GLOWS="glowsshort.com";
    @Autowired JdbcTemplate jdbc;
    @Autowired SharedCatalogService shared;
    @Autowired AdminCatalogService admin;
    @Autowired CatalogService catalog;
    @Autowired BillingService billing;
    @Test void publicationCheckMatchesPricingAndDetailAcrossSites() {
        at(NOVA,()->{
            shared.published(nova,false);
            ResponseStatusException missing=assertThrows(ResponseStatusException.class,()->catalog.get(nova));
            ResponseStatusException pricing=assertThrows(ResponseStatusException.class,()->billing.pricing(nova));
            assertEquals(missing.getStatus(),pricing.getStatus());
            assertEquals(missing.getReason(),pricing.getReason());
            assertThrows(ResponseStatusException.class,()->catalog.detail(nova));
            assertFalse(catalog.leadingIds("Shared genre","latest",24).contains(nova));
            assertTrue(catalog.selected(Arrays.asList(nova)).isEmpty());
        });
        at(GLOWS,()->{
            assertNotNull(billing.pricing(glows));
            assertEquals(1L,catalog.detail(glows).get("episodes"));
            assertEquals(1,catalog.selected(Arrays.asList(glows)).size());
        });
    }
    @Autowired CommentService comments;
    @Autowired EngagementService engagement;
    @Autowired SiteWorkspaceSchemaGuard guard;
    @MockBean StripeClient stripe;
    int nova,glows;
    String token;
    void at(String site,Runnable action){try(SiteWorkspaceContext.Scope scope=SiteWorkspaceContext.use(site)){action.run();}}
    DramaEntity value(String title){DramaEntity d=new DramaEntity();d.setTitle(title);d.setEn(title);d.setGenre("Shared genre");d.setImage("/poster.png");return d;}
    @BeforeEach void fixture(){
        token=UUID.randomUUID().toString();
        at(NOVA,()->{DramaEntity d=admin.create(value("Shared "+token),Arrays.asList("Shared tag"));nova=d.getId();EpisodeEntity e=new EpisodeEntity();e.setTitle("Episode");e.setVideoUrl("https://cdn.example/"+token+".mp4");admin.saveEpisode(nova,1,e);});
        at(GLOWS,()->{glows=shared.local(nova);jdbc.update("INSERT IGNORE INTO nova_user(subject,display_name) VALUES ('same-subject','Glows Viewer')");});
    }
    @AfterEach void noPaymentRequests(){verifyNoInteractions(stripe);}
    @Test void migrationKeepsOldIdsAndWallets(){
        at(NOVA,()->{assertEquals(101,shared.canonical(101));assertEquals(11,jdbc.queryForObject("SELECT coins FROM nova_wallet WHERE subject='same-subject'",Integer.class));});
        at(GLOWS,()->{assertEquals(101,shared.canonical(7));assertEquals(22,jdbc.queryForObject("SELECT coins FROM nova_wallet WHERE subject='same-subject'",Integer.class));});
        guard.run();
    }
    @Test void createAndEpisodeUpdateAreVisibleFromBothSites(){
        at(GLOWS,()->{assertEquals("Shared "+token,catalog.get(glows).get("title"));DramaEntity d=value("Updated "+token);admin.update(glows,d,Arrays.asList("Shared tag"));EpisodeEntity e=new EpisodeEntity();e.setTitle("New episode");e.setVideoUrl("https://cdn.example/new.mp4");admin.saveEpisode(glows,2,e);});
        at(NOVA,()->{assertEquals("Updated "+token,catalog.get(nova).get("title"));assertEquals(2,catalog.episodes(nova).size());assertEquals("https://glowsshort.com/poster.png",catalog.get(nova).get("image"));});
    }
    @Test void metadataUpdatesLeaveLocalPlaysAloneUnlessExplicitlySet(){
        at(NOVA,()->jdbc.update("UPDATE nova_drama SET views=12 WHERE id=?",nova));
        at(GLOWS,()->{
            jdbc.update("UPDATE nova_drama SET views=7 WHERE id=?",glows);
            admin.update(glows,value("Metadata "+token),Collections.emptyList());
            assertEquals(7L,jdbc.queryForObject("SELECT views FROM nova_catalog_local WHERE id=?",Long.class,glows));
            DramaEntity edited=value("Edit "+token);
            edited.setViews(0L);
            admin.update(glows,edited,Collections.emptyList());
            assertEquals(0L,jdbc.queryForObject("SELECT views FROM nova_catalog_local WHERE id=?",Long.class,glows));
        });
        at(NOVA,()->assertEquals(12L,jdbc.queryForObject("SELECT views FROM nova_catalog_local WHERE id=?",Long.class,nova)));
    }
    @Test void publicationViewsAndPricingStayLocal(){
        at(NOVA,()->{jdbc.update("UPDATE nova_drama SET views=views+1 WHERE id=?",nova);jdbc.update("INSERT INTO nova_drama_pricing(drama_id,free_episodes,coin_price) VALUES (?,3,25)",nova);shared.published(nova,false);assertThrows(ResponseStatusException.class,()->catalog.get(nova));assertTrue(catalog.selected(Arrays.asList(nova)).isEmpty());});
        at(GLOWS,()->{assertNotNull(catalog.get(glows));assertEquals(0L,((Number)catalog.get(glows).get("views")).longValue());assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_drama_pricing WHERE drama_id=?",Integer.class,glows));});
        at(NOVA,()->{shared.published(nova,true);assertEquals(1L,((Number)catalog.get(nova).get("views")).longValue());});
    }
    @Test void likesAndFavoritesAggregateButPersonalStateDoesNot(){
        at(NOVA,()->{engagement.like(nova,"same-subject",true);jdbc.update("INSERT INTO nova_favorite(subject,drama_id) VALUES ('same-subject',?)",nova);});
        at(GLOWS,()->{Map<String,Object> state=engagement.summary(glows,"same-subject");assertEquals(1L,state.get("likeCount"));assertEquals(1L,state.get("favoriteCount"));assertEquals(false,state.get("liked"));assertEquals(false,state.get("saved"));engagement.like(glows,"same-subject",true);});
        at(NOVA,()->assertEquals(2L,engagement.summary(nova,null).get("likeCount")));
    }
    @Test void pendingCommentsNeverLeakToSameSubjectAtOtherSite(){
        final String[] id={null};
        at(NOVA,()->{id[0]=comments.submit(nova,"same-subject",1,"Private "+token).get("id").toString();assertEquals(1L,comments.visible(nova,1,20,"same-subject").get("total"));});
        at(GLOWS,()->assertEquals(0L,comments.visible(glows,1,20,"same-subject").get("total")));
        at(NOVA,()->comments.review(id[0],"PENDING","APPROVED","","test"));
        at(GLOWS,()->{assertEquals(1L,comments.visible(glows,1,20,"same-subject").get("total"));Map row=(Map)((List)comments.visible(glows,1,20,"same-subject").get("items")).get(0);assertEquals(false,row.get("own"));assertEquals(glows,((Number)((Map)((List)comments.search(Collections.singletonMap("q",token)).get("items")).get(0)).get("dramaId")).intValue());});
    }
    @Test void sharedRepliesAndReactionCascadesWork(){
        final String[] ids=new String[2];
        at(NOVA,()->{ids[0]=comments.submit(nova,"same-subject",1,"Root "+token).get("id").toString();comments.review(ids[0],"PENDING","APPROVED","","test");});
        at(GLOWS,()->{ids[1]=comments.submit(glows,"same-subject",1,"Reply "+token,ids[0]).get("id").toString();comments.review(ids[1],"PENDING","APPROVED","","test");comments.like(glows,ids[0],"same-subject",true);assertEquals(1L,comments.replies(glows,ids[0],1,20,null).get("total"));});
        jdbc.update("DELETE FROM "+SharedCatalogContext.table("nova_shared_comment")+" WHERE id=?",ids[0]);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM "+SharedCatalogContext.table("nova_shared_comment")+" WHERE id IN (?,?)",Integer.class,(Object[])ids));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM "+SharedCatalogContext.table("nova_shared_comment_like")+" WHERE comment_id=?",Integer.class,ids[0]));
    }
    @Test void failedMappingWriteRollsBackEverySite(){
        String schema=SiteWorkspaceContext.databases().get(GLOWS);
        String sequence="`"+schema+"`.nova_catalog_sequence";
        long before=jdbc.queryForObject("SELECT next_id FROM "+SharedCatalogContext.table("nova_shared_sequence")+" WHERE name='DRAMA'",Long.class);
        long old=jdbc.queryForObject("SELECT next_id FROM "+sequence+" WHERE name='DRAMA'",Long.class);
        jdbc.update("UPDATE "+sequence+" SET next_id=7 WHERE name='DRAMA'");
        try{assertThrows(RuntimeException.class,()->admin.create(value("Rollback "+token),Collections.emptyList()));assertEquals(before,jdbc.queryForObject("SELECT next_id FROM "+SharedCatalogContext.table("nova_shared_sequence")+" WHERE name='DRAMA'",Long.class));assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_drama WHERE title=?",Integer.class,"Rollback "+token));}
        finally{jdbc.update("UPDATE "+sequence+" SET next_id=? WHERE name='DRAMA'",old);}
    }
    @Test void concurrentCreatorsGetDistinctSharedIds() throws Exception {
        ExecutorService pool=Executors.newFixedThreadPool(3);
        try{List<Future<Integer>> results=new ArrayList<>();for(int i=0;i<3;i++){final int number=i;results.add(pool.submit(()->admin.create(value("Concurrent "+token+number),Collections.emptyList()).getId()));}Set<Integer> ids=new HashSet<>();for(Future<Integer> result:results)ids.add(result.get(15,TimeUnit.SECONDS));assertEquals(3,ids.size());at(GLOWS,()->{for(int id:ids)assertNotNull(catalog.get(shared.local(id)));});}finally{pool.shutdownNow();}
    }

    @Test void twoSitesCreatingSameEpisodeHaveOneWinner() throws Exception {
        java.util.concurrent.CyclicBarrier start=new java.util.concurrent.CyclicBarrier(2);
        java.util.concurrent.ExecutorService pool=java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            List<java.util.concurrent.Future<Integer>> results=new ArrayList<>();
            for(String site:Arrays.asList(NOVA,GLOWS))results.add(pool.submit(()->{
                try(SiteWorkspaceContext.Scope scope=SiteWorkspaceContext.use(site)){
                    EpisodeEntity value=new EpisodeEntity();
                    value.setTitle(site);value.setVideoUrl("https://cdn.example/"+site+".mp4");
                    start.await(10,java.util.concurrent.TimeUnit.SECONDS);
                    try{admin.saveEpisode(site.equals(NOVA)?nova:glows,4,value);return 200;}
                    catch(ResponseStatusException ex){return ex.getStatus().value();}
                }
            }));
            List<Integer> codes=new ArrayList<>();
            for(java.util.concurrent.Future<Integer> r:results)codes.add(r.get(20,java.util.concurrent.TimeUnit.SECONDS));
            Collections.sort(codes);
            assertEquals(Arrays.asList(200,409),codes);
            String winner=results.get(0).get()==200?NOVA:GLOWS;
            at(GLOWS,()->assertEquals(winner,jdbc.queryForObject("SELECT title FROM nova_episode WHERE drama_id=? AND number=4",String.class,glows)));
        } finally { pool.shutdownNow(); }
    }

    @Test @org.springframework.transaction.annotation.Transactional
    void sharedDeleteArchivesBothLocalProgressRowsAndRecreationCannotInheritThem() {
        // Use the migrated pair. Its local IDs differ and both original rows predate the shared view.
        int savedId=jdbc.queryForObject("SELECT id FROM nova_episode WHERE drama_id=101 AND number=1",Integer.class);
        Map<String,String> schemas=com.shortdrama.config.SharedCatalogContext.databases();
        for(String site:Arrays.asList(NOVA,GLOWS)){
            int local=site.equals(NOVA)?101:7;
            String schema=schemas.get(site);
            jdbc.update("INSERT INTO "+schema+".nova_progress(subject,drama_id,episode_number,seconds) VALUES ('same-subject',?,1,47)",local);
        }
        admin.deleteEpisode(101,1,savedId);
        EpisodeEntity fresh=new EpisodeEntity();fresh.setTitle("Replacement");fresh.setVideoUrl("/new.mp4");
        admin.saveEpisode(101,1,fresh);
        for(String site:Arrays.asList(NOVA,GLOWS)){
            int local=site.equals(NOVA)?101:7;
            String schema=schemas.get(site);
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM "+schema+".nova_progress WHERE drama_id=?",Integer.class,local));
            assertEquals(47,jdbc.queryForObject("SELECT seconds FROM "+schema+".nova_episode_progress_archive WHERE episode_id=? AND drama_id=?",Integer.class,savedId,local));
            int current=jdbc.queryForObject("SELECT id FROM "+schema+".nova_episode WHERE drama_id=? AND number=1",Integer.class,local);
            assertNotEquals(savedId,current);
        }
        assertThrows(ResponseStatusException.class,()->admin.deleteEpisode(101,1,savedId));
    }
}
