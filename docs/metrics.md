# 对象指标与属性元数据

## Parser 与设备连接观测

固定统计不依赖 parser 或对象观测；仅有固定统计的连接，其 `observation` 可以为空。消费新增明细需配套 Core/Supports，并在遍历子观测前判空，不能把固定计数的实例身份当作 parser 身份。

批量会话查询以 `connections.metrics.readBytes/writeBytes/totalMessages` 选择逐连接固定统计，响应位于 `connections[].metrics`，复用同次读取的 `ConnectionMetricsInfo`；仅请求的字段可解释，`null` 或 `available=false` 不可补零。`connections[].instanceId` 标识固定计数 owner，`sampledAt` 为本次捕获时间；跨节点以节点及实例身份去重，身份未知时不能建立速率或累计差值基线。共享连接同批只读一次，重建或计数重置须更换实例身份。原 `connections[].observation` 保留 parser 等可选观测及其独立身份；旧三参数响应构造器和原投影继续可用，旧节点缺少新增固定证据时保持未知，不从会话汇总反推。

`message.codec.ParserMetrics` 描述解析器实例的弱一致只读事实，`MessageParser.observation()` 与 `ClientConnection.observation()` 可选返回只在本次读取内使用的 `ObjectMetrics` 引用。来源可共享引用或按需创建；基础parser和Detected包装器只保留计数与稳定实例编号，每次读取时生成引用，不长期保存通用观测对象。旧实现返回null表示未接入，不表示已采样的零值。

`AbstractMessageParser` 用原始字段记录输入片段/字节、输出帧/字节、丢弃操作/字节、解析异常、累计溢出、空闲和未解析长度重置，以及当前累计缓冲状态。正常半包等待不计为错包，读指针前进不推断丢包数量，释放累计缓冲不代表下游已消费帧。未等待或尚无失败时，相应时刻为 null。协议校验和序号事实由实际协议实现补充，成功成帧不等于解码或设备业务成功。

`MessageParser` 保留可选的 `observation()` 查询入口，不继承 `ObjectMetricsSource`；parser 也不直接实现 `Metrics` 或 `ParserMetrics`。基础类不公开指标 getter，查询时创建独立的 `ParserMetrics` 只读视图，避免与旧协议子类已有方法发生签名冲突。历史计数仍在解析时累计，未查询时也有固定存储与计数写入成本；查询只构造临时视图与引用，不补造此前事实，也不在 parser 内缓存视图。

`ObjectMetrics.observe(scope, existingView)` 挂载已有实例引用，不复制原始值或生成第二份实例身份。注册句柄只解除本次挂载，不关闭子 owner；重复挂载同一引用也按独立绑定代次解除。子视图不得形成环，不用于建立全局对象索引。`DetectedMessageParser` 用 `selected` 子视图跟随实际解析器切换，保留 wrapper 身份而更新被选实例身份；不在调用 delegate 生命周期或观测回调时持有 wrapper 的观测锁。

`ObjectMetrics.observeSource(scope, source)` 只登记观测来源，采样时才创建临时引用；网关以 `parser::observation` 适配可选查询入口，不提前生成或保存 parser 观测引用。按需引用使用 owner 稳定编号，查询次数不会改变 instanceId；元数据定义仍按契约共享。来源获取不得执行 I/O 或自行维护快照/Locale 缓存，暂不可用时返回 null。

运行实例只保留必要的计数与绑定，不缓存报文、异常、快照或各语言文案。空观测根不持有运行对象；关闭视图释放target，重绑、解绑或父视图关闭同时清除注册句柄的owner、scope与子视图引用。注册句柄本身即绑定代次，局部视图使用紧凑不可变Map。契约定义仍按ClassValue共享，关闭后可读取定义，但值为unavailable；正在执行的读取只在本次调用内短暂保留target。

