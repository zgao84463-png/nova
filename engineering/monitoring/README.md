# 双站私有监控

使用 Grafana OSS 官方文件配置、MySQL 数据源和 Infinity 后端查询。采用原生告警引擎，业务应用不依赖监控服务。配置面向全新的独立实例，禁止把通知策略直接覆盖到已有共享 Grafana。

系统升级后若只有一个站点的公网健康检查失败，按[双站入口与升级验收](edge-recovery.md)逐段检查回源、证书和站点路由。

## 版本及来源

- [Grafana OSS 13.4.1](https://github.com/grafana/grafana/releases/tag/v13.4.1)，AGPL-3.0。使用 [官方 MySQL 数据源](https://github.com/grafana/grafana-mysql-datasource)，无需单独开发采集服务。
- [Infinity 4.1.9](https://github.com/grafana/grafana-infinity-datasource/releases/tag/v4.1.9)，Apache-2.0。使用签名发行包及后端 jq 解析器。只允许两个预设的 HTTPS 健康地址前缀，不附带管理员凭据。
- [Grafana Labs 官方告警配置示例](https://github.com/grafana/provisioning-alerting-examples)，Apache-2.0。本目录的告警文件依据其文件配置示例适配，替换了数据源、表达式、门槛和标签。许可文本见 LICENSE-example.txt，适用于该示例。
- [文件配置说明](https://grafana.com/docs/grafana/latest/administration/provisioning/)与 [MySQL 告警说明](https://grafana.com/docs/grafana/latest/datasources/mysql/alerting/)。

## 私有部署

1. 从官方渠道下载匹配平台的两个发行包，核对 SHA-256 和签名。在独立目录部署，使用专用无登录权限的系统用户。不要修改系统 glibc、业务应用、反向代理或防火墙。服务模板仅绑定 127.0.0.1:19300；若限额指令与宿主 systemd 不匹配，先验证和调整，再启用。
2. 在每个目标业务库独立执行 views.sql，使用已有的受限视图所有者。使用全新、仅限回环登录的独立只读账号，每站只授予本库中 studio_obs_window_v1、studio_obs_traffic_v1 和 studio_obs_bots_v1 三个视图的 SELECT，不授予原始表或整个库的权限。检查匿名访问、跨站访问、明细读取和写入均被拒绝。
3. 将 grafana.ini、dashboards 和 provisioning 放入独立的 config 目录。为服务模板指定的私有环境文件配置 STUDIO_SQL（回环 IP 与数据库端口）、NOVA_MON_DB、NOVA_MON_USER、NOVA_MON_PASSWORD 及 GLOWS 对应三项；生成独立的 GF_SECURITY_ADMIN_USER、GF_SECURITY_ADMIN_PASSWORD、GF_SECURITY_SECRET_KEY。环境文件只允许 root 读取，不得将实际值放进源码、命令行、日志或交接。创建 state、state/log 并只给服务用户写权限。不要让服务用户修改配置或插件。
4. 用独立服务启动，先检查健康接口、监听地址、只读权限、插件签名、数据源和仪表盘，再验证告警评估。仪表盘 UID 为 studio-ops。只通过已有的受信任隧道登录。初始管理员凭据由部署方在主机上安全交付，登录后应自行轮换。绝不启用匿名访问、公共快照或对外管理端口。
5. 停用时先停止并禁用独立监控服务，保留其私有状态和回退记录。确认没有依赖后，再由管理员单独处理本次专用视图和账号。不要删除任何原始表、应用配置或既有账户。

## 指标和检查

- 每分钟评估两站各 4 条规则，固定 UTC−7 显示。依次检查健康接口、HTTP 5xx、慢请求和去重应用错误。HTTP 5xx 基于 ACCESS 实际请求，异常以追踪编号去重，空编号按事件处理。客户端断开单列，机器人拦截不计入 HTTP 5xx。
- 5 分钟统计窗口固定，趋势限制最近一小时，未发生的时间段留空。低流量时 0 个请求不能证明站点在线。健康探测从同一主机发起，无法独立发现整台主机失联，异地探测是后续单独的部署选项。
- 规则处于评估状态。本实例使用空接收器、全时段静默并关闭 SMTP；没有外部推送。阈值为初始运营建议，不是服务保证。启用通知需要另行确认收件方和策略。
- 用专用的合成数据验证。日志中放入同号错误、无编号错误、重复客户端中断、普通访问和窗口外样本。在一站模拟故障，确认四个告警进入 pending、firing，另一站不误报；恢复后应全部 inactive，健康状态为 ok。不要向生产写测试数据。
- 在该目录运行 python check.py 验证本地静态配置。需要 PyYAML，不需要真实凭据或数据库。
