# Stripe 监控

在管理员后台的「交易与用户 → Stripe 监控」打开，也可访问 `/admin?panel=stripe-monitor`。只读。投手、演示后台和外部争议审核员没有入口，也没有接口权限。

## 两个视图

- **Stripe 账户** 查询所选收款配置对应的整个账户，可能含两站或其他来源。切换的是查看范围，不更改新订单的收款账户。正式和测试密钥分开校验，未配置不发请求。每个资源独立返回权限、限流或暂不可用的提示。
- **本站交易** 查询顶部所选站点的所有 Stripe 收款配置，限定应用当前收款环境，排除模拟订单。默认近 7 天，最多 31 天，固定 UTC−7。收款与续费按付款日、币种统计，为订单金额，未减退款、争议或手续费。支付率以订单创建日分组，沿用 SubmittedCardPayment 的主动提交证据和续费识别，失败重试不重复计入分母。订阅状态与最近 24 小时本地已处理事件独立于日期、币种，事件表本身不含环境字段。
- 两个视图的金额、时间、重试口径不同，不能直接做账务对账。没有提交记录时成功率显示为「—」。仅打开页面且标签可见时每 5 分钟检查更新，可暂停或手动刷新。不会在页面关闭时后台轮询 Stripe，也不向外发送通知。

## 排查失败与重复尝试

1. 用「Stripe 账户」对照最近 24 小时的失败尝试与发生失败的支付意图数。按 PaymentIntent 关联，重复失败为每个编号第一次失败之后的其余失败。后续成功要求在同一查询窗口看见该编号成功，且时间不早于首次失败。相同秒内的先后顺序无法进一步确认。缺少可用编号的失败计入「无法关联」。这几项不能用来推算失败人数或最终收入损失。
2. 比如某支付意图失败 3 次后成功，另有 1 次无编号失败。失败尝试共 4 次，涉及 1 个可识别的支付意图，其中 1 个后续成功，另有 2 次重复失败、1 次无法关联。没有后续成功记录的支付意图可能还会在窗口外完成。
3. 「扣款失败」优先显示 Stripe 返回的 outcome.reason，缺失时使用 failure_code。可以展开所有原因或查看最近 5 次失败。窗口内部分数据被截断时，统计均以已读记录为准。
4. 在「本站交易」切换全部、初始支付、续费、其他。初始支付同时列出 Stripe 回调和满足订单页提交条件的浏览器确认失败上报。相同订单在所选日期内已有初始失败回调时不再叠加上报。表单校验错误单列，不计入付款失败。勾选「仅看回调」可核对旧口径。其他包括结账超时和付款取消。各阶段单独计算最近时间、次数及占比，默认显示前 8 项，可展开全部。一次失败可能对应多条记录，不能据此推算失败人数。
5. 如资源返回 403，展开「如何补齐只读权限」，仅列出该账户缺失的读取权限。密钥无效、网络超时与限流分别提示。不要粘贴密钥，不自动改动账户权限。演示请求在进入会话和演示数据库前拒绝，控制器也会检查角色与演示上下文。