设备沿现有会话索引调用 `DeviceSessionManager.getDeviceSessionObservations(DeviceSessionObservationRequest)`，请求包含设备 ID、属性投影和 metadata 标记。`properties=null` 读取全部值，空列表不读取 getter，`metadata=true` 才生成描述；例如 `parser.inputBytes` 或可切换解析器的 `parser.selected.inputBytes`。原会话查询不触发新采样，投影后的临时 `MetricSnapshot` 统一由 `ConnectionMetricsInfo.observation` 返回，即 `connections[].metrics.observation`，不传运行对象、读取器或 ByteBuf。

指标计算使用统一的 `getDeviceSessionObservations(DeviceSessionObservationBatchRequest)` 批量入口，沿已加载会话一次组织会话事实、固定连接统计和连接子观测。`statistics.*` 选择会话时间、计数及固定统计，`connections.*` 选择连接观测；空投影只保留会话身份与存活状态，不执行指标 getter。只读取会话时间时不枚举连接；共享连接的固定统计和子观测同批各读取一次。固定统计沿原聚合算法，确认耗时保留样本数和桶，不平均派生值。

`DeviceSessionObservations` 按设备保留各节点的会话、存活状态、投影统计和关联连接值快照，不生成地址或会话展示明细。未投影的统计字段不能按DTO默认值解释；`statistics(deviceId)` 复用原统计聚合及本次覆盖。成功无会话、节点失败和单设备不完整分别表达，调用方按 `isComplete(deviceId)` 判断。节点发现、RPC、超时及取消沿原会话链路；每次订阅冻结已发现节点集合，旧端不支持或读取中节点移除不能当作成功零值。资产授权及解析器选择由调用方负责，存活过滤由业务投影决定。

显式诊断查询在连接统计的副本上附加观测，不修改来源可能复用的 DTO。只有观测、没有连接统计时，`metrics.available=false`，固定数值字段不得解释为已采样的零；旧来源未携带该字段时按原快照存在语义读取，默认 true。单连接派生汇总保留既有观测快照，多连接汇总不合并观测树，按连接明细保留实例身份；多连接缺少固定统计时仍返回未知。紧凑会话统计只保留可用固定指标，不携带连接观测树；未知固定统计仍省略，既有二进制格式不变。所有已发布构造器保持，诊断的 RPC 与 HTTP 使用同一响应结构；批量计算返回上述轻量快照。

本地及集群实现保留节点覆盖：旧节点未提供新 RPC、部分输出后错误与成功无会话分别表达，不把缺失补零。完整性只相对于已发现的服务，非跨节点事务快照。设备资产授权由原调用入口负责，连接可由多个逻辑设备共享，连接级累计不应复制为每台设备自身错误或终身累计。

观测查询基线为 Core/Supports 1.3.3，平台网关及消费模块须配套加载。旧协议若继承 `AbstractMessageParser`，在新 Core 中可自动继承通用观测，无需引用新观测类型或升级协议编译基线；未提供观测的其他 parser 仍返回 null。协议校验和设备序号不由通用分帧统计推断，协议未报告时不能补零或冒充已观测。验证证据及未覆盖范围见所属 PR。

## 通信累计器

`ConnectionMetricsRecorder` 为传输适配器提供固定内存的流量、消息、连接回调和请求耗时累计，不保留报文、逐次样本或定时任务。实际收发字节与解码消息分别记录；`recordRequest` 在每次订阅时独立测时，取消不计为失败，空结果不作为成功确认。通过 `ConnectionMetrics` 读取当前通信指标，`toInfo()` 同时携带成功确认的原始样本数与累计耗时，以便跨连接按样本数加权，未开启的耗时分布保持空值。`activeConnections`、`connectAttempts`、`connectFailures` 描述物理传输资源，按公开契约采样并随 `toInfo()` 和聚合快照传递；未接入能力时为空，不能冒充零。会话代际的 opened／closed 事件继续由独立的 `ConnectionLifecycleRecorder` 表达，不与物理连接计数混用。重连次数不从多连接资源的建连总数推断。

