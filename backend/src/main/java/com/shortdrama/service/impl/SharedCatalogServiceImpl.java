package com.shortdrama.service.impl;

import com.shortdrama.config.*;
import com.shortdrama.entity.*;
import com.shortdrama.service.SharedCatalogService;
import com.shortdrama.utils.BillingSites;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Common metadata and episodes, with immutable site-local IDs and local publication/play counts. */
@Service
public class SharedCatalogServiceImpl implements SharedCatalogService {
    private final JdbcTemplate jdbc;
    public SharedCatalogServiceImpl(JdbcTemplate jdbc){this.jdbc=jdbc;}
    private String t(String name){return SharedCatalogContext.table("nova_shared_"+name);}
    @Override public int canonical(int id){
        List<Integer> found=jdbc.queryForList("SELECT shared_id FROM nova_catalog_local WHERE id=?",Integer.class,id);
        if(found.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"短剧不存在");return found.get(0);
    }
    @Override public int local(int id){
        List<Integer> found=jdbc.queryForList("SELECT id FROM nova_catalog_local WHERE shared_id=?",Integer.class,id);
        if(found.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"短剧不存在");return found.get(0);
    }
    private int next(String schema){
        jdbc.update("UPDATE `"+schema+"`.nova_catalog_sequence SET next_id=next_id+1 WHERE name='DRAMA'");
        return jdbc.queryForObject("SELECT next_id-1 FROM `"+schema+"`.nova_catalog_sequence WHERE name='DRAMA'",Integer.class);
    }
    private String media(String value){return value!=null&&value.startsWith("/")?"https://"+SiteWorkspaceContext.current()+value:value;}
    private Object[] values(DramaEntity d){return new Object[]{d.getTitle(),d.getEn(),d.getGenre(),d.getDescription(),media(d.getImage()),d.getRating(),d.getStatus(),d.getColor(),d.getTags(),d.getLikeBase(),d.getFavoriteBase(),d.getViewBase()==null?0L:d.getViewBase()};}
    @Override @Transactional public DramaEntity create(DramaEntity d){
        // All writers lock the global allocator first, then site allocators in stable schema order.
        jdbc.update("UPDATE "+t("sequence")+" SET next_id=next_id+1 WHERE name='DRAMA'");
        int id=jdbc.queryForObject("SELECT next_id-1 FROM "+t("sequence")+" WHERE name='DRAMA'",Integer.class);
        List<Object> args=new ArrayList<>(Arrays.asList(values(d)));args.add(id);
        jdbc.update("INSERT INTO "+t("drama")+"(title,en,genre,description,image,rating,status,color,tags,like_base,favorite_base,view_base,id,views) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,0)",args.toArray());
        int selected=0;
        for(Map.Entry<String,String> site:SharedCatalogContext.databases().entrySet()){
            String schema=site.getValue();int local;
            if(BillingSites.PRIMARY.equals(site.getKey())){local=id;jdbc.update("UPDATE `"+schema+"`.nova_catalog_sequence SET next_id=GREATEST(next_id,?) WHERE name='DRAMA'",id+1);}
            else local=next(schema);
            jdbc.update("INSERT INTO `"+schema+"`.nova_catalog_local(id,shared_id,views,published) VALUES (?,?,?,TRUE)",local,id,site.getKey().equals(SiteWorkspaceContext.current())?d.getViews():0L);
            if(site.getKey().equals(SiteWorkspaceContext.current()))selected=local;
        }
        if(selected==0)throw new IllegalStateException("Catalogue site not configured");d.setId(selected);return d;
    }
    @Override @Transactional public void update(int local,DramaEntity d){
        List<Object> args=new ArrayList<>(Arrays.asList(values(d)));args.add(canonical(local));
        jdbc.update("UPDATE "+t("drama")+" SET title=?,en=?,genre=?,description=?,image=?,rating=?,status=?,color=?,tags=?,like_base=?,favorite_base=?,view_base=? WHERE id=?",args.toArray());
        if (d.getViews() != null) jdbc.update("UPDATE nova_catalog_local SET views=? WHERE id=?",d.getViews(),local);
    }
    @Override @Transactional public void episode(int id,int number,EpisodeEntity e){
        jdbc.update("INSERT INTO "+t("episode")+"(drama_id,number,title,video_url,sample) VALUES (?,?,?,?,?) ON DUPLICATE KEY UPDATE title=VALUES(title),video_url=VALUES(video_url),sample=VALUES(sample)",canonical(id),number,e.getTitle(),media(e.getVideoUrl()),Boolean.TRUE.equals(e.getSample()));
    }
    /** Manual edits target the original primary key. Only the transcode path may publish a replacement. */
    @Override @Transactional public void saveEpisode(int id,int number,EpisodeEntity e) {
        int drama=canonical(id);
        if(e.getId()==null) {
            jdbc.update("INSERT INTO "+t("episode")+"(drama_id,number,title,video_url,sample) VALUES (?,?,?,?,?)",
                drama,number,e.getTitle(),media(e.getVideoUrl()),Boolean.TRUE.equals(e.getSample()));
            return;
        }
        if(jdbc.queryForList("SELECT id FROM "+t("episode")+" WHERE id=? AND drama_id=? AND number=? FOR UPDATE", e.getId(),drama,number).isEmpty())
            throw new ResponseStatusException(HttpStatus.CONFLICT,"剧集已删除或重建，请刷新后再编辑");
        jdbc.update("UPDATE "+t("episode")+" SET title=?,video_url=?,sample=? WHERE id=?",e.getTitle(),media(e.getVideoUrl()),Boolean.TRUE.equals(e.getSample()),e.getId());
    }

