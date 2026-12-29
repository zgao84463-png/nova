# NOVA 与 GLOWS 本地构建和验证

## 边界与基线

本地 Git 基线为 22ba11a，包含尚未上线的工作台与弹窗。基线不代表生产状态，不可直接按此版本回退生产。私密配置、部署包、历史备份、缓存和媒体不入库。首次单独检出需从 backend/application.example.yml 生成隔离环境所需的 backend/src/main/resources/application.yml，使用本机专门测试库和测试凭据。原工作区已有配置，不覆盖。

本机目录属另一 Windows 用户。需要时使用单条命令指定项目目录，例如 git -c safe.directory=E:/xm/shortdrama status，无需修改全局 Git 信任列表。

## 前端构建

在项目根目录、依赖已安装的环境中运行。输出目录必须是新目录。脚本只做本地构建与核验，不上传、不启动服务。

~~~powershell
python engineering/test_frontend_inventory.py
python engineering/check_frontend.py work/dual-local
python engineering/check_frontend.py work/dual-local --check
~~~

可用 NOVA_VITE_ 或 GLOWS_VITE_ 前缀分别提供 API_BASE、ASSET_BASE、AUTH_ORIGIN、SITE_CONTACT_EMAIL、SITE_OPERATOR。这些是会进入浏览器的公开值，不能放凭据。未提供时使用本地默认值。真机及身份跳转验证前需核实两站公开配置。

frontend-inventory.json 记录双方独立入口、每个资源的内容摘要和资源并集。GLOWS 前台必须保留自己的首页，共用后台要能加载 NOVA 入口的所有依赖。不要覆盖另一站首页。未来若获准发布，应先核对当前服务器版本和新旧资源依赖，备份、保留旧哈希资源、验证新资源后再切入口。纯前端改动可以独立交付，本次含后端变更，不能只发布界面。无发布授权时仅可在本地验证。

## 隔离回归

- 前端以 node --test 执行 frontend/tests 的 .test.js 和 .test.mjs，以及 frontend/src 的 .test.js。
- 双站构建后运行 `python engineering/check_system_views.py work/dual-local` 和 `python engineering/check_admin_edits.py work/dual-local`。前者测试查询、失败重试及权限变化，后者测试片库编辑、上下架、评论复核和会话切换。两者使用 Playwright 拦截请求，访问本地静态构建和模拟接口，无需真实账号。
- 后端使用全新 MySQL 8 测试库，按 backend/sql 的编号顺序初始化。在隔离副本内运行，禁用真实回传、真实支付、远端存储和线上配置导入。不要把开发应用直接连到待保护的库。前端托管测试从 ../frontend/dist 读取测试构建。
- 主套件不含 SiteWorkspaceIntegrationTest、SharedCatalogIntegrationTest、DemoAdminIntegrationTest。三组另用匹配的双库、共享片库和演示库测试夹具运行。不要将准备库时的测试计入总数。
- 真实支付与广告平台、真实手机、对象存储带宽、生产高峰负载不在本地测试覆盖范围。

## 运行约束

- 通用定时器逐站调用。新任务只处理当前站点。手动启动恢复须显式指定站点。上传和转码心跳约每分钟一次，30 分钟无更新才回收。旧进程没有此心跳能力，升级前应等旧媒体工作结束。中断任务标失败后需检查再重试，不能据此直接开多实例。
- 回传可通过 app.traffic.batch-size 设置每轮上限，默认 20，范围 1 至 50。app.traffic.poll-ms 默认 2000。每站单独串行处理，先取最早到期任务，购买优先名额只在有限候选集合中分配。旧有开关及撤权、首笔资格、租约和重试保护保持有效。回传状态不等于付款状态。
- 新首集短边至少 540 像素才尝试双档，app.transcode.adaptive-first=false 可停用。两次编码会增加处理时间和空间，首次使用前检查磁盘、CPU、转码积压和分片成本。原片、旧片源和代理鉴权路径保留。
- ROI 翻页快照只驻留当前进程，60 秒内可复用，最多 48 份、总计 12000 行。按站点、登录会话、演示状态、角色范围、日期和查询条件隔离。刷新或导出走实时查询，入账后需要查看最新数值时主动刷新。
- 收银台仅在正常 HTTP 请求路径把远端调用移出持锁事务。内部自带事务的调用继续遵循外部事务，既有发权益、订阅和回调规则保持原状。耗时样本按站点和环境隔离，不含订单标识。应用重启后没有历史样本。