通过 public 只读契约与组合注解声明指标，使用 `MetadataUtils` 统一解析属性、类型、扩展与国际化。`MetricSet` 编译一份共享描述与读取器，读取时传入当前运行对象；不持有目标实例、数值副本、窗口或历史数据。`MetricSet.read` 负责有界投影和逐项读取失败隔离；`ObjectMetrics` 与 `MetricSnapshot` 同属 core，供独立引擎和平台运行对象共同复用，平台 MBean 适配仍由 common-component 承担。

## 声明与读取

```java
public interface QueueMetrics {
    @Gauge
    long getPending();

    @Counter
    long getReceived();

    @Duration(unit = "nanoseconds")
    long getLastDuration();

    @Timestamp
    long getLastSuccess();
}

MetricSet definitions = MetricSet.of(QueueMetrics.class);
ObjectType description = definitions.getMetadata();
PropertyMetadata pending = description.getProperty("pending").orElseThrow();
String name = pending.getI18nName(requestLocale);
String help = pending.getI18nDescription(requestLocale);
// queue 为实现该契约的运行对象；指标读取可能抛出 getter 的原异常。
Object value = definitions.getMetrics().get(0).read(queue);
```

注解位于 `org.jetlinks.core.annotation.metric`。`Counter` 为累计值，默认单位 `count`；`Gauge` 为当前值；`Duration` 与 `Timestamp` 均为 gauge，默认毫秒。耗时与时间戳不自动提供 Timer、速率或 p95。计数的单调性、实例重启边界与事件归属由 owner 保证，读取不清零。

常用业务语义可以继续组合：

```java
@Target({METHOD, ANNOTATION_TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Gauge(unit = "count")
@Schema(title = "待执行任务", description = "已入队、尚未开始的任务数")
public @interface PendingTasks {}

public interface WorkerMetrics {
    @PendingTasks
    long getPending();
}
```

底层 `@Metric` 通过既有 `@Expands / @Attr` 描述 kind、semantic 与单位声明。变化属性使用 `@AliasFor` 指向元注解，可选空值使用 `@Attr(ignoreEmpty = true)`；false / 0 仍是有效值。名称与说明复用 `@Schema`，顺序复用 `@Order`，无需在 Metric 中重复填写。

编译后仍使用标准 `PropertyMetadata`：度量语义保存在 `expands.metric`，单位归一到 `valueType.unit`，其他扩展保留，类型、枚举与精度沿用既有 DataType。单位沿用 `ValueUnits` 的注册、JSON 与符号单位行为，例如 `sample` 可作为符号单位，不建立另一份监控单位表；不隐式转换数值尺度。Counter、Duration、Timestamp 要求数值类型；带单位的标量须支持 `UnitSupported`，Gauge 数组的单位写入其最内层 `elementType.unit`。累计耗时可用 `@TotalDuration(unit = "milliseconds")` 声明。普通无单位 Gauge 可描述布尔、枚举或数组等状态，外部数值指标导出器应显式选择能导出的类型。

`MetricSet` 按声明契约使用 ClassValue 共享定义，公开 getter 和指标种类只解析一次；实现类上的额外注解不会改变接口契约。只选显式 Schema / 组合 Expands 声明，排除 hidden、static、参数方法、桥接方法与 Object 方法。父子接口的文案可覆盖，同一指标的种类、单位冲突及不同 getter 重用同一 ID 会在解析时失败。返回类型沿用 Java 的覆盖约束，协变声明选择更具体的类型。发现元数据不调用 getter，运行期 getter 应仅读取有界内存状态；读取错误交由消费方表示为 unavailable。

