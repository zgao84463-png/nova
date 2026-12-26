# 双站离线迁移验收

这组测试只在断网的 Linux 演练机里运行。它检查恢复后的 MySQL、双站路由、管理会话和监控是否仍能共同工作。生产机、联网机器和存放真实凭据的环境都不适用。检查程序不会启动服务、导入备份、改 DNS 或切换流量。

## 采用的工具

- 使用 [Goss 0.4.10](https://github.com/goss-org/goss/releases/tag/v0.4.10) 的 [服务、端口、文件、HTTP 及命令检查](https://github.com/goss-org/goss/blob/v0.4.10/docs/gossfile.md)。依赖系统的 MySQL 客户端、Bash、Python 3 和标准 Linux 工具。Goss 必须放在受信任的系统路径中。
- 演练使用 [QEMU](https://github.com/qemu/qemu) 和 [cloud-init NoCloud](https://github.com/canonical/cloud-init/blob/main/doc/rtd/reference/datasources/nocloud.rst)，仅挂载临时写入层和只读安装介质。基础镜像及回退点在另一个磁盘层中保留。每次只运行一台无网卡虚拟机。
- MySQL 采用官方 [mysqldump](https://dev.mysql.com/doc/refman/8.0/en/mysqldump.html) 逻辑备份及 [CHECKSUM TABLE](https://dev.mysql.com/doc/refman/8.0/en/checksum-table.html) 全表比较。看板来自 [现有 Grafana 与 Infinity 配置](../monitoring/README.md)，不会创建新的监控服务。

## 测试环境约定

运行前应已从可信介质准备好以下测试夹具。仓库不保存磁盘镜像、服务配置中的真实值、会话文件或数据库副本。

| 资源 | 约定 |
| --- | --- |
| 系统 | Ubuntu 24.04 LTS，systemd，实例标识为 `isolated-lab-v1`，仅有 `lo` 接口。测试站点名均在客户机内解析到 `127.0.0.1`。Goss 的全部 HTTP 目标均为回环地址。 |
| 服务 | `shortdrama-mysql`、`shortdrama`、`nginx`、`php8.3-fpm`、`nova-monitor`。全套检查时要求服务运行且开机自启。Java 服务沿用 [Spring Boot 的 systemd 配置](https://github.com/spring-projects/spring-boot/blob/v2.7.18/spring-boot-project/spring-boot-docs/src/docs/asciidoc/deployment/installing.adoc)，保留 `SuccessExitStatus=143`。 |
| TLS | 测试证书覆盖两站名称和回环 IP。使用客户机专属的 `/opt/rehearsal/cert/lab.crt` 验证证书链。Nginx 通过 HTTPS 代理 8443，独立的 18081 端口上 `/check` 仅在 PHP 加载 PDO MySQL 时返回 `lab-php-ready`。 |
| 数据库 | 专用 MySQL 8，回环端口 3307，套接字 `/opt/shortdrama-mysql/run/mysql.sock`。源、目标数据目录分别为该 MySQL 目录下的 `source/`、`target/`。只读检查用的客户端参数在 `/opt/rehearsal/private/client.cnf`，需有权查看两库视图定义、授权及测试表校验值。 |
| 两站 | 仅使用 `lab_nova` 与 `lab_glows`。分别设置第一栏标题为 `Rehearsal NOVA`、`Rehearsal GLOWS`。模拟用户 `same-lab-subject` 在两站的余额分别为 11、22。测试当天的日志与机器人判定分别放入 1、2 条，避免测试请求继续写入夹具。 |
| 数据关系 | GLOWS 的 4 个后台视图及 8 个共享片库别名应指向 NOVA。各站的剧目、剧集和分类视图关联共享表，剧目映射完整。两站各有 3 个监控聚合视图，读取账号分别为 `lab_ro_nova`、`lab_ro_glows`，仅允许从回环连接。 |
| 资源 | 两站文件在 `/opt/shortdrama/sites/`，独立发布清单为 `/opt/rehearsal/sites.sha256`。GLOWS 公开首页保留独立文件，两站管理页共用 NOVA 入口。 |
| 临时凭据 | 应用的模拟操作员名为 `laboperator`。仅在客户机内生成独立随机密码、会话材料和证书，凭据文件限服务负责人访问。测试依赖 `/opt/rehearsal/private/app.env` 里的 `ADMIN_USERNAME`、`ADMIN_PASSWORD` 和监控的私有运行环境。关闭真实支付、订阅恢复、外部通知、对象存储、广告回传和任务恢复。 |

## 验收顺序

所有命令均在客户机的本目录内运行。保留默认的断网和实例检查。任一命令失败就应停止该阶段，不能据此允许切换。

1. 在仅启动 MySQL 的源端运行 `bash validate.sh database`。它检查站点关系、测试余额和授权。验证读者能读本站视图，另用真实测试账号确认明细读取、跨站访问和写入被拒绝。
2. 服务全部就绪后执行 `python3 -I sessions.py create`，再执行 `bash validate.sh full`。前一条命令只登录一次模拟管理员，在客户机私有目录保存测试会话。后一条通过 Goss 检查两个域名的健康与首页内容、12 个匿名请求、服务状态、文件、面板及规则。等告警至少评估一次后再检查。使用 UTC−7 当天数据，跨日须重新准备独立夹具。
3. 暂停测试应用和监控并确认无其他写入或结构变更。在保留 MySQL 运行的情况下执行 `bash validate.sh fingerprint`，单独保留标准输出。命令会扫描两库全部测试表，不适用于在线大库。记录包含表数、视图数以及有序校验结果的摘要。
4. 在同一事务快照中导出两个 InnoDB 库，包含触发器、事件和例程。单独验证备份文件摘要，另行保留测试用的视图定义者、有限授权、应用会话材料和服务状态。逻辑备份不包含这些账号及外部文件。使用新实例标识和空数据目录恢复，先准备必需的视图定义者，再导入、重建只读授权。不要让源端和目标端同时处理业务。
5. 在新库上再次运行 `bash validate.sh fingerprint`，比较两份标准输出。摘要适合在相同数据库版本和存储格式下对照。表校验值有碰撞可能，所以还要验证视图、业务数据和应用行为。服务就绪后执行 `python3 -I sessions.py reuse` 和 `bash validate.sh full`。复用模式不会在登录失效时自动重新登录。
6. 对恢复环境执行冷启动，不手动启动服务。确认 5 项服务都能自启，重新检查会话与整套业务。再在可丢弃副本里验证失败场景。截断的备份副本必须在导入前被拒绝。模拟余额串站、缺少后台共享视图时，分别要求 `bash validate.sh database` 返回非零并指出失败项。未通过检查时让应用保持停止。随后从原回退点启动另一个子磁盘，复用此前会话并重跑全套检查。

数据库与全套检查会返回 Goss 的退出状态，环境不匹配时入口返回 2。演练通过仅说明测试夹具和指定版本相互兼容。真实的宝塔环境、其他 PHP 应用、数据增量、外部回调、容量及云端回切仍需独立验证。

## 停机与恢复注意事项

- 应用就绪前不要仅凭 HTTP 端口打开判断成功。先核对两站健康接口的业务字段，再等待 Grafana 完成一轮规则评估。只在两站的实际查询均正常时记录验收结果。
- 停机顺序为监控、应用、数据库。导出时 MySQL 仍须运行。先确认应用和监控的 `Result=success`、`ActiveState=inactive` 及 `MainPID=0`。在软件模拟器中，监控服务使用独立的 systemd 测试覆盖项 `KillMode=mixed` 和 `TimeoutStopSec=180`，留出插件退出时间。不要把这里的等待值直接用于线上。
- 依照 [Grafana 备份指南](https://grafana.com/docs/grafana/latest/administration/back-up-grafana/) 先停服务，再用 SQLite 备份接口生成副本并运行完整性检查。还原时保留匹配的私有运行材料和配置。[Grafana 13 使用统一存储](https://grafana.com/docs/grafana/latest/upgrade-guide/upgrade-v13/upgrade-v13.0/)，旧 dashboard 表中缺少记录不能用来判定看板丢失，应通过 API 验证。
- Ubuntu 24.04 新环境应使用 [systemd 的 MemoryMax](https://manpages.ubuntu.com/manpages/noble/man5/systemd.resource-control.5.html)，在服务对应的 cgroup v2 中复核 `memory.max` 和 `cpu.max`。本次临时测试进程验证了 896 MiB 上限和单核 55% 的 CPU 时间配额。
