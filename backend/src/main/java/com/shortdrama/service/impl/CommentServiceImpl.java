package com.shortdrama.service.impl;

import com.shortdrama.utils.AdminTime;
import com.shortdrama.service.CommentService;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.context.annotation.DependsOn;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.web.server.ResponseStatusException;

@Service("commentService")
@DependsOn("commentThreadSchemaInitializer")
public class CommentServiceImpl implements CommentService {
    private final JdbcTemplate jdbc;
    private final JdbcTemplate localUsers;
    @org.springframework.beans.factory.annotation.Autowired private com.shortdrama.service.SharedCatalogService sharedCatalog;
    private static final List<String> STATUSES = Arrays.asList("PENDING", "APPROVED", "REJECTED", "HIDDEN");
    private static final String TOPIC_SUBJECT="system:nova:ai-discussion", LEGACY_TOPIC_PREFIX="[AI-generated discussion] ";
    private static final String[] TOPIC_NAMES={"Emma","James","Olivia","Noah","Liam","Ava","Sophia","William","Mia","Benjamin","Charlotte","Lucas","Amelia","Henry","Evelyn","Alexander","Abigail","Daniel","Isabella","Michael","Emily","Ethan","Ella","Jacob"};
    public CommentServiceImpl(JdbcTemplate jdbc) { this.localUsers=jdbc;this.jdbc = new com.shortdrama.utils.SharedCommentJdbc(jdbc); }