`MetricSet.getMetadata()` 与 `Metric.getMetadata()` 返回同一份共享中立定义，调用方按只读契约使用，不得修改属性、DataType 或扩展。属性集合不支持增删；标准元数据模型本身仍有 setter，此约束不表示整个对象图都不可变。展示或导出时构造自己的响应，按需读取本地化文案，无需为每个请求深复制模型。

## 内置统计的自描述契约

内置算法和业务指标使用同一套 `MetricSet` / `MetadataUtils`，不另建描述模型或注册表。
直接读取 `RateMeter`、`DurationSummary` 的定义可发现接口继承的注解；需要稳定的关联值时先取一次快照，
再用契约读取该快照，不对每个字段重复执行 `snapshot()`。

| 只读契约 | 可读取的对象 | 表达的统计含义 |
| --- | --- | --- |
| `RateMetrics` | `RateMeter` | 累计量、生命周期平均速率、1/5/15 分钟 EWMA |
| `DurationMetrics` | `DurationSummary` 或其 `Snapshot` | 样本数、累计/平均/最近/最大耗时、峰值发生时刻 |
| `WindowMaxMetrics` | `WindowMax.snapshot()` | 固定分段起止、是否有样本、峰值及发生时刻 |
| `HistogramMetrics` | `FixedHistogram.snapshotMetrics(counts)` | 有限桶上界、独立桶计数与末尾溢出桶 |

```java
MetricSet definition = MetricSet.of(DurationMetrics.class);
DurationSummary.Snapshot current = durations.snapshot();
for (org.jetlinks.core.monitor.metrics.Metric metric : definition.getMetrics()) {
    PropertyMetadata property = metric.getMetadata();
    String label = property.getI18nName(requestLocale);
    Object value = metric.read(current);
    // 将定义与值按 property.getId() 关联；定义按契约共享，值只存在于本次读取。
}
```

常用语义通过组合注解复用，`@Metric` 无需增加大量参数：

- `@Statistic`：`statistic` 声明 count/total/mean/last/maximum/rate/distribution；`scope` 声明 lifetime、exponential 或 fixedWindow。可选 `sampleCountProperty` 指向样本数，零表示没有样本。
- 独立限定注解和数值、统计注解组合：`@Direction` 声明 input/output，`@Activity` 声明 execution，`@Population` 声明 outstanding/waiting/running/active，`@Outcome` 声明 success/failure/cancelled，`@Disposition` 声明 accepted/rejected/dropped/filtered，`@Attempt` 声明 retry，`@Reason` 声明 timeout，`@ResourceAspect` 声明 usage/capacity/limit/remaining。各注解必填的枚举来自同名 Metric 前缀类型，不声明则不输出该维度，不使用 none/unknown 默认值。
- `@Rate` / `@EwmaRate`：`perSeconds=1`；`aggregation` 区分 mean 与 ewma。EWMA 还声明 `timeConstantSeconds` 和 `tickSeconds`，不能据“1分钟”推断精确滚动平均。
- `@TotalDuration`：counter + duration + total，默认秒，和单次耗时的 gauge 区分。
- `@WindowMaximum`：fixedWindow + maximum，关联 `availableProperty`、`windowStartProperty`、`windowEndProperty`。起止值来自本次快照，区间为前闭后开，不在类级元数据中写死一小时或一天。
- `@HistogramBuckets`：distribution，关联 `boundsProperty`，声明 `bucketMode=independent`、`boundary=inclusiveUpper`、`overflowBucket=true` 和 `quantileEstimation=bucketUpperBound`。计数在生命周期内累计，桶间不累计；不是 Prometheus 的 `le` 桶，也不是一小时分布。分位估计仍需同一范围的实际最大值约束。

这些扩展都是 `expands.metric` 中的稳定字符串、数字或属性 ID，不保存 Java 枚举或表达式执行器。
元数据声明无样本/过期规则，读取层继续保留原始值；消费方必须检查关联的样本数/available，
不能将占位零当作真实观测。峰值时刻用 `valueProperty` 关联峰值，不将其解释为“最大的时间戳”。