「重试过多，Stripe 已拦截」对应 [Stripe 的重试限制说明](https://support.stripe.com/questions/payment-blocked-due-to-excessive-retries)，判断依据可能包含窗口之前的记录，不能与 24 小时内同一支付意图的重复失败次数相加。原因码 rule 表示[命中自定义规则](https://docs.stripe.com/api/charges/object?query=outcome)，仅凭此码无法推断具体规则或发卡行结论。

## 逐单核对

- 在「初始支付 → 逐单查看初始支付详情」查看本站所选日期、币种、来源的失败记录和关联订单数。浏览器确认仅表示本站收到一条上报，采用已知代码和精确提示白名单归类，不认定为发卡行的最终结论。后续成功的订单仍保留失败事件。
- 从单条失败记录或「订单管理 → 详情」进入时，才使用官方 SDK 核对原付款。按服务端订单所属站点、原收款配置、环境和客户校验。已付账单通过 [Invoice Payments](https://docs.stripe.com/api/invoice-payment/list) 获取支付意图，结账会话没有明确关联时不会根据金额、时间或客户猜测。指定失败记录必须和订单匹配，续费失败用该笔记录的支付意图或账单，不借用原订单的已付凭证。每笔核对结果按凭据和订单范围复用 60 秒。
- 扣款未成功与付款后的拒付争议分开展示。核对最近 10 次扣款，优先采用扣款结果原因，并仅在支付意图最后一次错误确实对应同一扣款时补充拒绝码。存在争议时查该笔支付意图的争议及卡组织原因码。申报理由不能作为最终裁决。管理员可以查看原付款和争议的 Stripe 详情，其他角色不开放。
- 账户概况先返回收款状态和余额。交易数据按不相交的三段时间并行读取，统一按时间倒序合并、截断并对支付意图去重。任一时间段失败都不显示不完整的成功率，缺权限的其他模块单独提示。原账户与独立密钥的身份验证仍先执行。

## 读取范围与边界

### 独立监控凭据

原服务器正式账户支持单独的受限监控密钥。启用后账户视图显示「独立监控密钥」。不改变收款账户、支付调用、Webhook 验签或后台争议审核的同步任务。其他账户、演示和测试环境不使用此凭据。监控只发起 GET。

服务器可在已有加密配置同目录放置独立的 `stripe-monitor.sealed.json`，或以 `app.stripe.monitor-sealed-config` 指定单独的密文文件。密文使用同一服务器的公钥封装，格式复用项目已有的密钥信封。内容仅含监控用途标识、预期 Stripe 账户和受限正式密钥。密文和私钥均不进 Git、发布包或浏览器响应。未配置时保留原行为。明确指定的路径缺失、配置损坏或用途不符时，当前账户监控停止读取并给出提示。

首次使用时并发调用两个客户端的账户查询，仅在原收款凭据、监控凭据和预期账户三者一致后读取财务数据。验证限时 5 秒，成功结果按两把凭据的指纹隔离，最多缓存 10 分钟。切换密钥后下一次读取须重新验证。监控凭据只从服务端密文载入，不写入支付配置、订单绑定或关联用户。更新本地凭据不会自动更新线上密文，轮换时需重新加密并在服务器单独替换。

服务端复用现有加密配置，使用 [Stripe Java SDK](https://github.com/stripe/stripe-java) 的独立客户端，不更改原支付客户端、API 版本、订阅、退款、Webhook 配置或数据库结构。无客户端密钥输入，不接收自定义 URL。所有远端调用均为 GET，监控读取失败不会写入支付失败表。

| 资源 | 口径 |
| --- | --- |
| Account / Balance | 是否可收款、可提现、待补资料数和截止时间，余额按币种分列 |
| Charges / Refunds | 按各自创建时间取近 24 小时，分别由 SDK 翻页，最多取 1000 笔扣款、500 笔退款。成功实扣额用 amount_captured，退款仅计 succeeded，尝试成功率分母为成功加失败 |
| Payouts | 最近 5 笔状态、金额、预计到账日期 |
| Disputes | 最近 100 笔内的待回复争议，展示最早 5 个截止时间，48 小时内标红。点击「逐笔查看拒付原因」可筛选当前已读取的全部待回复争议 |
| Events | 近 24 小时 delivery_success=false 的最近 100 个事件，展示最近 5 个。任一端点仍待投递或全部重试已失败均会入列，不能据此判断本站端点已故障 |

当结果被截断时，页面标注各项范围。未授权的资源显示缺少读取权限，不自动提权或更换密钥。监控不回传原始 Stripe 对象、客户资料、支付方式、密钥或诊断原文。浏览器响应禁止缓存，服务端按环境、配置与凭据指纹隔离，最多 32 份账户快照。60 秒内复用同一批查询。刷新期间可先展示五分钟内无模块错误的完整旧结果，并明确标为旧数据。概况和完整请求共用在途任务，最多两个账户并发、六个快照读取线程，整组读取限时 12 秒，SDK 自动重试关闭。订单和争议详情仅返回解释、状态、必要时间、金额及构造 Stripe 控制台链接所需的安全对象编号。

## 依据与验证

- 参考 [Hyperswitch Control Center](https://github.com/juspay/hyperswitch-control-center) 的支付、退款、争议联查。整套控制台要求 Hyperswitch 后端，[Stripe Sync Engine](https://github.com/stripe/sync-engine) 以 PostgreSQL 同步为主。本站沿用 Spring Boot、MySQL、Vue 与既有站点权限，不复制支付流水到第二套数据库。
- 直接使用 stripe-java 35.0.0、[Gson](https://github.com/google/gson) 2.13.2、[Caffeine](https://github.com/ben-manes/caffeine) 2.9.3，适配 JDK 8。图表按需加载 [Chart.js](https://github.com/chartjs/Chart.js) 4.6.4 和 [vue-chartjs](https://github.com/apertureless/vue-chartjs) 5.3.7。Stripe Java、Chart.js 和 vue-chartjs 使用 MIT 许可，Gson、Caffeine 使用 Apache-2.0。
- 指标依据见 Stripe 的[余额](https://docs.stripe.com/api/balance/balance_retrieve)、[扣款字段](https://docs.stripe.com/api/charges/object)、[退款列表](https://docs.stripe.com/api/refunds/list)、[币种单位](https://docs.stripe.com/currencies)和[投递异常处理](https://docs.stripe.com/events/manage-webhook-endpoints)。
- 失败重试分析参考 [Hyperswitch 的统计视图](https://github.com/juspay/hyperswitch-docs/blob/main/integration-guide/workflows/smart-retries/README.md)，数据关联依据为 [Stripe PaymentIntent 生命周期](https://docs.stripe.com/payments/payment-intents)。只复用监控统计思路，不启用重试动作。
- 在隔离环境按 [本地验证约定](../engineering/local-verification.md) 运行 StripeMonitorReaderTest、StripeMonitorIntegrationTest、StripeMonitorDemoFilterTest、SiteWorkspaceIntegrationTest、DemoAdminIntegrationTest。在 frontend 目录执行 `node --test tests/stripe-monitor.test.mjs`。SDK 测试使用本地模拟接口，不能连接真实支付环境。
