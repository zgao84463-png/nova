# 共享片库的观看进度约束迁移

适用于两站使用同一台 MySQL 8.0.23 及以上的 8.0 实例、每站有本地剧号、主库保存共享剧集的部署。这里的脚本只处理观看进度和剧号映射的索引。适用条件包括 InnoDB、单个共享片库、映射在每站唯一，以及原用户和剧集外键仍存在。独立片库无需执行。

## 原因与约束

剧集表改名归档后，原外键仍跟随实体表。应用从当前片库视图找到剧集后，写入进度有可能被已停止更新的归档表拒绝。不同站点可以把同一数字映射到不同剧目，直接把本地剧号作为共享剧号也会导致错误。

- 沿用播放器和游客合并已有的 INSERT 与重复键更新。MySQL 在插入前从本地映射解析共享剧号，重复键更新由已有行保留映射。主键仍为用户和本地剧号，原用户外键保留。
- 隐藏列 `catalog_drama_id` 不改变原有读取列。复合外键分别验证本地号与共享号对应、共享号与集数对应。映射回填显式保留 `updated_at`，防止账号合并时错误覆盖更新的进度。
- 沿用不级联删除的约束。若共享剧集仍有另一站进度，数据库会拒绝直接删除该剧集。管理端应先核查两站的关联记录。单站下架不删除剧集或用户进度。
- 旧归档数据、支付、会话和媒体均不参与更新。没有改动 Java 包、前端或登录流程。修复后可保存新的进度，过去未写入的数据不会凭空恢复。

## 执行前

使用已审核提交中的整套文件，固定提交号并验证发布包摘要。不要对单个站点混用版本。先在隔离环境演练，再在低流量时段执行。准备阶段有短时元数据锁及进度表复制，适用于已预检的小表。大表需另行评估。MySQL DDL 会隐式提交，跨库操作分阶段完成。

使用同版本官方 mysql、mysqldump 和 Python 3.9+。指定实例私有套接字、客户端配置文件和全新的受保护备份目录。命令行不传密码，禁止 `--force`。配置文件留在主机，备份不入库。主库和副库名应从实际服务配置核对，不能凭库名猜测实例。

```bash
args=(--primary "$PRIMARY_SCHEMA" --secondary "$SECONDARY_SCHEMA"
      --bin-dir "$MYSQL_BIN" --socket "$MYSQL_SOCKET" --port "$EXPECTED_PORT"
      --defaults-file "$PRIVATE_CLIENT_FILE" --backup "$NEW_BACKUP_DIR"
      --revision "$VERIFIED_COMMIT")
python3 -IB rollout.py prepare "${args[@]}"
# 核对两个站点的备份行数、历史进度条数和未变化条数。任何异常先停下检查。
python3 -IB rollout.py activate "${args[@]}"
python3 -IB rollout.py verify "${args[@]}"
```

1. `prepare` 核对服务器、站点与片库关系。分别用单事务备份两站的进度和剧号映射，核对行数、原约束和文件摘要，再为两个站点建立新索引、隐藏列和触发器。由 MySQL 在启用外键检查时验证所有行。两站都成功后生成准备凭据，此时原约束仍在。原进度值如有并发变化，应结合真实保存时间复核。
2. `activate` 核对备份、提交、脚本与两站准备凭据。先副站再主站，分别确认新约束、触发器、用户外键和历史关联后才解除旧剧集约束，每站随即运行一次事务验证。出现异常立即停下，按当前实际结构处理，不重复执行整套脚本。
3. `verify` 可单独重复。需要一条本地用户记录和一个该用户没有进度、且不在归档中的已上架剧集键。用户标识只在服务器端的同一个 MySQL 会话内使用。先以普通插入保护已有记录，再模拟重复键保存、检查新值、回滚并确认没有遗留行。关闭自动重连。检查真实保存的 HTTP 状态、五分钟窗口和告警，不把无请求当作成功。

## 异常与回退

- 备份或预检失败时不要执行激活。执行中断后须先核对实际的表、外键、索引和触发器。只对完整准备且已有旧约束的站点使用 `unprepare.sql`。部分准备需按已完成的 DDL 逐项核实，不能直接重跑。
- 激活后如需回退，先暂停相关写入并备份新增进度。在已切换站点用对应库的 mysql 客户端执行 `restore-archive.sql`。它在新外键仍生效时要求数据库检查全部记录。两站旧约束都恢复后，再分别执行 `unprepare.sql`。以上回退 SQL 无需替换库名，务必用同一实例、正确的当前库，遇错即停。
- 如果新进度无法匹配旧剧集表，停止回退，保留有效的双重校验并向前修复。如某站已恢复旧约束但另一站无法恢复，在确认该站仍有完整新结构后，用对应版本的 `activate.sql` 对已恢复旧约束的那个站点撤销本次回退。手工使用 prepare、activate、verify 文件时需将 `__CATALOG__` 替换为已核准的主库标识符。不得删除新进度、覆盖整库或关闭外键校验。
- 需要从备份比对行时，先恢复到隔离的同结构副本。备份含业务数据和外键，不能直接导回在用库。回退后重新验证两站、已有进度和各自账户隔离。

## 验证及选型

在关闭网络监听的本地专用 MySQL 8.0 实例中执行 `python -IB test_progress.py --socket <本地套接字或专用管道名>`。测试只使用随机命名的合成库与独立用户，结束后清理自建库。覆盖原故障、真实映射 SQL 和游客合并语句、跨站同号异剧、无效关联、时间戳、并发保存、历史缺集、触发器缺失、备份被截断、回退拒绝及备份恢复。

Windows 上可再传入 `--mvc-jar <受信的应用发布包> --spring-test <与发布包同版本的 spring-test.jar>`。需要 JDK、MySQL Connector/J 的本机命名管道支持和两个原生客户端。该项使用 [Spring MockMvc](https://github.com/spring-projects/spring-framework/tree/v5.3.31/spring-test) 加载发布包里的控制器、游客身份服务、片库服务和 MyBatis 映射，分别对两个隔离库验证首次写入、再次保存、进度读回和不同游客隔离。同步核对未上架、缺集、负播放时长会被拒绝，已保存的进度保持不变。未指定应用包时此项会跳过。它不启动公网服务，不读取生产账号或配置，也不测试边缘代理和登录过滤器。

使用已部署的 [MySQL Server](https://github.com/mysql/mysql-server/tree/mysql-8.0.44) 及其原生工具。参考 [InnoDB 实现](https://github.com/mysql/mysql-server/blob/8.0/storage/innobase/handler/handler0alter.cc)、[外键回归用例](https://github.com/mysql/mysql-server/blob/mysql-8.0.44/mysql-test/t/foreign_key.test)、[隐藏列](https://dev.mysql.com/doc/refman/8.0/en/invisible-columns.html)、[触发器时序](https://dev.mysql.com/doc/refman/8.0/en/create-trigger.html)及[在线 DDL 限制](https://dev.mysql.com/doc/refman/8.0/en/innodb-online-ddl-operations.html)。沿用 MySQL Community 的 GPLv2 发行版，未分发第三方二进制。评估过 [Flyway](https://github.com/flyway/flyway)、[Liquibase](https://github.com/liquibase/liquibase) 与 [Percona Toolkit](https://github.com/percona/percona-toolkit)。项目已有 MySQL 本机客户端和 Python 运维方式，本次小表无需再引入常驻迁移依赖、元数据表或额外的影子表同步触发器。