`RateMetrics` 的数量单位、`WindowMaxMetrics.maximum` 与 `HistogramMetrics.upperBounds` 的量纲不预设。
业务 owner 可实现子契约，在需要的 getter 上补 `@Counter(unit = "bytes")`、`@Gauge(unit = "bytes/s")`
或数组边界的 `@Gauge(unit = "nanoseconds")`，其余统计方式和文案沿用父契约。子契约须由实际 target 实现，
不能将原始算法对象强转成业务子接口。耗时接口已经确定秒/纳秒/epoch毫秒，不对声明单位做隐式换算。

名称与说明位于 core 既有资源目录，覆盖简体中文、繁体中文、英语、日语、韩语、德语、法语和西班牙语；parser观测、连接指标及会话观测请求/响应模型使用相同的契约属性资源键。
繁体资源使用 `zh_Hant`，`zh-TW`、`zh-HK` 及显式 `zh-Hant` 通过标准 ResourceBundle 候选规则读取，
不增加语言别名映射。继承 getter 或实现类重写 getter 均可回退到声明接口资源。
定义仍按 ClassValue 共享，写入热路径没有新增字段、对象、反射或元数据解析。
直方图的类型化快照只在显式读取时复制计数；内部共享不可变边界，数组 getter 返回副本以保护配置与快照。
既有 primitive 数组快照 API 保留，只有需要外部自描述时才使用类型化快照。

## MetadataUtils 公共复用

- `parseProperty(ownerType, method[, id])`：解析方法属性，支持显式 ID，供命令保留原有命名规则；结果按当前语言生成。
- `parsePropertyDefinition(ownerType, method)`：生成中立属性定义，保留默认文案与资源键。
- `parseReadOnlyType(ownerType[, rules])`：显式发现 getter，返回中立 ObjectType；`parseReadOnlyProperties(ownerType, rules)` 另保留进程内方法绑定，避免读取层重复推导属性。
- `Metadata.getI18nName(locale)` / `getI18nDescription(locale)`：按需读取名称与说明，不修改定义。
- `resolveI18nMessage(locale, metadata, key, fallback[, messageSource])`：统一解析内嵌消息与资源键，适用于枚举文本等其他文案；显式消息源不改变进程默认消息源。

现有 `parseType` 继续按字段扫描；Field 与 Method 共用类型、Schema、扩展及文案构造能力，`CommandMetadataResolver` 保留命令输入选择与旧命名规则，委托公共方法入口。嵌套对象、数组与枚举仍使用现有类型体系。现有命令和字段解析的当前语言行为不变，不把其结果直接当成中立模板全局缓存。

接口方法的继承由 Spring 合并注解处理，不能依赖 Java `@Inherited`。解析保留声明层级：普通扩展优先最近声明，局部严格规则可拒绝继承冲突；`ExpandsMerge.with` 从当前对象规则派生局部规则，不更改全局策略。MetricSet 的严格规则仅增加 metric 命名空间，并保留其他已有扩展规则。子契约可补充未声明的独立维度，已声明的同一维度不同值作为测量契约冲突拒绝。枚举别名需同时沿用 `@AliasFor` 和 `@Attr` 的映射，避免把 Java 枚举对象写入协议。外部 JSON 中未知词项和扩展保留，不在传输、本地化和展示层反复转换为枚举。

普通字段和方法的元数据解析也通过默认 SPI 按 metric 子键合并组合声明，避免可用性关联覆盖流向或资源限定；严格的同维冲突校验仍由 MetricSet 负责。

普通指标图标由消费者按 semantic（时长/时刻）、独立限定及 statistic/kind 推导；`Presentation.icon` 只作显式覆盖，未知标识继续默认推导。具体字体、glyph 与展示库路径不进入指标声明。`Presentation.primary / hideWhenZero / attention` 保持展示策略职责，不能从 failure 限定或累计错误推断当前故障。

