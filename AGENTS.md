# AGENTS.md

本文件记录在本仓库长期有效的约定与经验，供后续开发/代理任务直接沿用。按「环境 → 集成规范 → 规划语义 → 界面展示 → 调试 → 流程」组织，先检索目录定位小节再查条目。

## 目录

- 语言 / 强制规则（必须遵守）
- 构建环境（Windows）/ 本地模组依赖（libs/）
- 可选模组集成规范 / 材料来源类扩展（以 ProjectE EMC 为范式）/ ProjectE 兼容要点
- 规划核心语义（PureRecipePlanner）
  - 供料顺序与配方约束 / 「直接兑换」（DirectBuy）约束 / 扩展来源（EMC）报价规则
  - 配方回路处理（拆合配方对）/ 复杂度上限降级（叶子直供重试与预算升级）
- 界面与展示一致性
  - 扩展来源展示 / 材料总览与合成树 / 材质锁（材料变体切换）/ 「仅库存」约束的积累与解除
- 纯测试环境与配置读取 / 调试日志与探针 / 代码与编辑注意事项
- 验证与交付 / 文档同步

## 语言

- 代码注释、文档与提交说明使用中文；与用户对话使用中文。

## 强制规则（必须遵守）

- **规范沉淀**：在后续执行任何任务的全过程中，一旦发现具备长期复用价值的通用规则、操作注意事项、约束要求或标准化流程，必须第一时间补充沉淀到本文件，按既有分类归入对应小节；确实不属于任何既有小节时新建小节。不得只停留在对话、提交说明或代码注释里。
- 沉淀前先检索本文件，确认与既有条目不重复、不冲突；同一约定只保留一处权威表述，其他位置引用该条。
- 用户当次明确提出的要求优先于本文件的缺省约定；若因此偏离缺省约定（例如把「有代价来源缺省关闭」改为默认勾选），必须同步更新文档与相关测试，并在此处记录偏离原因。

## 构建环境（Windows）