    @Override @Transactional public void deleteEpisode(int id,int number,int episodeId) {
        int shared=canonical(id);
        // Never reuse a local drama ID across sites. Any busy site aborts the entire transaction.
        for(String schema:SharedCatalogContext.databases().values()) {
            String prefix="`"+schema+"`.";
            int local=jdbc.queryForObject("SELECT id FROM "+prefix+"nova_catalog_local WHERE shared_id=? FOR UPDATE",Integer.class,shared);
            if(!jdbc.queryForList("SELECT id FROM "+prefix+"nova_transcode_job WHERE drama_id=? AND episode_number=? "+
                    "AND status IN ('UPLOADING','QUEUED','PROCESSING','DELETING','DELETE_FAILED') LIMIT 1 FOR UPDATE",local,number).isEmpty())
                throw new ResponseStatusException(HttpStatus.CONFLICT,"共享站点仍有上传、转码或删除任务，请先处理");
            int archived=jdbc.update("INSERT INTO "+prefix+"nova_episode_progress_archive(episode_id,subject,drama_id,episode_number,seconds,updated_at) "+
                "SELECT ?,subject,drama_id,episode_number,seconds,updated_at FROM "+prefix+"nova_progress WHERE drama_id=? AND episode_number=? FOR UPDATE",episodeId,local,number);
            int removed=jdbc.update("DELETE FROM "+prefix+"nova_progress WHERE drama_id=? AND episode_number=?",local,number);
            if(archived!=removed)throw new ResponseStatusException(HttpStatus.CONFLICT,"观看进度正在变化，请稍后再试");
        }
        if(jdbc.update("DELETE FROM "+t("episode")+" WHERE drama_id=? AND number=? AND id=?",shared,number,episodeId)!=1)
            throw new ResponseStatusException(HttpStatus.CONFLICT,"剧集已变更，请刷新后重试");
    }
    @Override @Transactional public void published(int id,boolean enabled){canonical(id);jdbc.update("UPDATE nova_catalog_local SET published=? WHERE id=?",enabled,id);}
    @Override public boolean published(int id){return jdbc.queryForObject("SELECT COUNT(*) FROM nova_catalog_local WHERE id=? AND published=TRUE",Integer.class,id)>0;}
    @Override public Map<Integer,Boolean> publication(){Map<Integer,Boolean> out=new HashMap<>();for(Map<String,Object> r:jdbc.queryForList("SELECT id,published FROM nova_catalog_local"))out.put(((Number)r.get("id")).intValue(),Boolean.TRUE.equals(r.get("published"))||"1".equals(r.get("published").toString()));return out;}
    @Override public Map<Integer,long[]> counts(List<Integer> ids){
        Map<Integer,long[]> out=new HashMap<>();ids.forEach(i->out.put(i,new long[2]));if(ids.isEmpty())return out;
        String marks=ids.stream().map(i->"?").collect(Collectors.joining(","));
        for(String schema:SharedCatalogContext.databases().values())for(int slot=0;slot<2;slot++){
            String table=slot==0?"nova_like":"nova_favorite";
            String sql="SELECT here.id,COUNT(*) AS total FROM nova_catalog_local here JOIN `"+schema+"`.nova_catalog_local there ON there.shared_id=here.shared_id JOIN `"+schema+"`.`"+table+"` r ON r.drama_id=there.id WHERE here.id IN ("+marks+") GROUP BY here.id";
            for(Map<String,Object> r:jdbc.queryForList(sql,ids.toArray()))out.get(((Number)r.get("id")).intValue())[slot]+=((Number)r.get("total")).longValue();
        }
        return out;
    }
    @Override public String actor(String subject,boolean write){
        if(subject==null)return null;
        String key;
        try{StringBuilder b=new StringBuilder();for(byte v:MessageDigest.getInstance("SHA-256").digest((SiteWorkspaceContext.current()+"\n"+subject).getBytes(StandardCharsets.UTF_8)))b.append(String.format("%02x",v&255));key=b.toString();}catch(Exception e){throw new IllegalStateException(e);}
        if(write){
            Map<String,Object> user=jdbc.queryForMap("SELECT display_name FROM nova_user WHERE subject=?",subject);
            jdbc.update("INSERT INTO "+t("actor")+"(subject,display_name,origin_site,source_subject) VALUES (?,?,?,?) ON DUPLICATE KEY UPDATE display_name=VALUES(display_name)",key,user.get("display_name"),SiteWorkspaceContext.current(),subject);
        }
        return key;
    }
    @Override @Transactional public void deleteActor(String subject){String actor=actor(subject,false);jdbc.update("DELETE FROM "+t("comment_like")+" WHERE subject=?",actor);jdbc.update("DELETE FROM "+t("comment")+" WHERE subject=?",actor);jdbc.update("DELETE FROM "+t("actor")+" WHERE subject=?",actor);}
}