### 独立限定的含义与消费边界

输出失败可以同时声明 `@Direction(MetricDirection.output)` 和 `@Outcome(MetricOutcome.failure)`，不用在一个单值分类中丢失其中一项；重试和结果也可以并存。限定描述被测属性/计量集合，不是对运行实例当前状态的断言。布尔故障谓词仍须读取实际值，不能把 false、缺测或读取失败映射为失败事实。

population 不构成全局互斥状态机。未完成请求可包含等待与运行，纯排队需明确 waiting；active 连接表示其契约中已建立未关闭的资源。失败保留队列计量的是待后续处理的消息，不能仅凭名称声明为逻辑消息的最终失败结果。timeout 是原因限定，是否计入失败由具体来源确定。

资源的 usage、capacity、limit、remaining 不能仅按字段名或单位推断。物理总量、策略上限和告警阈值不同，剩余量也不隐含等于总量减用量。使用比例、成功率和命中率即使单位相同，仍是不同被测属性。

组合筛选只匹配来源明确声明的限定；缺少 outcome 不代表成功或任意结果。选择总体吞吐时不能把带 outcome/disposition/attempt 子集限定的速率当成总体。不同计量边界、样本集合和统计范围不自动可加和，不根据 failure 与 timeout 等词项生成合计或比例。

平台的观测数据、测量活动、属性定义、结果和来源身份继续沿现有 SemanticType/PropertySemanticRole 区分，不自动等同于 SOSA/PROV 类型，也不由元数据虚构活动、全局身份或因果关系。

值的性质通过 `MetadataSemantics.withValueKind(metadata, kind)` 在 `expands.valueKind` 声明，例如预测值与实际值；`valueKind(metadata)` 保留来源的完整词汇，未声明时为空。它与字段角色、单位、采样时间独立，目录可据此区分可比较的来源；不根据名称推断，不自动转换成实时值。同一声明重复合并保持幂等，冲突沿通用元数据合并规则报错。

## 国际化

中立定义在 `expands.i18nKeys` 保存稳定资源键列表，不保存 Class、Method 或 Locale。属性键沿用 `{声明契约全名}.{属性ID}`，名称优先相同键加 `.title`；还支持父声明与组合注解全名的共享资源回退。即使 getter 只有 `@Counter`，也可通过契约属性的 `.title` 键提供名称；无翻译时保留默认说明或属性 ID。

本地化优先级为：`expands.i18nMessages` 的地区 / 语言消息 → 具体契约资源 → 声明来源 / 组合注解资源 → 默认文案。内嵌消息与资源键统一由 `MetadataUtils.resolveI18nMessage` 解析，资源查询复用 `LocaleUtils`。解析只返回字符串，不修改默认文案、复制模型或缓存 Locale；不同语言并发读取同一份定义不会互相覆盖。

嵌套属性沿用同一入口。枚举在 EnumType 上保留 EnumDict 的资源键，展示边界按元素值读取文本：

```java
String text = MetadataUtils.resolveI18nMessage(
    requestLocale, enumType, element.getValue(), element.getText());
```

## Metrics 生命周期契约

```java
MetricRegistration registration = monitor.metrics()
    .observe(instanceId, QueueMetrics.class, queue);
// registration.isSupported() 区分实际注册与旧实现 / noop 的 unsupported。
// 实例停止时关闭本次句柄；不能通过 scope 重新查询并关闭替换后的新实例。
registration.dispose();
```

`Metrics.observe` 是兼容默认方法：旧 count / value / error 实现、NoopMetrics 返回已关闭的共享 unsupported 句柄，不解析注解或保留 target；不能将 unsupported 当成已采样的零值。ProxyMetrics 在注册时获取一次实际 owner 并返回其句柄，关闭不重新查找 lazy owner。`ObjectMetrics` 提供运行对象局部的注册与采样，复用 MetricSet 并按原注册代次幂等注销；业务 Monitor 可将 observe 接入它，同时保留原 count / value / error 的处理。core 不维护全局对象索引或采样调度。