- JDK：`F:\迅雷下载\jdk-17.0.2`，构建前设置 `$env:JAVA_HOME="F:\迅雷下载\jdk-17.0.2"`。
- Gradle 用户目录（`C:\Users\<用户>\.gradle`）与外部 JDK 不在沙箱可写范围内，执行 Gradle 必须关闭沙箱（`dangerouslyDisableSandbox`）。
- 已配置国内镜像：`settings.gradle` 的 `pluginManagement` 与 `build.gradle` 的 `repositories` 中优先使用 Aliyun（Maven Central）与 BMCLAPI（Forge Maven），避免 Gradle 插件门户/Forge Maven 长时间卡住。
- Gradle 发行版下载超时时，可用腾讯镜像 `https://mirrors.cloud.tencent.com/gradle/gradle-8.8-bin.zip` 手动下载，放入 `%USERPROFILE%\.gradle\wrapper\dists\gradle-8.8-bin\dl7vupf4psengwqhwktix4v1\`。
- Mojang 原版文件（`piston-data.mojang.com` 极慢）可预置到 `%USERPROFILE%\.gradle\caches\forge_gradle\minecraft_repo\versions\1.20.1\`：`client.jar`、`server.jar`、`client_mappings.txt`、`server_mappings.txt`。项目内 `build/mc-cache/` 只是临时中转目录，可随时删除。

## 本地模组依赖（libs/）

- `libs/` 中的 JAR 会被 `build.gradle` 自动收集为 `compileOnly` 依赖（`modCompileArtifacts`）；新增联动只需把对应版本 JAR 放进 `libs/`。
- `verifyLocalModJars` 会校验关键 JAR，缺包时构建会直接报错并给出期望文件名；先补齐 JAR，不要绕过校验。
- 已放入：`aetherworks-1.20.1-1.1.2.jar`（主源码直接引用，缺它会产生大量 `程序包不存在` 报错）、`ProjectE-1.20.1-PE1.0.1.jar`（仅编译期类型，运行时不打包）。
- ProjectE 源码参考：`F:\迅雷下载\ProjectE-mc1.20.x`；可用 ProjectE 运行实例：`D:\MC\.minecraft\versions\超限征伐\mods`。
- Mixin AP 的 `Cannot find target method ...` 通常是警告而非致命错误；本仓库用 `@Group(min = 1, max = 1)` + `require = 0, expect = 0` 兼容多版本签名。判断是否真正失败，以 `BUILD SUCCESSFUL` / 具体 `错误:` 为准。

## 可选模组集成规范

- 可选模组代码放在 `com.huanghuang.rsintegration.mods.<mod>` 包；在 `RSIntegrationMod` 的通用初始化中用 `ModList.get().isLoaded(ModIds.X)` 守卫，并通过 `Class.forName(...).getMethod("register").invoke(null)` 反射调用注册入口，确保缺少模组时不会加载其类。
- 客户端专属注册入口（如计划界面展示扩展）同样用 `Class.forName(...).getMethod("register").invoke(null)` 反射调用，并包在 `DistExecutor.unsafeRunWhenOn(Dist.CLIENT, ...)` 内；对应类标注 `@OnlyIn(Dist.CLIENT)`，服务端不会加载。
- 模组 ID 统一加到 `util/ModIds.java`；功能总开关加到 `RSIntegrationConfig`（默认开启，带中文注释）。
- 对外预留扩展点时优先复用现有 API（如 `RSICraftingMaterialSources`、`ApiServiceRegistry`），不要在账本/库存主流程里加针对单个模组的特殊分支。
- 需要主流程回调可选模组时，新增与模组无关的通用回调点（参照 `crafting/CraftKnowledgeHooks`）：注册表用 `CopyOnWriteArrayList`，提供 `hasListeners()` 让主流程在无人监听时零开销跳过，逐个监听器 `try/catch` 隔离异常；主流程只负责在语义正确的边界（例如「输入已消耗的已结算产物」）回调，不出现具体模组分支。
- 逐条回调中会积累客户端可见状态（如 EMC 余额）的监听器，接口必须配套 `default` 批次收尾方法（参照 `CraftLeftoverHooks.Listener.onSettlementCompleted`），由主流程在循环结束处统一通知一次；监听器批内只记账不发包，避免逐条网络包刷屏（default 方法保证既有 lambda 监听器与测试不受影响）。
- 可选模组类里不要写只做日志的静态初始化块；日志写在 `register()` 内部。

## 材料来源类扩展（以 ProjectE EMC 为范式）

新增一种材料来源需要同步修改：

1. `api/RSIPlanExtensions.Source`：增加枚举值（放在末尾，避免影响 UI 行序与已有掩码）。
2. `crafting/MaterialSourceSelection`：增加字段、`includes`/`toggle` 分支、`mask()` 位与 `fromMask` 上限（`~((1<<n)-1)`），并保留旧构造重载以免大范围改动。
3. `crafting/RegisteredMaterialSources.switches` 与 `crafting/plan/client/PlanExtensionViewState`：映射新开关。
4. `crafting/ui/CraftingPlanPreferences`：写入/读取 JSON 字段；**有代价的来源（消耗玩家资源）缺省关闭**，其余沿用旧默认值。唯一例外是 ProjectE EMC（`MaterialSourceSelection.defaults()` 安装即启用）：已学习的转化知识本身是玩家主动投入的成本，兑换视为已授权消费；该偏离由 `MaterialSourceSelectionTest.defaultsIncludeEmcOnlyWhenProjecteInstalled` 固化。
5. `crafting/plan/client/PlanPopovers` + `CraftingPlanScreen`：行数/高度/分隔线/按钮位置改为按可见来源数量计算，`(x/总数)` 动态化；未安装模组时隐藏该行。
6. 语言文件 `assets/rs_integration/lang/zh_cn.json`、`en_us.json` 同步新增名称与提示。
7. 测试：掩码往返循环扩到 `2^n`；新来源逻辑单独建测试。

- 采集扩展报价的入口若处于 `enter()` 作用域之外（复验、备料、执行准备等，如 `RevalidationStock`、`ConsumerFrozenPlanning.capture`），必须用 `MaterialSourceSelection.effective(请求偏好)` 合成实际来源；不要写 `current().mask() & request.mask()` 交集——无作用域时 `current()` 返回的缺省值 `ALL` 不含扩展来源，交集会把 EMC 位剥掉，表现为「计划时用 EMC 补料、复验/执行阶段全部判缺料」。有作用域时 `effective` 取交集（外层编排收窄请求）。

实现 `RSICraftingMaterialSources.Source` 的语义约定：

- `snapshot`：只暴露余额可负担的报价（池 ID 与余额严格对应），无价值/无权限物品直接过滤。
- 快照采集运行在服务端主线程且被 GUI 轮询周期性触发（计划界面约 2Hz）：实现里凡先构造 `ItemStack` 再按 `itemTypes` 过滤的遍历，必须先用不可变标识（如 `ItemInfo.getItem()`）过滤再建堆；限定请求物品的采集成本应与请求物品数成正比，而不是与全量知识/库存规模成正比（参照 `ProjectEEmcMaterialSource.offersOf`）。
- `reserve`：只占额度、不动实际资源；同批次 `earlier` 中未提交的份额要计入占用。
- `commit`：重新校验后再扣资源并 `sync` 给客户端；返回的物品必须由账本请求的模板 `copyWithCount` 拆分，保证 `StackKey` 完全一致；只允许按实际取到的数量收费/交付。
- `release`：不得重复返还已提交的资源。

## ProjectE 兼容要点

- `projecte:conversions/*` 在燃料等级之间双向转换（如 4:1 升级与 1:4 降级），递归规划会把它当成可放大回路而触发复杂度上限（`COMPLEXITY_LIMIT`，提示「配方深度、分支或步骤达到安全规划上限」）。默认由 `projecteIgnoreConversionRecipes` 过滤这些配方，只保留 `*_deconstruct` 拆块配方，缺料改由 EMC 材料来源兑换。
- 过滤放在配方入库最前段（`RecursiveRecipePolicy.isExcluded`）；`RecipeIndex` 的磁盘缓存恢复路径也要先判排除，避免旧缓存把配方带回来。改动该开关后需重新加载配方（`/reload`）才会重建索引。
- 转化知识学习走通用回调 `CraftKnowledgeHooks`：只学习「输入已消耗的已结算产物」中带 EMC 价值的物品，并 `syncKnowledgeChange` 给客户端；不要在账本或执行主流程里直接写 ProjectE 分支。

### 余产物卖回换 EMC（CraftLeftoverHooks 范式）

- 剩余产物卖回沿用与 `CraftKnowledgeHooks` 同构的通用回调 `CraftLeftoverHooks`：`AsyncCraftChain.finish` 的 finalSettlement 交付循环里、实物入库之前回调，监听器返回 `true` 表示该堆已被消费（跳过交付），**首个返回 true 即短路**；逐监听器 try/catch 隔离。主流程只做口径判定（`LeftoverSellScope` 纯逻辑：非目标物品 + 执行图中被下游消费的 PRIMARY 产物；图缺失时回退「非目标物品」口径），不出现具体模组分支。
- 卖出必须用 `IEMCProxy.getSellValue`（卖出价），不能用 `getValue`（含耐久/附魔加成会多算）；语义对齐官方 `SlotConsume`：**先学习（`addKnowledge` + `syncKnowledgeChange`）再卖出**，学习失败视为放弃；EMC 直接入 `IKnowledgeProvider` 余额（`setEmc(getEmc().add(...))` + `syncEmc`，与 `ProjectEEmcMaterialSource.commit` 的扣减互为镜像，不实现 star 槽填充）。
- 「自动售出」是**有代价的客户端偏好**（`crafting_plan.json` 的 `autoSellLeftovers`，缺省关闭），随执行请求经 `PlanningPreferences` 下发；手动「卖回EMC」走独立 C2S 包 `ProjecteSellbackPacket`（物品来源=背包 + `CraftStorageEndpoints.resolveDefault` 的存储端点，`StorageRestockSupport.extract` 提取），**只对实际提取到的数量计费**，不可卖的物品原路退回。
- **手动卖回的唯一入口是任务完成聊天消息的可点击「卖回余料」（`/rsi_sellback`），计划界面不设按钮**：计划窗口点击合成即关闭，重开窗口会重新规划（余料被当作库存消耗），托盘上的「卖回EMC」按钮对「执行后卖本单余料」场景基本无效——该按钮已删除（历史教训：不要在计划界面给「执行后」动作放入口）。执行启动时（`tryExecuteCachedCraftingPlan`，条件=自动售出关闭且 `CraftLeftoverHooks.hasListeners()` 且计划有余料）把余料清单登记进 `CraftLeftoverSellbackQueue`（crafting 根包——放 service 会让 AsyncCraftChain 回指 service 层触发类环守卫）；`AsyncCraftChain.finish` 完成消息消费登记并附加可点击「卖回余料」（`ClickEvent.RUN_COMMAND → /rsi_sellback`，命令处理与数据包共用 `ProjecteSellbackPacket.process`）。
- `PlanningPreferences` 网络编码的负数哨兵已扩展：**-3 = 附加 1 字节标志（bit0=escalation、bit1=autoSell）+ 来源掩码**；read 侧必须先判 -3 再按 -2/-1 旧序回退保证旧字节流兼容。autoSell 与 budgetEscalation 一样是请求策略，不计入 `isEmpty()`。
- 执行链上注入策略不要给 `CraftExecutionService.launchGraph/submit` 加参数（调用点分散在 CraftPureExecutionPlanner/ConsumerCraftingRuntime 多处）：`completionWiring` lambda 在 `submitAndAdvance` 之前执行，直接在 lambda 里调 `chain.setAutoSellLeftovers(...)` 是最小改动注入点。

## 规划核心语义（PureRecipePlanner）

### 供料顺序与配方约束

- **材料来源的供料顺序是「库存 → 递归制作 → 扩展来源补缺」**：需求相位顺序为 `MATCHING/SINGLE/COMBINED_STOCK → PRODUCTION → QUOTED_STOCK`。制作路线可行的中间材料先递归合成，扩展来源（EMC）只补制作耗尽后的缺口与无配方叶子，否则中间材料全部被买断、合成树里永远不会出现前置合成子分支（即「拥有前置合成的物品没有制作树」）。生产分支失败回溯后重入 `QUOTED_STOCK` 时不重做制作。
- **玩家显式选定配方（含「仅使用库存」）是硬约束，扩展来源不得供料**：`SearchFrame.hasExplicitRecipeChoice` 命中时跳过扩展来源，制作失败也保持缺料上报，否则合成树里不会出现该物品的制作分支、界面上也没有「来源」可选。持久化保存的偏好配方（`RecipeChoice.Normal`）只是候选排序提示（`preferSavedCandidate`），不是硬约束——制作失败后仍由扩展来源兜底，否则历史选择会让物品永久缺料；本次会话的强制配方（`forcedRecipes`）才是硬约束。

### 「直接兑换」（DirectBuy）约束

- 语义：`RecipeChoice.DirectBuy`（哨兵 `rs_integration:direct_buy`）= **跳过该物品的制作路线，直接按扩展来源（EMC）兑换，库存仍优先**。与「仅使用库存」恰好相反：no_recipe 是「禁制作+禁报价」，direct_buy 是「禁制作+放行报价」。触发场景：物品有制作路线但玩家想直接用 EMC 买（如萤石粉可兑换却总被透石膏簇制作路线抢占——制作优先策略的既定代价，用约束逐物品解除）。
- **接入点必须覆盖全部「可制作」判定**，否则该物品仍会被某条路径拿去制作：①`SearchFrame` 制作相位变体循环（`isNoRecipe(wanted)` 旁加 `isDirectBuy` 分支，**不设 `noRecipeBlocked`**——缺料上报按普通缺料处理，不影响 CYCLE/MISSING 判定）；②`supplyUpperBound`（制作上界探针）；③`coProductSummary`/`canProduceCoProduct`；④`PartialPlanBuilder.choicesFor`（预览树候选清空）；⑤`DeterministicRecipePlanner.definition()`（确定性聚合路径候选装配）；⑥`PurePlanningCoverage`/`PureSupplyProof`（覆盖证明不沿被约束材料向上游延伸）。`hasExplicitRecipeChoice`（禁报价口径）**保持不含 direct_buy**——这正是两种约束的分界。
- **直接兑换必须放行催化需求的报价**：催化输入（`DemandRole.CATALYST`，配方中不消耗、只要求持有，如贤者之石之于转化桌）缺省不参与报价（`!catalyst` 守卫，催化/仅供给优先借库存）；但直接兑换是玩家的显式购买指令，催化材料被约束跳过制作后若报价仍被 `!catalyst` 挡住，会既不能制作也不能购买、永远缺料并连累整分支回滚（实测石头/黑曜石已成功购买但贤者之石失败导致全部回滚）。两处放行：叶子相位 `catalyst && !prefersDirectBuy(ingredient)`、报价相位 `(!catalyst || prefersDirectBuy(ingredient))`。单测 `directBuyAllowsQuotingCatalystDemands` 固化双向语义。
- **直接兑换只在物品确有报价时才跳过制作**：无报价物品（实测转化桌）设直接兑换后被无条件跳过制作 → 既不能做也不能买 → 永久缺料 → 作为链一环拖死整分支，连带能兑换的物品一起回滚显示缺料。全部「跳过制作」判定点（SearchFrame 变体循环、supplyUpperBound、coProductSummary/canProduceCoProduct、PartialPlanBuilder.choicesFor、DeterministicRecipePlanner.definition）都以 `sourceBudget.offersItem(itemId)` 为前提（报价存在才跳过），无报价自动回退正常制作。缓存安全：direct_buy 的定义依赖报价快照而共享缓存键不含报价，definition 对 direct_buy 材料必须绕开共享缓存的读取与写入（`quoteDependent` 守卫，同 dropZeroGain 的缓存纪律）。单测 `directBuyWithoutQuoteFallsBackToCrafting`。
- **回退后的 UI 状态要如实反映「未生效」**：候选面板/详情面板读偏好时，直接兑换已保存但当前计划里该物品仍被制作（节点带步骤 = 回退发生）→ 显示未选中 + 「无 EMC 报价，已回退正常制作」提示（`directBuyInactive`）。偏好保留在文件中，报价出现（如学习转化知识）后自动生效；不要删偏好——那会让报价出现后需要重新设置。
- **诊断注意：失败计划里「A 供料成功却仍报缺料」多半是同分支其他材料失败后的回滚**：`EMC 供料成功[X]` 之后的 `需求失败[X]` 是上游失败级联回滚（账本已撤销），不要误判为报价通路故障；先找分支里第一个无 EMC 日志直接 `需求失败` 的需求，核对其角色（催化被 `!catalyst` 挡报价时无任何 EMC 探针输出）与偏好文件（`crafting_plan.json` 的 `recipeChoices`）。
- **`explicitlyConstrainedShortages` 不得把 direct_buy 计入约束缺料集**：规划器仍会报价，缺料行要能标「EMC 可补」；计入会造成「标了可补却被判约束缺料」的自相矛盾。单测 `PureRecipePlannerTest.directBuySkipsCraftingAndUsesQuotedSupply` 固化（含步骤为空、报价份额、约束集为空三个断言）。
- 客户端入口：候选面板「仅使用库存」卡片下方并列「直接兑换」卡片（`RecipeCandidatePanel`，WARNING 配色区分 ERROR 的仅库存卡片，两者互斥——同一 preferenceKey 只存一个选择）；详情面板供应策略区在 `MaterialSourceSelection.projecteAvailable()` 时才渲染「直接兑换」按钮（无扩展来源时误点等于永久缺料）。顶部条清除行用 `CraftingPlanPreferences.countDirectBuyChoices/clearDirectBuyChoices`，与 no_recipe 的清除入口对称、互不干扰。

### 扩展来源（EMC）报价规则

- 扩展来源（如 EMC）报价不足时，同一槽位的需求不能被拆到多个候选变体上凑数：`useQuotedStock` 先尝试单一候选填满整个槽位，只有单一候选额度不足才允许跨候选拆分；否则物料总览与合成树会把一份需求显示成多种材料。
- 同一配料族（同一 `alternatives` 列表，如配方里四格石头）在扩展来源下必须落在同一个变体上：`quotedOrder` 按单价从低到高排列候选并按 `quotedVariantChoices` 记忆已选变体。按标签原顺序优先买贵的会让余额逐步不足，四个同类槽位各拿一种材料；按最便宜优先时，只要该候选额度够，混合方案能买起的数量单一变体也买得起，从而整族统一。排序结果必须按配料族缓存（`quotedOrderCache`）：任务重入时记忆可能新增，每次重排会让 `quoteCount` 漂移、`quoteCursor / quoteCount` 轮次判断错位（把已试过的候选再试一遍）。

### 配方回路处理（拆合配方对）

- 互为拆合的配方对（`9×钻石 ↔ 1×钻石块`、`4×锭 ↔ 1×块` 等）由 `PureRecipePlanner.SearchFrame.isUnsuppliedUnpacking` 在**展开前**丢弃拆块方向。丢弃需同时满足：①单物品拆块槽位（单输入、`outputCount>1`、非催化、`outputCount>=input.count`）；②压块配方中**存在至少一个自输入配方**（用本材料压块；方块另有非自输入配方不再整体保留——旧规则「每个压块配方都必须有自输入槽」在模组包里几乎必然被兼容配方命中，导致拆合绕圈照旧出现，实测 prefab 压缩石/黑曜石链全部中招）；③方块无实物库存；④本次规划带扩展来源报价，且方块**没有报价或折算后不比直接买内容物更便宜**（`方块单价×input.count >= 内容物单价×outputCount`，即红石 9:1 这类等价换算——比较的是同产出量两种买法的总价，不是单价直接比）。丢弃后不进入递归、不记配方循环失败，直接按缺料/报价上报；否则制作优先策略下每次都会组装出「买内容物→压块→拆块」零收益计划。
- 判定报价必须按**物品 id**（`FrozenMaterialBudget.offersItem`），不能用 `MaterialRef` 身份查 `identities`：配方图的 NBT/标签表示与报价快照的 `StackKey` 可能不同，按身份查会漏判，表现为「EMC 能买到的物品被判缺料」并且合成树缺少子分支。
- `sourceBudget == null`（本次规划没有扩展来源报价）时**一律不丢弃**：无报价路径多为预览/校验/展示图，丢弃会静默改变界面结果；此时回路仍由访问集兜底。方块报价缺单价（`unitCost<=0`）时同样不丢弃。
- 拆块产出多于合成消耗（净放大）时**必须保留**，否则会破坏 `existingTargetSeedAllowsCrossMaterialAmplification` 这类合法种子放大；方块有实物库存或**明显更便宜**的报价时也必须保留（玩家用方块换材料是正常路线）。
- **回路消耗（`cycleConsumption`）必须按压块配方一批的全部自输入格求和**：3×3/2×2 pattern 展开后是 9/4 个独立的单件输入端口（每个 `IngredientRef.count()==1`），只取第一个自输入格的 count 会把 9:1 压块误判成 1:1，于是 `outputCount(9) > cycleConsumption(1)` 恒成立、所有标准拆合对全部落进「净放大保留」静默出口——实测表现为四轮修复（三路径接入同一判定）后 steps 逐字不变且 `拆块判定/拆块保留` 探针零触发。单测 `PureRecipePlannerTest.multiSlotPackingPatternIsCountedAsWholeBatchWhenDroppingUnpacking` 用 9 个单件端口固化该语义（既有测试用单个 `ingredient(gem, 9)` 端口，覆盖不到 pattern 展开形态）。
- **自输入判定的「整槽」口径不适用于拆块丢弃里的标签压块槽**：`SelfAmplifyingRecipePolicy.isSelfInput(IngredientRef, MaterialRef)` 要求整个槽位候选全为该资源（种子放大的既定语义，勿改）；但压块配方输入是标签槽（如 prefab 压缩石的 15 变体石头标签含 minecraft:stone）时会漏判成「均非自输入」→ 拆块保留 → 制作优先组装出「买 9 石头→压块→拆块」绕圈。`dropZeroGainUnpacking` 对标签槽的补充判定：槽位候选**包含**本材料且本材料是该槽位可购买变体中报价最低的（规划器按报价选变体压块，`wantedIsCheapestQuotedVariant`）才计入 `cycleConsumption`；同槽有更便宜的兄弟变体时「买便宜变体→压块→拆块」是合法跨变体放大，必须保留拆块。单测 `tagSlotPackingDropsUnpackingWhenWantedIsCheapestQuotedVariant` / `cheaperSiblingKeepsUnpackingAsCrossVariantAmplification` 固化双向语义。
- **判定函数的每个出口都必须有探针，否则「零触发」无法区分「没被调用」与「静默保留」**：`dropZeroGainUnpacking` 现在在每个分支出口都打 `拆块入口/拆块保留/拆块判定` 探针（含标签槽、无压块配方、非自输入压块、净放大等静默早退）；新增早退分支时必须同步补探针。
- 旧的 `isZeroGainResolvingCycle` 只在递归中按访问集截断，新规则与之互补：新规则负责「开始循环前终止」，旧规则兜底更复杂的多步回路。
- **失败计划的预览树必须与主搜索共用拆块判定**：`UNRESOLVABLE` 时合成树由 `PureRecipePlanner.PartialPlanBuilder` 单独构建（且其步数 ≥ 搜索结果时会整体替换展示步骤），它不经过主搜索的候选过滤——只改 `SearchFrame.isUnsuppliedUnpacking` 会出现「探针显示拆块已丢弃、界面绕圈依旧」的割裂。现在判定抽成静态 `dropZeroGainUnpacking(candidate, wanted, packerLookup, packedStock, budget)`，两端注入各自的候选查询/方块库存/报价快照（预览构建器构造时传入 `sources`）。
- **确定性聚合规划器是第三条规划路径，拆块过滤必须三条路径同源**：`PureRecipePlanner` 内实际有三个规划引擎——①`SearchFrame` 主搜索（候选收集处过滤）；②`PartialPlanBuilder` 失败预览树（`choicesFor` 处过滤）；③`DeterministicRecipePlanner` 确定性聚合/持久任务队列（在 `CompilationCache.definition()` 候选装配处过滤）。路径③的步骤直接回放进 `steps`（`SearchFrame` 的 `EventEntry/segment.steps()` 回放循环），完全绕过前两处的候选收集——实测症状：`规划结果 status=SUCCESS` 的 steps 里出现成对零收益（钻石×16+钻石块×16、永恒燃料块+拆块、prefab 压缩石链），同时 `wanted=` 探针零触发。接入方式：`Search.sourceBudget` 冻结后同步给 `compilationCache.sourceBudget`，`RouteSearch` 的 trial 缓存副本也要复制该字段；packedStock 用 `CompilationCache.packedStockAcross`（按物品族汇总实时库存视图）。缓存安全约束：拆块判定依赖报价快照（每请求固定，可入缓存）与方块库存（会变化），命中丢弃的定义**不得**进入跨请求共享缓存 `SHARED_DEFINITIONS`（本地每请求缓存可接受首见快照语义），否则别的请求会把「方块有货可拆」的合法路线永久丢掉。判定实现已抽到独立类 `UnpackingCyclePolicy`（消除 DeterministicRecipePlanner → PureRecipePlanner 的类环）。
- 探针诊断注意：`拆块判定/拆块保留` 探针零触发时，先确认绕圈出自主搜索、预览树还是确定性聚合路径（后者在 `definition()` 处过滤），再确认判定是否在**无探针的静默早退出口**保留了候选（历史教训：`cycleConsumption` 取首格时净放大出口零探针静默保留，被误诊为「路径③没走到判定」）；「`拆块入口` 有输出而后续无任何 `拆块判定/拆块保留`」才是判定没走到终点的信号。

### 复杂度上限降级（叶子直供重试与预算升级）

- 规划返回 `STEP_LIMIT`/`SEARCH_LIMIT`（对应提示「配方深度、分支或步骤达到安全规划上限」）且本次规划带扩展来源报价时，`PureRecipePlanner.resolveInScope` 会用「叶子直供」降级模式自动重试一次（`runSearchAttempt(..., leafFallback=true)`），而不是把「无法确认材料是否充足」的死页抛给玩家。降级模式跳过全部递归制作（`Search.leafFallback` 使所有需求在 PRODUCTION 相位走叶子短路），按「库存 → 扩展报价 → 缺料上报」处理；不可达的深层制作路线被放弃，合成树由报价叶子顶替。
- **规划预算升级开关**（`PlanningPreferences.budgetEscalation`，客户端偏好 `crafting_plan.json` 默认开启，计划界面顶部条「规划预算」可切）：撞限后先用放大预算（状态/失败缓存 ×8 封顶到 `ConfigDefaults` 上限、时间独立 60s）完整重试一次，仍撞限才维持叶子直供降级。注意：①瓶颈通常是 `craftingPurePlanningTimeoutMs`（默认 1500ms）而非状态数——时间先耗尽，只调状态数无效；②升级重试使用独立时间预算，不与原 deadline 叠加；③`PlanningPreferences` 网络编码的负数哨兵已扩展到 `-2`（携带 escalation），read 侧必须先判 `-2` 再按 `-1` 走来源掩码；④escalation 不计入 `isEmpty()`（它是请求策略不是偏好内容，计入会破坏「缺省偏好保留显式配方」的缓存共享测试）。
- **升级重试必须在 planner 内部（撞限分支）做**：planner 撞限后先降级重试，降级后返回的 status 是 UNRESOLVABLE（缺料）而非撞限状态——若升级逻辑放在外层按「返回 status 撞限」触发，永远等不到触发条件（用户实报：开关开着却没有升级重试）。正确位置是 `PureRecipePlanner.resolveInScope` 的撞限分支：escalation 开启 → 升级重试（leafFallback=false）→ 仍撞限 → 降级重试（leafFallback=true）。
- **带扩展来源报价的失败也要构建预览树**：`resolveInScope` 预览构建条件曾含 `sources.isEmpty()`，导致带 EMC 报价的 UNRESOLVABLE 不建树（`nodes=0`），界面合成树只剩孤零零的根节点、看不到缺料是哪一环（用户实报「只有他自己没有子分支」）。该条件已移除；预览树是纯库存视角，EMC 可买的配料在树中显示为缺料叶子属预期表达。
- 降级模式**不解除显式配方约束**：`hasExplicitRecipeChoice`（仅使用库存 / 本次会话强制配方）命中的需求在降级模式下仍然不上报价，保持缺料上报，由玩家通过详情面板的「忘记偏好」解除后重算（入口见「界面与展示一致性」）。叶子需求的缺料出口统一走 `SearchFrame.failLeafDemand`（先共产物延后、再 `recordFailure`），使缺料定位指向实际失败的叶子而不是根需求。
- 诊断注意：叶子路径也会经 `deferForCoProduct → coProductSummary` 计费搜索状态（`chargeSearchState`），构造「正常模式必然失败、降级模式必然成功」的测试场景时预算要同时覆盖两者的状态消耗；不要只按帧推送次数推算。

## 界面与展示一致性

### 扩展来源展示

- 计划界面扩展（`RSIPlanExtensions.Provider`）只读取计划已确认的数据（`sourceAllocations`、`initialMaterials`），不要在前端重新计算库存或来源，否则会与规划结果不一致。
- `Decoration.summaryLines` 顶部扩展条最多显示 2 行：汇总结论放这里，逐条明细放 `Decoration.materials` 的悬停提示。
- `PlanResponse.Availability.available()` 已包含扩展材料来源分配的数量（`PlanMaterialSummary.buildGraphNetMaterials` 把 `extensionAmounts` 计入 `available`），因此它无法区分实物与外部来源；需要区分时另加展示（扩展摘要 + 材料悬停提示），不要修改该字段既有含义。
- 外部供给（EMC 等）必须有显式标识：`PlanMaterialTable` 对 `externalAmount > 0` 的缺少/库存行在右上角绘制 `tag_emc` 数量徽标，悬停显示 `tt_external_supply`（「其中 X 由扩展材料来源（EMC）兑换」）。`external` 数额随 Cell 记录传递；新增行类型时若该行数量含外部供给份额，须同样传入并标识，否则「库存完全没有的行」会被误读成要消耗实物库存。

### 材料总览与合成树

- 材料总览的行键与树节点键都应归属到实际供料变体：账单分配（initial/extensionAmounts）本就按供料变体记账，`PlanGraphProjection.Projection` 会把「已分配根的 display」与「同端口已分配时的未分配余量 display」统一为供料变体（否则同一份需求被拆成两个键，表现为 available 漏掉 EMC 供给、missing 虚高）；客户端 `PlanMaterialTable` 行显示再以 `nodeFor`（精确键 → 同物品 → 配料可接受）命中节点的 `lockedMaterial`/`displayStack` 兜底，`CraftingPlanScreen.centerOnKey` 用 `PlanTreeModel.findBestMatch`。新增「材料行 → 步骤」的跳转时不要只做 `map.get(key)`，否则界面表现为「点击缺少材料没有任何反应」。
- 材料行跳转与点击定位的树节点回退必须同源：`PlanMaterialTable.nodeFor` 的候选集合按 DFS 先序收集（`collectPreorder`），与 `PlanTreeModel.findBestMatch` 的遍历顺序一致；不要用 `HashMap.values()` 这类无稳定顺序的集合做回退遍历，否则两次回退可能命中不同节点。
- **材料总览的「库存」只统计实物，「消耗」显示完整需求量**：从 `available` 扣减外部来源分配（如 EMC）时，分配按供料变体记账，回退顺序为「精确键 → 需求侧该物品唯一键时按物品聚合 → 多键同物品无法安全归属则不扣减」（宁可不扣也不能把别的键扣空）。行「消耗」列显示该物品被计划消耗的完整数量（`value.needed()`，含 EMC 兑换份额）——来源由右上角 EMC 徽标区分，不要改回 `min(needed, physical)` 的实物口径（旧口径让全 EMC 供料行显示「消耗 0」，用户实报误读为没消耗）；「库存」列仍只显示实物。精确键归属失败且同物品有多个需求键时，徽标标物品级外部供给、「库存」显示未知（`-1` → "—"）。
- **失败计划的缺料行同样只统计实物，实时库存 watch 不得用扩展来源报价折算「可用」**：`PreviewInventorySyncManager` 的 watch 对「规划时已判缺料」的行（`PreviewInventoryModel.missingAtPreview`，MISSING_INPUTS 计划也满足 `supportsLiveInventory`）不得向扩展来源询价并把报价并入行 `available`——规划器可能因「仅使用库存」等约束拒绝了这些供料，watch 再报出来会把缺料行显示成有库存（实测石头挂约束后缺 8 显示成库存 8、缺料提示被报价盖掉；同物品两处需求 4+4 的缺口被 EMC 报价整段填充）。watch 的询价只保留两类：已确认的外部分配对账（`plannedExternal`），以及「规划时已满足、之后实物掉落」的缺口（驱动 QUOTE_CHANGED 重算提示，`nativePreviewStartsQuotingOnlyWhenAnInventoryEventShowsAShortage` 固化）。单测 `failedPlanShortagesAreNotQuotedIntoAvailableRows` 固化失败计划缺料行不报价。
- **规划器缺料键与展示行键差一个 NBT tag 时，同物品缺料不得拆成两行**：`previewShortages` 用规划器 MaterialRef 代表堆（无 NBT）做键，`traceDemand`/展示步骤输入堆可能带 tag（模组包 KubeJS 严格 NBT 配料），`buildTraceNetMaterials` 的严格变体分支按带 tag 键单独成行——同一缺口出现在两行（实测转化桌失败计划石头「缺 8」与「缺 4」并列）。`PlanMaterialSummary.summarize` 合并 resolverShortages 时按「精确键 → 同物品唯一展示行 → 多行同物品保持独立」回退（与材料总览扣减外部份额的归属风格同源，宁可不合并也不能把别的变体算进来）。单测 `resolverShortageMergesIntoTheOnlySameItemRowWhenKeysDifferByTag` 固化。
- **失败计划下，neededCounts 步骤重放的「族标签槽代表变体行」要被缺料行折叠**：步骤重放（`matchAndConsume` 无库存回退）会把族标签槽落到标签序首的变体（实测石头族槽位落到 goety:highrock 4），而规划器缺料把同一槽位记在锁定的代表（minecraft:stone 8，含根槽位 4 + 合成表 4）名下——界面出现「缺 8」与「缺 4」两行且总量虚高（12 > 真实 8）。`summarize` 在 resolverShortages 非空（失败计划）时按「行配料接受缺料代表堆 + 纯缺料行（available=0 且 missing≥needed）+ needed≤缺料余额」折叠重复行，任一条件不满足保守保留。诊断手段：`summarize` 的 `账单装配` 探针（SupplyDebugLog 开启时输出 traceDemand/net/缺料/展示四张中间表，键格式 `物品id|tag`）。单测 `resolverShortageFoldsVariantReplayRowOfTheSameIngredientSlot` 固化。
- **失败计划的缺料行可标注「EMC 可补」，但显式约束挡住的缺料不得标注**：失败计划（MISSING_INPUTS，`missingGraphView` 路径）在 `CraftPlanningApplicationService.withEmcCoverageHint` 中按报价与余额（`planningSnapshot.extensionStock().budget().take`）折算每行可兑换数量，以带 extensionId 的伪边（consumerNodeId=-1，只供 `visitExtensionAllocations` 读徽标，不参与树/校验）注入失败图。约束判定用 `PurePlanGraphAdapter.explicitlyConstrainedShortages`（与求解器 `hasExplicitRecipeChoice` 同口径：任一候选变体被「仅使用库存」/强制配方约束即整个需求被拒）——约束缺料标注可补会与缺料判定自相矛盾。单测 `constrainedShortagesAreIdentifiedForCoverageHints`（位于 noRecipeChoiceStillBlocksQuotedFallback 内）。
- 叶子节点（库存/EMC 供料，`step == null`）本身没有配方候选，`CraftingPlanScreen.ensureLeafRecipeOptions` 会从客户端配方表按产物补齐 `recipeOptions`，这样才能在详情面板里选「改用该配方合成」；补齐必须写在原始树节点上（`RecipeCandidateRules.canSelect` 校验的是树节点的 `optionsFor`）。

### 材质锁（材料变体切换）

- 材料变体切换靠 `MaterialLocks.key`（配方 + 候选指纹）匹配；客户端恢复候选（`JeiSubtreeBuilder`）与服务端提取配料（`RecipeIngredients`/递归提取）可能得到不同列表，锁会被**静默忽略**，界面表现为「选了材质却没有任何变化、也没有报错」。收窄入口一律走 `MaterialLocks.narrowIngredients`（指纹命中优先、未命中槽位一律按值回退收窄），不要只调用单条 `narrow`。
- `narrowIngredients` 的值回退必须覆盖**部分命中**的场景：指纹命中的槽位收窄、未命中的槽位保持多候选，会让同一配料族变成「锁定变体 + 自由候选」混合——规划按库存把多种变体分给其余槽位，合成树表现为「切换材质后一份需求拆成多个不同变体」（用户实报：4 个相同材料切成 4 个不同变体）。值回退对已命中槽位幂等，且只作用于接受该材质的槽位，不误伤其他配料族。
- **跨配方同指纹联动**：`MaterialLocks.key` 的哈希部分不含配方 id，同一配料族（如递归链各层级的 `forge:stone`）跨配方指纹相同。`narrow`/`narrowIngredients` 在精确键未命中时按 `#指纹` 结尾联动收窄（本配方无专属锁时走 `narrowByLinkedFingerprint` 静默联动），使上下游配料族保持一致；同指纹被锁定为不同值视为歧义放弃联动。否则下游配方用锁定材质、上游配方用库存里其他变体，转化桌（依赖转化台）表现为「上游高岭石、下游石头缺料」的割裂。
- 同一配料槽位的需求可能被拆成多行（物品栏/存储网络/EMC 各供一部分），这些行必须共用同一个材料锁键。`JeiSubtreeBuilder.matchPort` 会优先匹配未占用的槽位、再回退到已匹配槽位；新增「一行 ↔ 一槽位」的匹配逻辑时不要用「一槽位只能匹配一次」，否则第 2 行起没有候选，表现为「有些材质能切、有些不能切」。
- 材质锁与「仅使用库存」的组合语义：锁定的材质若挂有 `NoRecipe` 硬约束，`hasExplicitRecipeChoice` 会同时禁止制作与 EMC 供料，表现为「该变体 EMC 明明可兑换却提示缺料」——这是硬约束的既定语义，不是缺陷；解法是详情面板「忘记偏好」解除该物品约束后重算。
- 锁定材质缺料时，树节点的供料变体（`displayStack`）仍是旧变体：`JeiSubtreeBuilder` 的 `lockedMaterial` 判定只要求「配料接受锁定材质」（`ing.test`），不要求与 `displayStack` 同物品——否则详情面板材料、变体行高亮都不随切换更新（用户实报：切换为石头后详情仍显示高岭石）。同时 `forgetRecipePreference` 必须**同时解除锁定材质物品**的偏好键（draft 的 recipeChoices + forced map），因为树节点键来自供料变体，「恢复默认」只清节点键会漏掉锁定材质上的 `NoRecipe`，表现为「无法重新设置该材质的材料来源」。
- **持久化材质偏好必须合并进规划锁（规划与确认两端同源）**：`CraftPlanningApplicationService.tryBuildPlan` 用 `withIngredientChoices` 把 `preferences.ingredientChoices()` 合并进 `materialLocks`（会话锁优先）。执行阶段（`ConsumerCraftingRuntime`）早已合并而规划阶段不合并，会导致重开界面后规划层不再收窄——账单/树按标签自由供料显示旧变体，与详情的锁定材质不一致（用户实报：默认缺失提示高岭石、详情石头）。**确认入口（`findValidatedExecutionPlan`）也必须做同样合并**：预览缓存键带的是合并后的锁，确认只带客户端原始锁会让键比对必失败，表现为「任何计划点合成都报无法执行这份计划」（日志特征：`Rejected confirmed preview reason=preview-missing-or-key-mismatch` 且 `Planning summary` 缺失或材质锁计数不一致）——这是合并修复只改规划端漏掉确认端的真实回归。
- **哨兵策略偏好必须按配料槽全变体键读写（防键拆分遮蔽）**：「仅库存」/「直接兑换」是槽位级语义——`hasExplicitRecipeChoice` 对槽位任一变体挂硬约束即整槽被拒。失败预览树的族槽位节点以显示变体为键（如 goety:highrock），只写节点键会留下「需求侧本体（minecraft:stone）上的历史仅库存」继续遮蔽：UI 显示直接兑换已选、规划器却按仅库存拒绝（用户实报「石头确实设置了直接兑换却缺4」）。`RecipeCandidatePanel` 的保存/取消/恢复默认与嵌入草稿（`draftPreferences`）一律走 `slotChoiceKeys()`（节点键 + `materialOptions` 全变体物品键）；读取（`effectiveChoice`）也按同口径解析真实生效的选择；`Normal` 配方偏好仍只写节点键，不外溢。

### 「仅库存」约束的积累与解除

- **「仅库存」（`rs_integration:no_recipe`）约束会在偏好文件里长期积累**（用户历次测试误点 coal/obsidian/redstone 等都挂上了 no_recipe），逐级禁用整条制作链的 EMC 补料，表现为「规划快速返回 UNRESOLVABLE（states 极少）且与预算无关」。排查入口：读玩家实例的 `crafting_plan.json` 的 `recipeChoices` 里 `rs_integration:no_recipe` 值。诊断时若 `Planning summary` 缺失（只有 outcome 行）说明结果缓存复用，偏好未变化。
- 解除入口有两个：顶部条「仅库存约束 → 清除全部」（`CraftingPlanPreferences.clearNoRecipeChoices` + 强制重算，按钮按当前约束数量显隐）与详情子页顶部的「恢复默认」按钮（`PlanDetailsPanel.renderDetailSubpage`，与「返回步骤」并排，复用 `recipes.forgetCurrentPreference → forgetRecipePreference`：清 `selectedPath` 分支 + 移除 forced 键 + 强制重算）。计划失败页（`showPreviewFailure`）下后者是解除该物品全部配方约束的唯一入口；**材料变体页也要有该按钮**（切换材质时若目标变体挂着「仅使用库存」约束，这是唯一解除处）；嵌入候选面板（`RecipeCandidatePanel.layoutEmbedded`）不要重复渲染底部按钮，避免被当成重复功能。

## 纯测试环境与配置读取

- 纯测试进程没有 FML 启动器，`ModList.get()` 返回 `null`：所有「模组是否安装」的判断要么写成 `ModList.get() != null && ...`，要么集中到单一入口（如 `MaterialSourceSelection.projecteAvailable()`）。
- `ForgeConfigSpec` 的 `ConfigValue.get()` 在配置未加载时会抛异常：把配置读取放在模组存在性判断之后用 `&&` 短路，保证未安装模组（含测试环境）时完全不触碰配置。注意 `ENABLE_PROJECTE`、`ENABLE_AUTO_CRAFTING` 等开关定义在 **COMMON_SPEC** 上，而多数测试类只加载 SERVER_SPEC。
- 测试类需要读 COMMON_SPEC 开关时，先记 `COMMON_SPEC.isLoaded()`，未加载才 `correct`+`setConfig`，并在 finally 里**按加载前状态条件恢复**；无条件 `setConfig(null)` 会卸载先行测试类留下的 COMMON 配置，使只加载 SERVER_SPEC 却读 COMMON 开关的类（如 `TypedSelfAmplificationTest` 读 `ENABLE_AUTO_CRAFTING`）连锁失败（参照 `RecipeIndexBuildSessionTest` 的条件恢复模式）。
- 需要单测的分支（前缀过滤、默认值推导等）抽成只依赖参数、不读配置也不查 `ModList` 的静态方法（参照 `RecursiveRecipePolicy.isProjecteConversion(ResourceLocation)`），环境守卫留在调用外层。
- 默认值不要散落在多个入口：材料来源默认组合统一由 `MaterialSourceSelection.defaults()` 给出，读取偏好的入口一律走它。

## 调试日志与探针

- 供给链路探针统一走 `util/SupplyDebugLog`：**默认关闭**，启动参数 `-Drsi.debug.supply=true` 开启（玩家默认日志只保留 `[RSI-plan]` 摘要行）。默认开启会把 latest.log 刷到数百 MB（实测 3 秒 6966 行、877MB），不要改回默认开。
- 搜索回溯路径上的高频探针（需求候选库存/制作相位/需求失败/EMC 匹配·组合·成功）用 `SupplyDebugLog.logSampled(key, ...)`：同一 key 500ms 内只输出一次；key 要带需求标识与配料候选，不同需求互不抑制。每次规划只走一遍的入口探针（tryBuildPlan/路由/快照）用普通 `log`。
- **GUI 周期刷新（约 2Hz）触发的快照心跳探针必须用 `SupplyDebugLog.logHeartbeat`（5s 窗口）**：500ms 窗口挡不住 2Hz 刷新，实测 EMC 快照/来源快照每秒刷 2 行；这类探针只反映「采集仍在发生」，慢窗口不损失诊断信息。EMC 快照 key 按知识规模+余额取，余额变化（执行期扣减）时新 key 会立即放行，不影响故障定位。
- 排查供给问题时先确认玩家实例已替换带探针的 jar 并以该参数启动；日志中文在 PowerShell 管道里可能乱码，统计行形态时优先按 ASCII 子串（`recipe=|outcome=|MaterialRef[`）过滤。latest.log 是 **GBK 编码**且被运行中的游戏进程独占：Grep 工具按 UTF-8 匹配不到中文探针，须用 PowerShell `[System.IO.FileStream]` 以 `FileShare.ReadWrite` 共享读 + `[System.Text.Encoding]::GetEncoding(936)` 解码后按中文 SimpleMatch 检索。

## 代码与编辑注意事项

- Java 中函数式接口变量不能像函数一样直接调用：`Consumer<T> publish` 必须写 `publish.accept(value)`，不能写 `publish(value)`。
- 本仓库部分历史文件存在仅 `CR` 的换行（同一逻辑行被 `CR` 拆开），多行 `old_string` 精确匹配会失败：改用单行子串替换，或先按字节统计 `CRLF/CR/LF` 确认换行符后再编辑。
- 引用只在单端存在的类（`@OnlyIn`）前先确认加载侧，避免把客户端类型写进通用代码路径。
- `PureRecipePlannerTest.failureTraceKeepsDepthThenLengthPriorityIncludingEqualLengthTies` 用反射按参数个数实例化 `PureRecipePlanner.Search`：给 `Search` 构造器增删参数时必须同步更新该测试的 `newInstance(...)` 实参列表，否则表现为反射 `IllegalArgumentException` 导致测试失败。
- Windows 命令行过长时用 javac/java 的 `@argfile`，argfile 内路径使用正斜杠（反斜杠会被当作转义）。
- `tryBuildPlanWithSources` 的 `forcedRecipes` 参数在部分调用链（如后台预览重放 lambda）为 **null**，新增消费方必须判空（实测 NPE 导致「规划过程中发生内部错误」：`explicitlyConstrainedShortages` 直接 `isEmpty()`）。

## 验证与交付

- **部署 jar 前必须确认游戏未运行**：游戏运行中 Forge 锁定 mods 里的 jar，此时 `Copy-Item -Force` 覆盖会让运行中的游戏在后续首次加载类时抛 `NoClassDefFoundError`（实测退存档时崩溃），且覆盖可能静默失败、目标文件消失。部署前先查 java 进程或目标 jar 是否被锁定；游戏运行中只构建不部署，等玩家退出后再复制。
- 建议验证顺序：先 `.\gradlew.bat compileJava --console=plain` 拿最快编译反馈，再定向 `.\gradlew.bat test --tests "全限定类名"`，最后 `.\gradlew.bat build -x test` 出包；Gradle 输出用 `Select-String` 只筛 `FAILED|BUILD|错误:|error:` 等关键行。
- 以 `BUILD SUCCESSFUL` 和 `verifyReleaseJar` 通过作为构建结论，不要只看命令退出码或末尾一行。产物为 `build/libs/rs_integration-<版本>.jar`；`verifyReleaseJar` 必须通过（发布包中不能出现第三方模组类）。
- 新增测试放在 `src/test/java` 对应包下，需要 Minecraft 环境时继承 `testutil/BootstrapTest`。
- 若全量编译被与本改动无关的缺失 JAR 阻断，可先用临时 init script 导出 `sourceSets.main.compileClasspath`，再用 `javac -proc:none -sourcepath src/main/java` 单独验证改动类；不要为此修改源码。
- 编译产物与测试结果位于 `build/`，不要提交。
- 未经用户明确要求，不执行 `git commit`/`git push`；任务结束时说明「未提交，如需提交请告知」。
- **分支同步方向必须先与用户确认**：`official` 是上游仓库分支、`master` 承载本地功能提交。同步上游改动用 `git rebase official master`（只重放 master 上的少量本地提交，official 历史保持不动）；千万不要把 `git log master..official` 的几十个上游提交 rebase 到 master 上——上游的架构压缩类重构（如 p0–p6 的 -8200 行 UI 压缩）与本地功能改动会在同一批文件上反复冲突，52 个提交逐个重放不可行。执行 `git rebase` 前先 `git merge-base` 确认两侧各自领先的提交数量，数量悬殊时与用户核对方向。
- **rebase 冲突解决原则（上游重构 × 本地功能）**：本地提交重放到重构后的代码上时，每个冲突块取「官方（ours）的代码结构 + 本地（theirs）的功能语义」——保留官方的压缩/抽取后的方法签名与调用形态，把本分支新增的字段、分支、按钮、测试断言语义移植进去；同名方法两侧都改过时先 `git diff --no-index` 对比两侧版本，仅移植语义差异（如「忘记偏好需同时清锁定材质键」「报价供给场景不放 COAL」），格式化差异一律取官方侧。
- **rebase 后的编译锚点**：反射实例化内部类的测试（`PureRecipePlannerTest` 反射构造 `Search`）按合并后构造器的真实参数个数修参；测试辅助方法（`minecraftMaterial/ingredient/recipe` 等）若只存在于本地提交，需以官方已有别名（`mc/req/rec`）补齐适配层；上游测试的 `View`/`OrderControls`/`Snapshot` 等记录构造调用需按合并后的新参数个数（本地新增字段）逐一补参。
- **功能语义类测试断言以本地分支为准**：上游测试对旧行为的断言（如「报价出现即消耗报价」「externalSupply 场景放 COAL」）与本地制作优先/报价供给语义冲突时，按本地语义改断言与测试前置数据（不放 COAL、`expectedSteps` 传完整制作链、`quotedQuantities` 期望空 Map），流程结构差异导致的调用计数验证放宽为 `atLeastOnce()`。

## 文档同步

- 用户可见功能、配置键或界面变化时，同步更新：`docs/guide/README.md`（英）与 `README_zh.md`（中）的兼容表/功能说明、`docs/config/plan-ui.md`（涉及计划界面与偏好字段时）。
- 新增配置项写清默认值、作用域（config / serverconfig / client）以及是否需要重启。
