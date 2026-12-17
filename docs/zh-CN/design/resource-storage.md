# 存储抽取：首个可运行切片（开发分支）

目标是让一个只认识自己资源的模组也能使用库存和自动化，而不要求它实现物品槽、注册渲染器或依赖 BD。这里的模块名与公共 API 是实验接口，不是稳定版发布承诺。

## 目前的边界

- `storage-core` 是 Java 21 子项目，运行时只用 JDK。外部模组可用自己的不可变键（例如“类型、注册名、规范化组件”）和非负 long 数量；相等/哈希只比较精确身份，不含数量。标签和替代物是对候选键的查询，而不是身份。
- `ExactResourcePort<K>` 只暴露精确插入、提取；二者都返回实转量。模拟不能承诺之后一定成功，也不是配方占料。适配器必须绑定权限、交互面和失效条件。
- `LocalResourceStore<K>` 是可独立使用的单存储实现，支持每种数量上限、种类数限制、不可变库存快照与单存储原子编辑。回调拒绝或抛异常，不改变库存；不能跨 tick 持有编辑、不能把此次原子性扩展到外部背包。
- BD 的无序网络在普通插入和规则规划两条真实路径上调用此库。规则路径提取了按精确键计量、试探/回退、先扣后加的账本；网络脏标记、规则和事件仍由原实现负责。为了保持事件可观察行为，**并不声称旧网络的每个监听器只看到最终状态**。
- `StoragePorts.exact(已有授权的 UnifiedStorage)` 调用正常网络方法而非裸表；将旧 insert 的剩余量翻译成实收量，extract 保持实取量。旧代码、扩展、用户内容无须改用这个新入口。

## 对 IStack 系列的决定与迁移界线

本次不应把所有旧接口一刀切搬成“新键”。`IStackKey` 还承担原生堆叠转换、复制、堆叠上限、标签、客户端绘制、NBT、网络流及资源类型分发；库的存储与物流不该承担这些职责，也不该依赖 MC 的 ItemStack 泛型。“用自己的 key 即可”是新调用约定；旧 IStackKey 及其扩展可直接作为 K，存档的类型 ID、未知数据原样保留、联网 codec 均不改。

`IStackHandler` 的固定槽位实现允许同一键占多个槽，按键读代表其中一个槽，并不等于全库总量。KeepZero 的零量键仍占槽，而 RemoveZero 清除该键；模糊提取选择最多的一个变体，不应合并不同组件。有序库存的槽位、槽持有的精确身份及计数、类型/空槽索引与批量移动已迁到库内 IndexedSlots；BD 的 StackHandler 仍保留原调用、堆叠规则、NBT、UI/能力缓存和变更钩子。保零和删除零的无序库存另外使用 SparseResourceStore；零槽保留策略不能被无差别当作只存正数的库存。新规划器不得依赖会换尾移动的内部槽位号作为资源身份。

## 可复核的原始入口

| 合约 | BD 基线 b80ad05b 中的源文件（类名即文件名） |
| --- | --- |
| 永久身份、类型分发、宽松存档和严格联网的区别 | api/storage/key/IStackKey、StackKeyRegistry、ErrorData |
| 固定槽位及旧存档 Stacks/TypedStack | api/storage/handler/impl/StackHandler |
| 保零/删除、换尾索引、按类型/标签检索、时间戳、增量监听 | api/storage/handler/impl/AbstractUnorderedStackHandler |
| 可用量估算、规则循环排除、效果提交时序 | api/dimensionnet/UnifiedStorage、StorageTransaction |
| 空网络、配方/脚本动态规则、权限 | api/dimensionnet/rule、integration/module/kubejs、各面向玩家或能力的入口。库端口不替它们授权。 |
| 非物品端到端扩展入口 | integration/module/mekanism/storage、botania/storage、ars/storage、ifs/storage |

## 验收