注册表、业务埋点、JMX、外部导出与前端由所属模块实现。现有 Recorder / ObservationContext 执行观测保持原契约；本能力没有采集 I/O、后台线程、新增 Trace 或平台 MBean。

## 低成本运行统计

先确定指标回答的运维问题，再选择需要的算法。以下优先项结合 Google SRE 的流量、延迟、错误、
饱和度四个黄金信号，以及 Prometheus 对流水线新鲜度、任务最后成功时间和队列等待的建议。
core 提供计算能力，业务 owner 决定测量起止、成功语义、阈值及观测范围。

| 运维问题 | 有价值的指标 | 记录边界与最小状态 |
| --- | --- | --- |
| 数据停了吗？ | 最近有效数据/成功时间、距现在时长 | 在有效处理阶段保存一个时间戳；复用已有状态，无需历史算法 |
| 流量改变了吗？ | 收/发字节速率、任务/样本速率 | 在相应边界批量 mark；同一 RateMeter 暴露对应累计，单位分开 |
| 哪次最慢、是否持续变慢？ | 平均、最大耗时及发生时刻，超期占比或 P95 | 本地单调时钟测量；DurationSummary，按需加 WindowMax/FixedHistogram |
| 数据为什么失败？ | 来源/处理错误、超时、丢弃的分类计数 | 在实际失败边界累计，复用原子字段；只为需要速率的分类启用 meter |
| 处理能力不足了吗？ | 当前积压/执行数、排队等待、积压峰值 | 当前值直接读原队列/运行状态；复用入队时刻测等待，按需记录峰值 |

成功与失败延迟分开统计，避免立即失败拉低平均耗时。已完成任务的最大耗时也不能代替
正在挂起任务的年龄；后者应从现有运行任务的开始时刻读取。错误率分母使用同一阶段、同一范围的
尝试次数，取消、主动过滤/死区、质量无效与技术失败分别解释，不能简单相加后除以收到样本数。

通信字节在选定的编解码/收发边界计数并注明统计层；一次请求可能产生多个样本，字节、请求和样本
不能互相代用。数据新鲜度使用成功/有效阶段的本地时间，不能仅凭“收到原始数据”判断链路正常；
仅变化上报的订阅还需结合预期更新周期或保活状态，不能统一将零流量视为异常。

分布按需开启。只关心延迟阈值时，可用单个上界的 FixedHistogram（两个计数桶）统计
超期占比；需要尾部定位的 owner 再选择更细桶估算 P95。窗口、单位和观测起点必须与展示名称一致，
累计分布、EWMA 和本小时峰值不相互替代。多实例汇总先合并计数/桶，不平均分位数或不同时间的峰值。

`monitor.metrics` 提供四种独立能力，实例/数组由业务 owner 或插件直接持有，不进入全局注册表，
不自动为采集器、点位或连接创建统计。没有时间序列或逐样本缓存，读取不清零。

| 能力 | 状态与语义 |
| --- | --- |
| `RateMeter` | 一个累计字段和1/5/15分钟 EWMA，共享五秒节拍参数；事件/查询时惰性更新，无定时器 |
| `DurationSummary` | 次数、累计秒、最近/最大纳秒耗时和峰值时刻；固定 primitive 字段，最大值刷新时加锁 |
| `WindowMax` | 一个固定时间分段的最大值及发生时刻；按需进入新分段，不保存上一段或滚动历史 |
| `FixedHistogram` | 边界配置按契约共享；启用分布时由 owner 分配 long[]，每次仅定位桶并原子加一 |

