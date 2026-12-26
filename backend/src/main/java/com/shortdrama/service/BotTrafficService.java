package com.shortdrama.service;

import com.shortdrama.utils.MetaBotTraffic;
import java.util.Map;
import javax.servlet.http.HttpServletRequest;

/** Meta 机器人判定记录：403 拦截与真爬虫放行（排除统计）两类。写入为内存队列 + 批量落库，不阻塞请求。 */
public interface BotTrafficService {
    /** 非阻塞入队；队列满时丢弃并计数，任何异常都不会抛给请求线程。 */
    void record(MetaBotTraffic.Kind kind, HttpServletRequest request, int status);

    /** 批量写入队列中的记录，返回写入条数。 */
    int flush();

    /** 删除超过保留期的记录，返回删除条数。 */
    int purge();

    Map<String, Object> summary(Map<String, String> filters);

    /** One requested ranking, bounded by the already displayed overview. */
    Map<String, Object> ranking(Map<String, String> filters);

    Map<String, Object> search(Map<String, String> filters);

    /** Authenticated, session-scoped pagination. Non-HTTP callers retain the live search contract. */
    default Map<String,Object> search(Map<String,String> values, String session) {
        return search(values);
    }
}