- 开发依赖、JiJ 子项目和 additionalRuntimeClasspath 在 BD 的 build.gradle 中分别声明，供发布包和 1.21.1 开发环境使用。禁止据此直接宣布整包加载成功。第三方依赖发布前还应抽查多模组嵌入的 module name / JiJ 坐标与独立发布的坐标一致。
- 核心独立契约：`./gradlew :storage-core:contractTest`。无 Gradle 缓存的机器也可仅用 Java 21 编译 storage-core/src/main/java 与 src/test/java，运行 `com.wintercogs.resourceflow.storage.StorageContractTest`。覆盖长整型上限、不同组件、第三方资源、模拟、撤回、失效编辑、嵌套拒绝，以及 5000 轮与独立参照实现的差异对照。
- 单独验收：真实 BD 工程构建、NeoForge 读取 META-INF/jarjar/metadata.json、历史存档和可选模组键往返、游戏内自动化。普通 JVM 通过不能替代这些步骤。

### 有序库存的对照点

IndexedSlots 在真实 StackHandler 调用中维护固定槽、多槽同键、先补已有栈再填空槽、类型/精确桶的换尾顺序，以及整次操作单次变更通知。EMPTY 哨兵、原有序列化键、普通堆叠上限和读档直设行为由旧 ABI 的适配器处理；RestrictedStackHandler 仍可原样作为有方向的视图。用 10,000 个固定种子操作对照 b80ad05b 有序实现和新适配器的库存方法（测试键/过滤、实际变更与模拟、类型桶、真实槽序及通知），共 347,758 次逐步状态对比；排除了 Minecraft codec/NeoForge 启动，因此不代替游戏验收。一个刻意修正的算术边界：逐槽数量都合法但多槽同变体的总量超过 long 时，模糊匹配用无溢出比较选最多变体，而不是受旧 long 溢出影响。

### 不依赖提供方类的消费试验

只在插件自身内部用库存时，直接传入自己的 K。在不同模组之间传递实际身份时，可选的 ResourceCatalog 向库提供命名空间族、整数版本和确定性的身份载荷，数量仍在键外。构建目录的宿主知道调用者的命名空间，以它建立限域注册回调；回调只能给本命名空间添加路径，回调结束即失效。消费方只看冻结的目录。它不是恶意模组之间的 JVM 安全隔离，也没有假定仅凭字节能判断两个独立实现的语义是否相同。

已登记的版本必须解码并精确回编为原样载荷，才产生可查询的活动键；未安装的族与不支持的版本是“暂不可用”，不会被误作损坏。非法格式、非规范输入以及编解码器自身的异常分开返回，原 envelope 均可留存。外层读档负责字节数限制。它不替代旧 IStackKey 的 NBT/网络格式，也不强迫每个模组落盘采用此示例格式。

本地试验（Java 21）：设置 JAVA_HOME 后运行 `sh storage-core/examples/interop/verify.sh`。A 用私有 ManaVariant 定义资源；B 的独立编译类路径只有库，没有 A，仍可用相等身份插取。C 在没有 A 的独立 JVM 内打开并保存未知库存键，输出与输入逐字节一致；再装回 A，可恢复转运。包含命名空间隔离、重复登记不污染原族、错误版本和损坏载荷测试。这不是实际 NeoForge 加载器/世界存档验证。

无序存储的精确数量、按槽索引、末项补位和零值保留策略在 `SparseResourceStore` 中；BD 的 `KeepZero` / `RemoveZero`、时间戳、模糊/标签索引、订阅以及旧 NBT 仍由原包装层负责。槽编号不是资源身份，移除时可能改变。可信读档/合并使用 `restore`，不服从新的限量，溢出饱和；普通调用走 insert/extract。

### NeoForge 1.21.1 目录宿主（试验）

`resourceflow-neoforge` 是独立的 NeoForge 模组；既不依赖 BD，也不改变旧 IStackKey 的注册流程。外部调用者嵌入 storage-core 与这个桥（物流可另选）。在模组自己的 mod bus 上订阅 `RegisterResourceFamiliesEvent`，只传族的本地路径、版本和 codec；加载完成后，桥从 FML 的实际 ModContainer 取得 modId，再把限域事件**只**派给这个容器。回调后 registrar 失效。活动目录在加载完成后统一只读；目录不代表任何库存的操作权限，也不隔离有能力反射整个 JVM 的恶意模组。

`-PflowGameTest runGameTestServer` 同场检查有各自 mod id 和编译路径的示例 A/B。A 的私有类型不会出现在 B 的编译路径；B 按相等身份搬运 60 亿个单位，本地同名族不相混，过期注册会失败。加 `-PflowWithoutProvider` 让 A 不参与加载，B 应得到不可用但原样保留的身份。示例模组和服务器用例不是玩家包内容。