请求、样本、字节使用同一速率实现，分别得到次/秒、样本/秒、字节/秒；收、发方向分开持有。
`RateMeter.mark(amount)` 支持批量增量，调用方应尽量按已有报文/批次记录，而非逐字节调用。
直接使用其 `getCount()` 暴露累计，避免再维护一份同口径计数。
只有一套同生命周期速率的 owner 可以直接继承 `RateMeter`，将统计字段放在自身对象中，省去独立 meter 对象和引用；多个方向仍各自持有。
多个线程竞争同一实例会增加原子更新成本；优先按运行 owner 持有，再在查询侧汇总，避免全节点写入同一个统计热点。
首次五秒节拍前的 EWMA 为零；1/5/15分钟是平滑时间常数，不是最近窗口的精确平均或历史曲线。
空闲读取会衰减，长时间空闲按公式一次推进，不随空闲时长循环。

```java
final RateMeter receivedBytes = new RateMeter();
final DurationSummary requestDuration = new DurationSummary();
final WindowMax hourlyDuration = new WindowMax(java.time.Duration.ofHours(1));

// 在通信完成边界，复用一次时钟读取；不创建逐请求统计对象。
long elapsedNanos = System.nanoTime() - startedAtNanos;
long completedAtMillis = System.currentTimeMillis();
receivedBytes.mark(readableBytes);
requestDuration.record(elapsedNanos, completedAtMillis);
hourlyDuration.record(elapsedNanos, completedAtMillis);
```

通信 RTT、排队等待和采集任务耗时需要分别选择埋点起止；不能将任务流耗时直接当 RTT，
也不能将最后收到原始数据当成最后有效输出。仅变化上报的订阅长期零流量可以正常。
耗时用单调时钟之差，发生时刻用 epoch 毫秒；错误、超时、取消由业务按口径独立计数。

各字段为弱一致观测，不是事务快照。`DurationSummary.snapshot()` 保证最大值/发生时刻成对，
其余累计仍是弱一致读取；`count == 0` 表示没有耗时样本。快照仅在请求侧分配。
业务接口继续使用 `@Counter` / `@Gauge` / `@Duration` / `@Timestamp` 等组合注解描述 getter，
单位、文案和国际化仍由 `MetadataUtils` / `MetricSet` 统一处理，算法不另建描述模型。

`WindowMax` 从 epoch 对齐固定时长，默认日窗口从 UTC 午夜开始；UTC+8 午夜可以显式传入
`new WindowMax(Duration.ofDays(1), Duration.ofHours(-8))`。固定24小时不能替代夏令时自然日。
窗口查询带 `available`，过期/未采样窗口不补真实零值；迟到旧窗口记录不会覆盖新窗口。
启用或实例重建之前的观测不会补齐，展示方需结合 owner 的观测起点/实例代次解释覆盖范围。
“本小时/今日”峰值可使用它；精确“最近60分钟”峰值需额外保存候选或分桶，不由 EWMA 提供。
吞吐峰值还须明确采样间隔，例如“一分钟平均字节速率峰值”，不能标为瞬时峰值。

直方图默认为可选，不给所有点位/连接预分配桶。边界、单位及观测起点相同的桶先相加再求分位，
不可平均 P95。`percentile` 返回所在桶上界并限制为实际最大值，无样本/无效参数为 NaN。
累计直方图不是最近一小时分布；`ConnectionMetricsSupport` 复用同一实现，保留原14桶及观测起点格式。
节点/通道/采集器按真实 owner 持有统计；汇总峰值必须对同一时刻的汇总值求峰，不能相加不同时间的峰值。

参考：[Dropwizard EWMA/窗口统计](https://www.dropwizard.io/projects/metrics/en/latest/manual/core/)、
[Prometheus 分布与聚合](https://prometheus.io/docs/practices/histograms/)、
[Prometheus 流水线/任务与队列观测](https://prometheus.io/docs/practices/instrumentation/)、
[Google SRE 四个黄金信号](https://sre.google/sre-book/monitoring-distributed-systems/)。