    @Override
    @Transactional(readOnly = true)
    public Map<String,Object> published(int dramaId, int page, int size) {
        return visible(dramaId, page, size, null);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String,Object> visible(int dramaId, int page, int size, String viewerSubject) {
        if(com.shortdrama.config.SharedCatalogContext.enabled()){dramaId=sharedCatalog.canonical(dramaId);viewerSubject=sharedCatalog.actor(viewerSubject,false);}
        requireDrama(dramaId);
        checkPage(page, size);
        // viewerSubject 只能由控制器从认证会话提供；计数和分页使用相同的可见条件。
        List<Object> args = new ArrayList<>(); args.add(dramaId);
        String where = " FROM nova_comment c JOIN nova_user u ON u.subject=c.subject WHERE c.drama_id=? AND c.parent_id IS NULL AND (c.status='APPROVED'";
        if (viewerSubject != null) { where += " OR c.subject=?"; args.add(viewerSubject); }
        where += ")";
        long total = jdbc.queryForObject("SELECT COUNT(*)" + where, Long.class, args.toArray());
        page = lastPage(page, size, total);
        args.add(size); args.add((page - 1) * size);
        List<Map<String,Object>> items = jdbc.queryForList(commentSelect() + where +
            " ORDER BY c.created_at DESC,c.id DESC LIMIT ? OFFSET ?", args.toArray());
        for (Map<String,Object> item : items) present(item, viewerSubject, false);
        enrich(items, viewerSubject);
        Map<String,Object> result = page(items, total, page, size);
        result.put("commentTotal", visibleCount(dramaId, viewerSubject));
        return result;
    }

    private static String commentSelect() {
        return "SELECT c.id,c.content,c.parent_id AS parentId,c.reply_to_id AS replyToId,c.episode_number AS episode,c.created_at AS createdAt,u.display_name AS author,c.subject AS ownerSubject,c.status";
    }

    private static Map<String,Object> present(Map<String,Object> item, String viewerSubject, boolean includeStatus) {
        Object owner = item.remove("ownerSubject");
        boolean own = viewerSubject != null && viewerSubject.equals(owner);
        String status = Objects.toString(item.get("status"), "");
        if (!includeStatus) item.remove("status");
        item.put("author", author(item.get("author"),owner,item.get("id")));
        if(TOPIC_SUBJECT.equals(owner)){
            item.put("source","OFFICIAL_TOPIC");
            item.put("content",topicBody(item.get("content")));
        }
        item.put("own", own);
        item.put("visibility", "APPROVED".equals(status) ? "PUBLIC" : "SELF");
        return item;
    }

    private static String author(Object value,Object subject,Object id) {
        if(TOPIC_SUBJECT.equals(subject))return TOPIC_NAMES[(Objects.toString(id,"").hashCode()&Integer.MAX_VALUE)%TOPIC_NAMES.length];
        String name=Objects.toString(value,"").trim();
        return name.isEmpty()||name.contains("@")?"Viewer":name;
    }
    private static String topicBody(Object value) {
        String text=Objects.toString(value,"");
        return text.startsWith(LEGACY_TOPIC_PREFIX)?text.substring(LEGACY_TOPIC_PREFIX.length()):text;
    }

    private Map<String,Object> submitted(String id, String subject) {
        Map<String,Object> item=present(jdbc.queryForMap(commentSelect() + " FROM nova_comment c JOIN nova_user u ON u.subject=c.subject WHERE c.id=? AND c.subject=?", id, subject), subject, true);
        enrich(Collections.singletonList(item),subject);return item;
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Map<String,Object> submit(int dramaId, String subject, Integer episode, String content) {
        return submit(dramaId,subject,episode,content,null);
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Map<String,Object> submit(int dramaId, String subject, Integer episode, String content, String replyToId) {
        if(com.shortdrama.config.SharedCatalogContext.enabled()){requireActiveUser(subject);subject=sharedCatalog.actor(subject,true);dramaId=sharedCatalog.canonical(dramaId);}
        requireDrama(dramaId);
        String text = content == null ? "" : content.trim();
        if (text.isEmpty() || text.codePointCount(0, text.length()) > 1000 || text.codePoints().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t'))
            throw bad("Please enter a comment of 1–1000 characters.");
        if (episode != null && (episode < 1 || jdbc.queryForObject("SELECT COUNT(*) FROM nova_episode WHERE drama_id=? AND number=?", Integer.class, dramaId, episode) == 0))
            throw bad("Episode not found.");
        // 同账号串行检查重复和速率限制，防止并发请求绕过限制；删除用户也等待该行锁。
        if(!com.shortdrama.config.SharedCatalogContext.enabled())requireActiveUser(subject);
        String parentId=null;
        if(replyToId!=null){
            Map<String,Object> target=accessible(dramaId,replyToId,subject,true);
            parentId=Objects.toString(target.get("parent_id"),replyToId);
            // The parent and reply target must belong to this drama and be visible to this author.
            if(!parentId.equals(replyToId))accessible(dramaId,parentId,subject,true);
        }
        // 使用当前读：前面的剧集查询可能已建立 REPEATABLE READ 快照，不能据此漏掉等待用户锁期间提交的评论。
        List<Map<String,Object>> duplicates = jdbc.queryForList("SELECT id,status FROM nova_comment WHERE subject=? AND drama_id=? AND reply_to_id <=> ? AND status='PENDING' AND BINARY content=BINARY ? AND created_at>=DATE_SUB(NOW(),INTERVAL 10 MINUTE) ORDER BY created_at DESC LIMIT 1 FOR UPDATE", subject, dramaId, replyToId, text);
        if (!duplicates.isEmpty()) return submitted(duplicates.get(0).get("id").toString(), subject);
        if (jdbc.queryForList("SELECT id FROM nova_comment WHERE subject=? AND created_at>=DATE_SUB(NOW(),INTERVAL 10 MINUTE) LIMIT 10 FOR UPDATE", subject).size() >= 10)
            throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS, "Too many comments. Please try again later.");
        String id = UUID.randomUUID().toString().replace("-", "");
        jdbc.update("INSERT INTO nova_comment(id,drama_id,subject,episode_number,content,status,parent_id,reply_to_id) VALUES (?,?,?,?,?,'PENDING',?,?)", id, dramaId, subject, episode, text, parentId, replyToId);
        return submitted(id, subject);
    }

    private static String visibility(String alias){return "("+alias+".status='APPROVED' OR "+alias+".subject=?)";}
    private static boolean visibleTo(Map<String,Object> row,String subject){return "APPROVED".equals(row.get("status"))||subject!=null&&subject.equals(row.get("subject"));}
    private void requireActiveUser(String subject){
        List<Map<String,Object>> users=localUsers.queryForList("SELECT status FROM nova_user WHERE subject=? FOR UPDATE",subject);
        if(users.isEmpty()||!"ACTIVE".equals(users.get(0).get("status")))throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Account unavailable.");
    }
    private Map<String,Object> accessible(int dramaId,String id,String viewer,boolean lock){
        if(id==null||!id.matches("[a-f0-9]{32}"))throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Comment not found.");
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT id,drama_id,parent_id,status,subject FROM nova_comment WHERE id=? AND drama_id=?"+(lock?" FOR UPDATE":""),id,dramaId);
        if(rows.isEmpty()||!visibleTo(rows.get(0),viewer))throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Comment not found.");
        Map<String,Object> item=rows.get(0);
        if(item.get("parent_id")!=null){
            List<Map<String,Object>> roots=jdbc.queryForList("SELECT status,subject FROM nova_comment WHERE id=? AND drama_id=? AND parent_id IS NULL"+(lock?" FOR UPDATE":""),item.get("parent_id"),dramaId);
            if(roots.isEmpty()||!visibleTo(roots.get(0),viewer))throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Comment not found.");
        }
        return item;
    }
    private long visibleCount(int dramaId,String viewer){
        return jdbc.queryForObject("SELECT COUNT(*) FROM nova_comment c JOIN nova_user u ON u.subject=c.subject LEFT JOIN nova_comment root ON root.id=c.parent_id WHERE c.drama_id=? AND "+visibility("c")+" AND (c.parent_id IS NULL OR "+visibility("root")+")",Long.class,dramaId,viewer,viewer);
    }
    /** Batch counts and current-user reactions; never load private reply bodies into a root response. */
    private void enrich(List<Map<String,Object>> items,String viewer){
        if(items.isEmpty())return;
        Map<String,Map<String,Object>> byId=new HashMap<>();List<Object> ids=new ArrayList<>();
        for(Map<String,Object> item:items){byId.put(item.get("id").toString(),item);ids.add(item.get("id"));item.put("likeCount",0L);item.put("liked",false);item.put("replyCount",0L);}
        String marks=String.join(",",Collections.nCopies(ids.size(),"?"));
        for(Map<String,Object> row:jdbc.queryForList("SELECT comment_id,COUNT(*) AS n FROM nova_comment_like WHERE comment_id IN ("+marks+") GROUP BY comment_id",ids.toArray()))byId.get(row.get("comment_id").toString()).put("likeCount",row.get("n"));
        List<Object> args=new ArrayList<>(ids);args.add(viewer);
        for(Map<String,Object> row:jdbc.queryForList("SELECT comment_id FROM nova_comment_like WHERE comment_id IN ("+marks+") AND subject=?",args.toArray()))byId.get(row.get("comment_id").toString()).put("liked",true);
        for(Map<String,Object> row:jdbc.queryForList("SELECT parent_id,COUNT(*) AS n FROM nova_comment WHERE parent_id IN ("+marks+") AND "+visibility("nova_comment")+" GROUP BY parent_id",args.toArray()))byId.get(row.get("parent_id").toString()).put("replyCount",row.get("n"));
        List<Object> targets=new ArrayList<>();for(Map<String,Object> item:items)if(item.get("replyToId")!=null)targets.add(item.get("replyToId"));
        if(!targets.isEmpty()){
            String targetMarks=String.join(",",Collections.nCopies(targets.size(),"?"));targets.add(viewer);
            Map<String,String> names=new HashMap<>();Set<String> official=new HashSet<>();
            for(Map<String,Object> row:jdbc.queryForList("SELECT c.id,c.subject,u.display_name FROM nova_comment c JOIN nova_user u ON u.subject=c.subject WHERE c.id IN ("+targetMarks+") AND "+visibility("c"),targets.toArray())){
                String target=row.get("id").toString();names.put(target,author(row.get("display_name"),row.get("subject"),target));
                if(TOPIC_SUBJECT.equals(row.get("subject")))official.add(target);
            }
            for(Map<String,Object> item:items)if(item.get("replyToId")!=null){String target=item.get("replyToId").toString(),name=names.get(target);if(name==null)item.remove("replyToId");else{item.put("replyToAuthor",name);if(official.contains(target))item.put("replyToSource","OFFICIAL_TOPIC");}}
        }
    }
    @Override
    @Transactional(readOnly=true)
    public Map<String,Object> replies(int dramaId,String parentId,int page,int size,String viewer){
        if(com.shortdrama.config.SharedCatalogContext.enabled()){dramaId=sharedCatalog.canonical(dramaId);viewer=sharedCatalog.actor(viewer,false);}
        checkPage(page,size);Map<String,Object> root=accessible(dramaId,parentId,viewer,false);
        if(root.get("parent_id")!=null)throw bad("Replies must be queried under the original comment.");
        String where=" FROM nova_comment c JOIN nova_user u ON u.subject=c.subject WHERE c.parent_id=? AND c.drama_id=? AND "+visibility("c");
        long total=jdbc.queryForObject("SELECT COUNT(*)"+where,Long.class,parentId,dramaId,viewer);page=lastPage(page,size,total);
        List<Map<String,Object>> items=jdbc.queryForList(commentSelect()+where+" ORDER BY c.created_at DESC,c.id DESC LIMIT ? OFFSET ?",parentId,dramaId,viewer,size,(page-1)*size);
        for(Map<String,Object> item:items)present(item,viewer,false);enrich(items,viewer);
        Map<String,Object> result=page(items,total,page,size);result.put("commentTotal",visibleCount(dramaId,viewer));return result;
    }
    @Override
    @Transactional(isolation=Isolation.READ_COMMITTED)
    public Map<String,Object> like(int dramaId,String id,String subject,boolean liked){
        requireActiveUser(subject);if(com.shortdrama.config.SharedCatalogContext.enabled()){subject=sharedCatalog.actor(subject,true);dramaId=sharedCatalog.canonical(dramaId);}accessible(dramaId,id,subject,true);
        if(liked)jdbc.update("INSERT INTO nova_comment_like(comment_id,subject) VALUES (?,?) ON DUPLICATE KEY UPDATE subject=subject",id,subject);
        else jdbc.update("DELETE FROM nova_comment_like WHERE comment_id=? AND subject=?",id,subject);
        Map<String,Object> result=new LinkedHashMap<>();result.put("id",id);result.put("liked",liked);result.put("likeCount",jdbc.queryForObject("SELECT COUNT(*) FROM nova_comment_like WHERE comment_id=?",Long.class,id));return result;
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String,Object> search(Map<String,String> filters) {
        int page = integer(filters.get("page"), 1), size = integer(filters.get("size"), 20);
        checkPage(page, size);
        StringBuilder where = new StringBuilder(" FROM nova_comment c JOIN nova_drama d ON d.id=c.drama_id JOIN nova_user u ON u.subject=c.subject LEFT JOIN nova_comment root_comment ON root_comment.id=c.parent_id LEFT JOIN nova_comment target ON target.id=c.reply_to_id LEFT JOIN nova_user target_user ON target_user.subject=target.subject WHERE 1=1");
        List<Object> args = new ArrayList<>();
        String status = value(filters, "status"), drama = value(filters, "dramaId"), q = value(filters, "q");
        String type=value(filters,"type");
        if(!type.isEmpty()&&!Arrays.asList("ROOT","REPLY").contains(type))throw bad("评论类型无效");
        if(!type.isEmpty())where.append("ROOT".equals(type)?" AND c.parent_id IS NULL":" AND c.parent_id IS NOT NULL");
        if (!status.isEmpty()) { checkStatus(status); where.append(" AND c.status=?"); args.add(status); }
        if (!drama.isEmpty()) { int id = integer(drama, 0); if(com.shortdrama.config.SharedCatalogContext.enabled())id=sharedCatalog.canonical(id); if (id <= 0) throw bad("短剧编号无效"); where.append(" AND c.drama_id=?"); args.add(id); }
        if (q.length() > 255) throw bad("搜索关键词不能超过255字");
        if (!q.isEmpty()) {
            where.append(" AND (LOCATE(?,c.content)>0 OR LOCATE(?,u.display_name)>0 OR LOCATE(?,u.email)>0 OR LOCATE(?,c.id)>0)");
            for (int n = 0; n < 4; n++) args.add(q);
        }
        String from = value(filters, "from"), to = value(filters, "to");
        LocalDate start = date(from), end = date(to);
        if (start != null && end != null && end.isBefore(start)) throw bad("结束日期不能早于开始日期");
        if (start != null) { where.append(" AND UNIX_TIMESTAMP(c.created_at)>=?"); args.add(AdminTime.epochStart(start)); }
        if (end != null) { where.append(" AND UNIX_TIMESTAMP(c.created_at)<?"); args.add(AdminTime.epochStart(end.plusDays(1))); }
        long total = jdbc.queryForObject("SELECT COUNT(*)" + where, Long.class, args.toArray());
        page = lastPage(page, size, total);
        List<Object> listArgs = new ArrayList<>(args); listArgs.add(size); listArgs.add((page - 1) * size);
        List<Map<String,Object>> items = jdbc.queryForList("SELECT c.id,c.parent_id AS parentId,c.reply_to_id AS replyToId,root_comment.status AS parentStatus,root_comment.content AS parentContent,target.content AS replyToContent,target_user.display_name AS replyToAuthor,(SELECT COUNT(*) FROM nova_comment_like l WHERE l.comment_id=c.id) AS likeCount,c.drama_id AS dramaId,d.title AS dramaTitle,c.subject,u.display_name AS author,u.email,c.episode_number AS episode,c.content,c.status,c.created_at AS createdAt,c.reviewed_at AS reviewedAt,c.reviewed_by AS reviewedBy,c.review_reason AS reviewReason" + where + " ORDER BY c.created_at DESC,c.id DESC LIMIT ? OFFSET ?", listArgs.toArray());
        for(Map<String,Object> item:items)if(TOPIC_SUBJECT.equals(item.get("subject"))){
            item.put("author",author(item.get("author"),item.get("subject"),item.get("id")));item.put("source","OFFICIAL_TOPIC");item.put("content",topicBody(item.get("content")));
        }
        if(com.shortdrama.config.SharedCatalogContext.enabled())for(Map<String,Object> item:items)item.put("dramaId",sharedCatalog.local(((Number)item.get("dramaId")).intValue()));
        return page(items, total, page, size);
    }

    @Override
    @Transactional
    public Map<String,Object> review(String id, String expectedStatus, String status, String reason, String reviewer) {
        checkStatus(status); checkStatus(expectedStatus);
        if ("PENDING".equals(status)) throw bad("已审核的评论不能改为待审核");
        String note = reason == null ? "" : reason.trim();
        if (note.length() > 500) throw bad("审核备注不能超过500字");
        List<Map<String,Object>> rows = jdbc.queryForList("SELECT status,parent_id FROM nova_comment WHERE id=? FOR UPDATE", id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "评论不存在");
        String previous = rows.get(0).get("status").toString();
        if (!previous.equals(expectedStatus)) throw new ResponseStatusException(HttpStatus.CONFLICT, "评论状态已更新，请刷新后重试");
        if (!previous.equals(status)) {
            jdbc.update("UPDATE nova_comment SET status=?,review_reason=?,reviewed_by=?,reviewed_at=CURRENT_TIMESTAMP WHERE id=?", status, note, reviewer, id);
            jdbc.update("INSERT INTO nova_comment_review(comment_id,from_status,to_status,reason,reviewer) VALUES (?,?,?,?,?)", id, previous, status, note, reviewer);
        }
        Object parent=rows.get(0).get("parent_id");
        List<String> parentStates=parent==null ? Collections.emptyList() :
            jdbc.queryForList("SELECT status FROM nova_comment WHERE id=? FOR UPDATE",String.class,parent);
        String parentStatus=parentStates.isEmpty()?null:parentStates.get(0);
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("id",id);result.put("status",status);result.put("parentStatus",parentStatus);
        result.put("publiclyVisible","APPROVED".equals(status) && (parent==null || "APPROVED".equals(parentStatus)));
        return result;
    }

    private void requireDrama(int id) { if (jdbc.queryForObject("SELECT COUNT(*) FROM nova_drama WHERE id=?", Integer.class, id) == 0) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Drama not found."); }
    private void checkStatus(String status) { if (!STATUSES.contains(status)) throw bad("评论状态无效"); }
    private static void checkPage(int page, int size) { if (page < 1 || page > 1000000 || size < 1 || size > 100) throw bad("分页参数无效"); }
    private static int lastPage(int page, int size, long total) { return (int)Math.min(page, Math.max(1, (total + size - 1) / size)); }
    private static int integer(String value, int fallback) { try { return value == null || value.isEmpty() ? fallback : Integer.parseInt(value); } catch (NumberFormatException e) { throw bad("数字参数无效"); } }
    private static String value(Map<String,String> filters, String key) { return Objects.toString(filters.get(key), "").trim(); }
    private static LocalDate date(String value) { try { LocalDate date = value.isEmpty() ? null : LocalDate.parse(value); if (date != null && (date.getYear() < 1970 || date.getYear() > 2100)) throw bad("日期无效"); return date; } catch (DateTimeParseException e) { throw bad("日期无效"); } }
    private static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST, message); }
    private static Map<String,Object> page(List<Map<String,Object>> items, long total, int page, int size) { Map<String,Object> result = new LinkedHashMap<>(); result.put("items", items); result.put("total", total); result.put("page", page); result.put("size", size); return result; }
}
