
# JetLinks Core
[![Maven Central](https://img.shields.io/maven-central/v/org.jetlinks/jetlinks-core.svg)](http://search.maven.org/#search%7Cga%7C1%7Cjetlinks-core)
[![Maven metadata URL](https://img.shields.io/maven-metadata/v/https/oss.sonatype.org/content/repositories/snapshots/org/jetlinks/jetlinks-core/maven-metadata.xml.svg)](https://oss.sonatype.org/content/repositories/snapshots/org/jetlinks/jetlinks-core)
[![codecov](https://codecov.io/gh/jetlinks/jetlinks-core/branch/master/graph/badge.svg)](https://codecov.io/gh/jetlinks/jetlinks-core)

本仓库为JetLinks核心模块,提供通用的API和工具封装,
包括:
1. 设备注册中心
2. 统一设备消息定义
3. 协议包SPI定义
4. 缓存、监控
5. 集群管理
6. 事件总线
7. 通用工具类

## 对象、属性和功能的适用范围

同一组声明可放在对象类、字段、getter 或命令类，也可以组合成业务注解。

```java
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.TYPE, ElementType.FIELD, ElementType.METHOD})
@AppliesToProperty(property = "region", value = "east")
@AppliesToBusinessType({"service", "maintenance"})
public @interface EasternService { }
```

含义为区域是 east，且具备 service 或 maintenance 中的任一类型。将 `match` 设为 `AppliesToBusinessType.Match.ALL` 可要求同时具备。不同声明取交集，组合注解可通过 `@AliasFor` 暴露参数。

两种声明都基于 `@Expands`，由 [MetadataSemantics](src/main/java/org/jetlinks/core/metadata/MetadataSemantics.java) 注册结构化编码和合并规则。解析端使用 `MetadataUtils.parseExpands(element)`，模型端通过 `MetadataSemantics.appliesTo(metadata)` 读取 [Applicability](src/main/java/org/jetlinks/core/metadata/Applicability.java)。动态装配使用 `MetadataSemantics.withAppliesTo(metadata, scope)`。远端只需读取 `expands.appliesTo.terms`，无须加载声明类或解析注解名。

适用范围只说明候选条件。来源负责属性白名单、实际归属、权限和动作执行。未知条件不能视为命中。只在公开条件中使用可向模型消费者披露的逻辑属性与值。

## 类型创建语义

`@ObjectCreate` 在无需实例的原命令上声明主动创建当前类型的用途。它组合 `@FunctionSemantics(FunctionKind.action)`，可与领域概念、参数引用和 `@OperationSemantics` 一起使用。动态模型先声明动作用途，再调用 `MetadataSemantics.withObjectCreate`。使用方通过 `MetadataSemantics.isObjectCreate` 识别。该语义本身不授予执行权、自动化资格或幂等保证。

## 设备认证入口

`AuthenticationPrincipal.isPlatformCredentialsOnly()` 默认 false，保留旧调用者的协议鉴权回退。
仅接受平台凭证的入口由服务器配置设为 true，可通过新增的三参数 `create` 工厂传递；原两参数工厂保留。
请求经 Wrapper 包装时通过公共静态访问方法读取约束。该约束不能从设备字段、凭证前缀或签发默认模式推断。
严格入口不得返回未验证身份；不支持平台认证的默认 DeviceRegistry 实现返回空结果。

## 设备凭证签发约束

`CredentialSpec.password` 可通过 `maxUsernameLength`、`maxPasswordLength` 声明用户名和密码的字符长度上限；
用户名上限包含凭证格式前缀。`0` 表示未声明上限，负数由签发端拒绝。该可选契约只描述协议容量，
`CredentialSpec.mode` 对用户名密码与 Token 统一显式选择 `legacy` 或 `compact`，优先于平台签发默认；未声明时使用平台默认。
`CredentialSpec.token` 保留 `format` 和 `length`，长度上限包含格式前缀，`0` 表示未声明，负数非法。
Token 声明数字格式时优先满足格式约束；具体模式的格式支持和安全下限由签发端检查。
实际签发长度仍须满足协议容量与平台安全下限。mode 只影响新签发，已有凭证按自身规则验证。
现有 `TokenSpec`、无参构造和 `CredentialSpec.of(TokenSpec)` 保留原语义。

# 响应式读取

`StorageConfigurable.getConfig/getConfigs` 在需要父级回退时使用调用级自定义 Mono 合并同步读取路径；只读取自身配置时保留 Reactor 原生单层 `flatMap` 标量快路径。异步来源和父级回退继续交由原 Reactor 链处理。`DefaultDeviceOperator` 使用 demand 驱动的 `MonoDeviceProduct` 融合设备产品解析同步热路径，首次合法 `request` 才执行读取并向活动异步源传播取消；`DefaultDeviceOperator`、`DefaultDeviceProductOperator` 使用版本化物模型 Mono 集中版本值转换、缓存检查与命中返回；外层产品/设备物模型 `zip` 仍保留原并行、错误和取消语义。

实现入口为 `src/main/java/org/jetlinks/core/config/MonoConfigRead.java`、`MonoConfigsRead.java`、`src/main/java/org/jetlinks/core/defaults/MonoDeviceProduct.java`、`MonoVersionedMetadata.java` 及原 API 调用点。不缓存配置值、Storage、产品或物模型结果，不改变缓存失效、回源和父级继承规则；自定义操作符只保存查询参数和单一策略对象，不保存跨订阅结果。版本化物模型读取会二次确认缓存对象身份，本地更新按缓存对象后版本的顺序发布，避免并发读取混用新旧快照；正常版本切换保留上游 `ON_COMPLETE`，下游取消仍传播到当前活动源。

## 命令静态声明

`ObjectOperations.resolveCommand(providerId, commandId)` 为一次实例调用选择处理器，供同一次模型检查、命令创建和执行复用。每次订阅重新选择，长期句柄仍通过 `commands()` 获取。

`AbstractCommandSupport.getRegisteredCommandIds` 按处理器的静态元数据筛选已注册的命令 ID，保留可调用的别名，不创建命令实例。依赖参数或调用者的元数据和权限仍在实际调用时解析。

## 执行观测

只读对象指标与注解元数据见 [对象指标与属性元数据](docs/metrics.md)，复用 `MetadataUtils`、组合注解及 `Metrics.observe`，与下方执行过程观测分别承接各自的生命周期。

跨请求合批时，`TraceHolder.batchContext` 仅分离由本地追踪器从根上下文生成的 Span。调用方仍须隔离事务并比较其余上下文。共享查询在公共上下文中使用 `traceBatch` 关联请求，按请求使用 `replay` 恢复信号分发期间的追踪作用域。外部传入或修改过的 OpenTelemetry Context 保留原样。

Monitor 执行观测的 API、SPI、兼容边界与验证入口见 [执行观测说明](docs/monitor-observation.md)。

## 连接指标快照

`DeviceSessionInfo.of` 只读取一次连接明细，`getMetrics()` 在调用端基于收到的 `connections` 按需汇总。
汇总没有独立存储字段，并明确排除 Fastjson/Jackson 序列化；二进制字段编码也只传明细，避免重复传输或保存过时汇总。
字节和消息计数相加；`connectTime` / `latestConnectTime`、`earliestLastCommTime` / `lastCommTime`
分别保留连接建立和最近通信的时间边界。空集合或任一连接缺少快照时汇总为空，可选计数字段缺失时对应汇总为空。
汇总为弱一致快照，不保存已关闭连接的历史，不代表累计重连或故障次数；原 `connectionLifecycle` 保持可用。

确认耗时仅汇总支持确认的连接，平均值按样本数加权；P95 合并固定桶后求估计值，缺少完整分布时为空。
分布采样起点不同则不提供统一起点；多个有确认样本的快照无法判断全局最近一次确认，`ackLastDuration` 为空。
`ConnectionMetricsInfo.aggregate` 支持连接及会话分层汇总，单次遍历，不修改源快照，默认不创建直方图。
该操作只读取内存快照，不增加 I/O、后台任务、追踪 span 或 MBean。

`DeviceSessionManager.getDeviceSessionSnapshot(deviceId)` 为需要读取完整性的调用方提供 `DeviceSessionReadResult`：
会话明细、本次请求节点和失败节点分别返回，成功空会话与失败不混淆。`isComplete()` 仅在已知覆盖且所有请求节点成功时成立；
外部旧实现的默认适配标记覆盖未知。现有 `getDeviceSessionInfo` 保留原有尽力读取语义。
完整性相对于本次已发现的会话服务，不保证服务发现覆盖整个物理集群或多个节点的读取处于同一时刻；
汇总当前值的调用方应先检查完整性，并沿用当前 RPC 超时及取消机制。

只需要统计的调用方使用 `getDeviceSessionStatistics(deviceId)`：节点直接从当前连接读取一次指标，
返回会话数、可用的连接数、会话时间及连接指标，不生成或传输连接身份与地址。
`DeviceSessionStatistics` 使用版本化 `Externalizable`，以位标记省略空值、零值和空直方图桶；
跨节点合并保留确认样本数、总耗时和桶计数，不平均节点的平均值或P95。
请求端报告实际节点覆盖；空节点计数0，缺失能力保持未知，旧管理器默认适配保留原有覆盖语义。
旧节点不支持统计RPC时应报告读取失败，不能静默返回0或把覆盖提升为完整。

# Hex 点位编解码

内置 `hex` codec 将全部可读字节转换成字符串，例如 `00 01 41 A0` 解码为
`"000141a0"`，保留前导零，采用小写且不带 `0x` 前缀或分隔符。长度为动态长度，
编码时接受偶数位的大小写十六进制字符串并还原字节；非法字符或奇数位输入会被拒绝。

`hex` 与其他点位 codec 一样遵循配置的字节布局：读取时先调整布局，再转换成 Hex；
写入时先将 Hex 还原成字节，再调整布局。例如原数据为 `000141a0`、布局为 `CD_AB` 时，
点位值为 `"41a00001"`；写入 `"41a00001"` 时，下发字节为 `00 01 41 A0`。
页面“原数据”保留采集字节顺序，点位解析值以字符串沿既有上报和历史存储链路处理；
关联设备属性时应使用字符串类型。

点位写入时，编码结果短于固定字节布局的宽度，先在末尾补零再调整布局，保证读取和
写入使用相同的字节位置。例如 BCD8 的 `23` 编码为 `23`，在 `AB` 布局下写入 `23 00`，
在 `BA` 布局下写入 `00 23`，两种布局均可读回 `23`。

# ASCII 点位编解码

内置 `ascii` codec 使用 US-ASCII，解析值为字符串，支持动态字节长度。读取时消费全部
可读字节，以首个零字节为字符串结束符，例如 `41 42 43 00 00` 解码为 `"ABC"`，
`41 00 42` 解码为 `"A"`；保留结束符之前的空格，忽略结束符之后的填充。
正文中超过 `0x7F` 的字节及中文等非 ASCII 字符会被拒绝。

编码只输出字符串对应的 ASCII 字节，例如 `"ABC"` 编码为 `41 42 43`；
文本包含 NUL 时拒绝写入，避免值被截断或导致存储失败。
协议头、固定宽度补齐和字节布局调整由调用方负责；解码校验失败不推进缓冲区读索引，
编码校验失败不写入部分数据，缓冲区由调用方释放。

# UInt64 点位编解码

内置 `unsigned_int64` codec 每个值占 8 字节，使用 `BigInteger` 表示
`0` 到 `18446744073709551615`，避免最高位为 1 时被解析为负数。
编码拒绝负数和大于 `2^64-1` 的值，解码要求至少有 8 个可读字节。
`unsigned_int64_array` 支持连续的 8 字节无符号整数；字节布局由调用方调整。

# 枚举类型 JSON 序列化

`EnumType.toJson()` 在未声明选项（`elements == null`）时省略 `elements`，显式空列表保留为 `[]`。
`valueType` 在非 null 时写入，`multi` 始终写入；两者不依赖选项列表，避免配置经过 JSON 或安全序列化后丢失。

# record 对象序列化

默认 record 使用既有 OBJECT 类型码 `0x0e`，由所选对象流编解码；
具体引用数组不能由原 ARRAY codec 精确恢复组件类型时，也使用 OBJECT。
组件类型精确的数组继续使用 `0x0c`。原生对象流仍要求接收方具备对应类和后端适配能力；
JDK 对象流要求 Serializable，FST record 适配属于 common-component。
不保证任意历史 FST/JDK 版本、字段演进、循环对象图或混合后端互通。

`RecordMetadata` 提供可复用的原始组件读取和规范构造器元信息，不调用自定义访问器，
具名模块须开放对应包。显式注册到具体类的 serializer 和跨 classloader 安全转换规则保持优先。
serializer 直接接收调用方的 ObjectInput/ObjectOutput；内部不占用 `0x24/0x25` 扩展码。
引用数组按当前组件 serializer 选择编码，后续注册的组件 serializer 仍能生效；显式数组 serializer 优先。
未知且未注册的类型码明确报错，不静默返回 null。

显式调用`convertToSafelySerializable`默认将record按原始组件名和值转换为Map，
保留null组件且不调用自定义访问器；嵌套组件递归复用已有安全值转换。
显式Jsonable及`addSafelySerializable`声明保持优先。接收方在知道目标Type的边界
使用 FastBeanCopier 的完整 ResolvableType 绑定恢复自身 DTO，包括嵌套集合及泛型数组。
RPC 值转换与公共命令响应转换使用同一完整类型入口；命令显式设置的转换器仍优先。
此入口依赖包含该转换 API 的 hsweb-core 5.0.3-SNAPSHOT 或 5.0.4-SNAPSHOT 产物，须先发布对应维护线的修复，再构建 Core。同名旧 SNAPSHOT 缓存仍可能缺少该 API，平台应统一管理 Core 与 hsweb 的运行版本。
Core 1.3.3-SNAPSHOT 同时被平台 2.20 / 2.21 使用，发布前两条平台管理的 hsweb 维护线都须具备此 API；
仅更新 5.0.3 不能满足仍管理 5.0.4 的平台。
安全 Map 路径不携带 record 类名，不改变普通对象序列化协议；
保留的JDK对象和显式安全类型仍按既有codec处理，不承诺任意对象图均无类依赖。

自有容器和字节块读取拒绝负数长度，按实际读取的数据增长，不根据声明长度预分配大内存。
这不限制合法载荷总量，也不替代原生 FST/JDK 的反序列化安全边界。

# License
Apache-2.0

# 相关链接
[JetLinks 社区版](https://github.com/jetlinks/jetlinks-community)
[hsweb企业级后台管理框架](https://github.com/hs-web/hsweb-framework)
