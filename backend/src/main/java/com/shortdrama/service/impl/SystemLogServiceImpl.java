package com.shortdrama.service.impl;
import com.shortdrama.utils.AdminTime;
import com.shortdrama.config.SiteWorkspaceContext;
import com.shortdrama.utils.TrafficValues;

import com.shortdrama.service.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import javax.annotation.*;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

/** 结构化日志持久化与分页搜索；异步入库失败时落盘，业务异常不会被日志故障覆盖。 */
@Service("systemLogService")
@DependsOn("databaseSchemaInitializer")
public class SystemLogServiceImpl implements SystemLogService {
    private final JdbcTemplate jdbc;
    private final SystemQueryPages pages = new SystemQueryPages();
    private final ObjectMapper json;
    private final boolean enabled;
    private final Path root;
    private volatile boolean active;
    private final ThreadPoolExecutor writer=new ThreadPoolExecutor(1,1,0,TimeUnit.SECONDS,new ArrayBlockingQueue<>(2048),r->{Thread t=new Thread(r,"system-log-writer");t.setDaemon(true);return t;});
    
    public SystemLogServiceImpl(JdbcTemplate jdbc,ObjectMapper json,@Value("${app.logs.enabled:true}") boolean enabled,@Value("${app.logs.root:./storage/logs}") String root){this.jdbc=jdbc;this.json=json;this.enabled=enabled;this.root=Paths.get(root).toAbsolutePath().normalize();}
    @Override
    @PostConstruct public void schema(){
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_system_log (id CHAR(32) PRIMARY KEY,created_at DATETIME(3) NOT NULL,level VARCHAR(10) NOT NULL,category VARCHAR(30) NOT NULL,module VARCHAR(200) NOT NULL,trace_id VARCHAR(32) NOT NULL,method VARCHAR(10) NOT NULL,path VARCHAR(255) NOT NULL,status INT NOT NULL,duration_ms BIGINT NOT NULL,actor VARCHAR(20) NOT NULL,message VARCHAR(2000) NOT NULL,exception_class VARCHAR(200) NOT NULL,reason VARCHAR(2000) NOT NULL,stack MEDIUMTEXT NOT NULL,INDEX(created_at,level),INDEX(trace_id),INDEX(category,created_at),INDEX ix_log_time_id(created_at,id),INDEX ix_log_path_time_id_level(path,created_at,id,level)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_log_archive (id CHAR(32) PRIMARY KEY,log_day DATE NOT NULL,record_count INT NOT NULL,bytes BIGINT NOT NULL,sha256 CHAR(64) NOT NULL,r2_key VARCHAR(255) NOT NULL,created_at DATETIME(3) NOT NULL,INDEX(log_day)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
    }
    @Override
    public void activate(){active=enabled;if(active)try{Files.createDirectories(root);try{Files.setPosixFilePermissions(root,java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"));}catch(UnsupportedOperationException ignored){/* Windows 权限由宿主目录管理。 */}}catch(IOException e){System.err.println("日志备用目录初始化失败，数据库日志仍可写入："+LogSanitizer.reason(e));}}
    @Override
    public boolean isActive(){return active;}
    @Override
    public Path root(){return SiteWorkspaceContext.directory(root);}
    /** 捕获已脱敏的上下文快照，禁止记录请求体、Cookie、请求头和 URL 查询字符串。 */
    @Override
    public void record(String level,String category,String module,String message,Throwable error,int status,long duration) {
        record(level,category,module,message,error,status,duration,null);
    }
    @Override
    public void record(String level,String category,String module,String message,Throwable error,int status,long duration,String externalStack) {
        if(!active||Boolean.TRUE.equals(MUTED.get()))return;
        Map<String,Object> row=new LinkedHashMap<>();row.put("id",TrafficValues.uuid());row.put("created_at",TrafficValues.now().toString());row.put("level",level);row.put("category",category);row.put("module",LogSanitizer.clean(module,190));
        row.put("trace_id",Objects.toString(MDC.get("traceId"),""));row.put("method",Objects.toString(MDC.get("method"),""));row.put("path",LogSanitizer.clean(MDC.get("path"),240));row.put("actor",Objects.toString(MDC.get("actor"),"SYSTEM"));row.put("status",status);row.put("duration_ms",duration);row.put("message",LogSanitizer.clean(message,1900));
        row.put("exception_class",error==null?"":error.getClass().getName());row.put("reason",LogSanitizer.reason(error));StringWriter stack=new StringWriter();if(error!=null)error.printStackTrace(new PrintWriter(stack));row.put("stack",LogSanitizer.clean(externalStack==null?stack.toString():externalStack,16000));
        try {writer.execute(new WriteTask(row));}catch(RejectedExecutionException e){spool(row);}
    }
    private class WriteTask implements Runnable {final Map<String,Object> row;final Runnable scoped;WriteTask(Map<String,Object> row){this.row=row;this.scoped=SiteWorkspaceContext.capture(()->writeSafely(row));}public void run(){scoped.run();}void spoolScoped(){try(SiteWorkspaceContext.Scope ignored=SiteWorkspaceContext.use(site)){spool(row);}}final String site=SiteWorkspaceContext.current();}
    private void writeSafely(Map<String,Object> row){MUTED.set(true);try{persist(row);}catch(Exception e){spool(row);}finally{MUTED.remove();}}
    /** 参数化写入；补录同一个落盘日志时以 UUID 去重。 */
    @Override
    public void persist(Map<String,Object> row){
        insertLogs(Collections.singletonList(row));
    }
    private static final String[] FIELDS={"id","created_at","level","category","module","trace_id","method","path","status","duration_ms","actor","message","exception_class","reason","stack"};
    private void insertLogs(List<Map<String,Object>> rows){
        String values="("+String.join(",",Collections.nCopies(FIELDS.length,"?"))+")";
        List<Object> args=new ArrayList<>();
        for(Map<String,Object> row:rows)for(String k:FIELDS)
            args.add("created_at".equals(k)?LocalDateTime.parse(row.get(k).toString()):row.get(k));
        jdbc.update("INSERT INTO nova_system_log("+String.join(",",FIELDS)+") VALUES "+
            String.join(",",Collections.nCopies(rows.size(),values))+" ON DUPLICATE KEY UPDATE id=id",args.toArray());
    }
    private void spool(Map<String,Object> row){try{Files.createDirectories(root().resolve("spool"));Files.write(root().resolve("spool").resolve(row.get("id")+".json"),json.writeValueAsBytes(row),StandardOpenOption.CREATE_NEW);}catch(Exception e){System.err.println("日志入库及备用落盘均失败；请检查数据库和日志目录权限。trace="+row.get("trace_id"));}}
    /** 数据库恢复后补录本地备用日志；仅成功入库的文件会清理。 */
    @Override
    public void recoverSpool() throws IOException {
        Path dir=root().resolve("spool");
        if(!Files.isDirectory(dir))return;
        List<Path> files=new ArrayList<>();
        List<Map<String,Object>> rows=new ArrayList<>();
        try(DirectoryStream<Path> stream=Files.newDirectoryStream(dir,"*.json")){
            int count=0;
            for(Path file:stream){
                if(++count>4000||Thread.currentThread().isInterrupted())break;
                if(!Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))continue;
                try{
                    @SuppressWarnings("unchecked") Map<String,Object> row=json.readValue(Files.readAllBytes(file),Map.class);
                    if(!file.getFileName().toString().equals(row.get("id")+".json"))continue;
                    LocalDateTime.parse(String.valueOf(row.get("created_at")));
                    rows.add(row);files.add(file);
                } catch(IOException|DateTimeException ex){continue;}
                if(rows.size()==50)commitSpool(files,rows);
            }
            if(!rows.isEmpty())commitSpool(files,rows);
        }
    }
    private void commitSpool(List<Path> files,List<Map<String,Object>> rows) throws IOException {
        insertLogs(rows);
        for(Path file:files)Files.deleteIfExists(file);
        files.clear();rows.clear();
    }
    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String,Object> search(Map<String,String> values) {
        return search(values, null);
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String,Object> search(Map<String,String> values, String session) {
        TrafficAnalyticsService.Filter f = new TrafficAnalyticsService.Filter(values);
        StringBuilder where = new StringBuilder(" WHERE created_at>=? AND created_at<?");
        List<Object> args = new ArrayList<>(Arrays.asList(AdminTime.utcStart(f.from), AdminTime.utcStart(f.to.plusDays(1))));
        for (String field : Arrays.asList("category", "trace_id", "module", "path")) {
            if (!f.get(field).isEmpty()) {
                where.append(" AND ").append(field).append("=?");
                args.add(f.get(field));
            }
        }
        String http = f.get("http");
        if (!http.isEmpty()) {
            if (!http.matches("[2345]xx")) throw invalidFilter();
            int min = (http.charAt(0) - '0') * 100;
            where.append(" AND status>=? AND status<?");
            Collections.addAll(args, min, min + 100);
        }
        if (!f.get("min_ms").isEmpty()) {
            if (!f.get("min_ms").matches("[1-9][0-9]{0,7}")) throw invalidFilter();
            where.append(" AND duration_ms>=?");
            args.add(Integer.parseInt(f.get("min_ms")));
        }
        if (!f.get("q").isEmpty()) {
            String term = "%" + f.get("q").replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
            StringJoiner keywords = new StringJoiner(" OR ", " AND (", ")");
            for (String column : Arrays.asList("message","reason","exception_class","trace_id","module","path")) {
                keywords.add(column + " LIKE ? ESCAPE '!'");
                args.add(term);
            }
            where.append(keywords);
        }
        // Keep counts for peer levels so the filters remain meaningful when one is selected.
        String countWhere = where.toString();
        Object[] countParams = args.toArray();
        String level = f.get("level").toUpperCase(Locale.ROOT);
        if (!level.isEmpty()) {
            where.append(" AND level=?");
            args.add(level);
        }
        return pages.query(session, f.get("snapshot"), f.page, f.size, where.toString(), args,
                () -> counts(countWhere, countParams, level), this::pageRows);
    }

    private SystemQueryPages.Counts counts(String where, Object[] args, String level) {
        List<Map<String,Object>> groups = jdbc.queryForList(
                "SELECT level,COUNT(*) AS total FROM nova_system_log" + where + " GROUP BY level", args);
        Map<String,Long> facets = new LinkedHashMap<>();
        List<Map<String,Object>> selected = new ArrayList<>();
        long total = 0;
        for (Map<String,Object> group : groups) {
            String name = String.valueOf(group.get("level"));
            long n = ((Number)group.get("total")).longValue();
            facets.put(name, n);
            if (level.isEmpty() || level.equalsIgnoreCase(name)) {
                selected.add(group);
                total += n;
            }
        }
        Map<String,Object> metadata = new LinkedHashMap<>();
        metadata.put("levelCounts", facets);
        metadata.put("levels", selected);
        return new SystemQueryPages.Counts(total, metadata);
    }

    private List<Map<String,Object>> pageRows(String where, Object[] args) {
        // Sort the matching keys before reading the full rows on the requested page.
        String sql = "SELECT logs.id,logs.created_at,logs.level,logs.category,logs.module,logs.trace_id,"
                + "logs.method,logs.path,logs.status,logs.duration_ms,logs.actor,logs.message,logs.exception_class,logs.reason"
                + " FROM (SELECT id,created_at FROM nova_system_log" + where
                + " ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?) page_keys"
                + " JOIN nova_system_log logs ON logs.id=page_keys.id ORDER BY page_keys.created_at DESC,page_keys.id DESC";
        return jdbc.queryForList(sql, args);
    }

    private static org.springframework.web.server.ResponseStatusException invalidFilter() {
        return new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST, "状态码或耗时筛选条件无效");
    }

    @Override
    public Map<String,Object> detail(String id){List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM nova_system_log WHERE id=?",id);if(rows.isEmpty())throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.NOT_FOUND,"日志不存在或已归档，请查看 R2 归档列表");AdminTime.utcRows(rows,"created_at");return rows.get(0);}
    @Override
    public int queued(){return writer.getQueue().size();}
    @Override
    @PreDestroy public void close(){active=false;writer.shutdown();try{if(!writer.awaitTermination(10,TimeUnit.SECONDS))for(Runnable task:writer.shutdownNow())if(task instanceof WriteTask)((WriteTask)task).spoolScoped();}catch(InterruptedException e){Thread.currentThread().interrupt();for(Runnable task:writer.shutdownNow())if(task instanceof WriteTask)((WriteTask)task).spoolScoped();}}
}
