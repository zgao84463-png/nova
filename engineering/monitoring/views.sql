-- MySQL 8.0. Run in each selected application schema as a bounded view owner.
-- Only these aggregate views receive SELECT grants. No identifiers are projected.
CREATE SQL SECURITY DEFINER VIEW studio_obs_window_v1 AS
SELECT UTC_TIMESTAMP() AS observed_at,
       COALESCE(SUM(reqs), 0) AS requests,
       COALESCE(SUM(http4), 0) AS http4xx,
       COALESCE(SUM(http5), 0) AS http5xx,
       COALESCE(SUM(slow_count), 0) AS slow_requests,
       COALESCE(ROUND(100.0 * SUM(http5) / NULLIF(SUM(reqs),0), 2), 0) AS fail_pct,
       COALESCE(ROUND(100.0 * SUM(slow_count) / NULLIF(SUM(reqs),0), 2), 0) AS slow_pct,
       COALESCE(SUM(is_error AND NOT is_abort), 0) AS error_traces,
       COALESCE(SUM(is_abort), 0) AS client_aborts
FROM (
    SELECT COALESCE(NULLIF(trace_id,''), id) AS event_key,
           SUM(category='ACCESS') AS reqs,
           SUM(category='ACCESS' AND status BETWEEN 400 AND 499) AS http4,
           SUM(category='ACCESS' AND status BETWEEN 500 AND 599) AS http5,
           SUM(category='ACCESS' AND duration_ms>=1000) AS slow_count,
           MAX(level='ERROR') AS is_error,
           MAX(SUBSTRING_INDEX(exception_class,'.',-1)='ClientAbortException') AS is_abort
    FROM nova_system_log
    WHERE created_at >= UTC_TIMESTAMP(3) - INTERVAL 5 MINUTE AND created_at < UTC_TIMESTAMP(3)
    GROUP BY COALESCE(NULLIF(trace_id,''), id)
) AS recent;

CREATE SQL SECURITY DEFINER VIEW studio_obs_traffic_v1 AS
SELECT TIMESTAMPDIFF(MINUTE,'1970-01-01',created_at) * 60 AS epoch_s,
       COUNT(*) AS requests,
       SUM(status BETWEEN 400 AND 499) AS http4xx,
       SUM(status BETWEEN 500 AND 599) AS http5xx,
       SUM(duration_ms>=1000) AS slow_requests,
       ROUND(AVG(duration_ms)) AS avg_ms,
       MAX(duration_ms) AS max_ms
FROM nova_system_log
WHERE created_at >= UTC_TIMESTAMP(3) - INTERVAL 61 MINUTE AND created_at < UTC_TIMESTAMP(3)
  AND category='ACCESS'
GROUP BY epoch_s;

CREATE SQL SECURITY DEFINER VIEW studio_obs_bots_v1 AS
SELECT TIMESTAMPDIFF(MINUTE,'1970-01-01',created_at) * 60 AS epoch_s,
       SUM(action='BLOCKED') AS blocked,
       SUM(action='ALLOWED') AS allowed
FROM nova_bot_traffic
WHERE created_at >= UTC_TIMESTAMP(3) - INTERVAL 61 MINUTE AND created_at < UTC_TIMESTAMP(3)
GROUP BY epoch_s;
