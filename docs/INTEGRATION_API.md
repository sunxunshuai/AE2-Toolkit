# AE2 Toolkit (`ae2toolkit`) 开放接口文档 / Open Integration & Developer API Guide

<p align="center">
  <a href="#中文接口文档">🇨🇳 中文接口文档</a> ·
  <a href="#english-api-documentation">🇺🇸 English API Documentation</a> ·
  <a href="../README.md">🏠 返回主页 / Back to README</a>
</p>

---

## 中文接口文档

本文档面向 **模组开发者**、**整合包作者** 与 **KubeJS / 数据包作者**，详细介绍如何利用 AE2 Toolkit（`ae2toolkit`）的全部开放接口，将自定义多方块、参数化机器、合法替换白名单、3D 预览外观、建造/拆除权限钩子、无线 AE 自动连网、诊断详情页及自定义合成卡单规则无缝接入游戏。

### 目录（中文）
1. [零代码接入：数据驱动 JSON 蓝图（数据包 / KubeJS / 模组内置）](#一零代码接入数据驱动-json-蓝图)
2. [Java API 接入准备（Gradle 与可选依赖隔离）](#二java-api-接入准备)
3. [Java API 全量扩展点参考（13 项开放能力）](#三java-api-全量扩展点参考)
   - [3.1 注册静态多方块 (`registerMultiblock` / `MultiblockDefinition`)](#31-注册静态多方块)
   - [3.2 注册动态蓝图提供器 (`registerMultiblockProvider`)](#32-注册动态蓝图提供器)
   - [3.3 注册参数化可配置多方块 (`registerConfigurableMultiblock`)](#33-注册参数化可配置多方块)
   - [3.4 注册合法方块替换白名单 (`registerReplacementPaletteProvider`)](#34-注册合法方块替换白名单)
   - [3.5 自定义 3D 预览外观 (`registerBlockStatePreviewTransformer` / `registerPreviewBlockOverride`)](#35-自定义-3d-预览外观)
   - [3.6 建造前置校验拦截 (`registerPreBuildValidator`)](#36-建造前置校验拦截)
   - [3.7 建造必需工具 / 工具库规则 (`registerRequiredToolRule` / `registerRequiredItem`)](#37-建造必需工具规则)
   - [3.8 无线 AE 自动连网处理器 (`registerWirelessAutoConnectHandler`)](#38-无线-ae-自动连网处理器)
   - [3.9 建造完成后置回调 (`registerPostBuildHook`)](#39-建造完成后置回调)
   - [3.10 一键拆除前置拦截与后置回调 (`registerDismantleHook`)](#310-一键拆除前置与后置钩子)
   - [3.11 只读蓝图目录查询 (`getAllBlueprints` / `findBlueprint` / `resolveBlueprint`)](#311-只读蓝图目录查询)
   - [3.12 接入 ME 诊断仪与 Jade (`registerMultiblockDiagnosticProvider` / `registerMachineDetailContributor`)](#312-接入-me-诊断仪与-jade)
   - [3.13 自定义合成卡单规则与只读诊断查询 (`registerCraftingStuckRule` / `inspectMultiblock` / `getMachineTimingSummary`)](#313-自定义合成卡单规则与只读查询)
4. [零代码自动识别的第三方多方块框架](#四零代码自动识别的第三方多方块框架)
5. [国际化（i18n）规范](#五国际化-i18n-规范)

---

### 一、零代码接入：数据驱动 JSON 蓝图

ME 多方块构筑器会自动扫描 **所有已加载模组 JAR、世界数据包以及 KubeJS `kubejs/data/`** 中位于以下路径的 JSON 文件：

```
data/<namespace>/ae2toolkit/multiblocks/<blueprint_id>.json
```

> 提示：修改数据包或 KubeJS 文件后，在游戏内执行 `/reload` 即可热重载生效，无需重启或编写任何 Java 代码！

#### 1. 完整示例（分层字符模板 + 状态属性 + 白名单 + 必需工具 + 预览外观）

```json
{
  "id": "mypack:super_smelter",
  "modId": "mypack",
  "nameKey": "multiblock.mypack.super_smelter",
  "name": "Super Smelter",
  "icon": "minecraft:blast_furnace",
  "specialKind": "",
  "requiredItem": {
    "item": "mypack:engineer_wrench",
    "vaultOnly": false
  },
  "previewAfter": {
    "mypack:smelter_casing": "mypack:smelter_casing_formed",
    "minecraft:blast_furnace": "minecraft:blast_furnace[facing=north,lit=false]"
  },
  "previewPowered": {
    "minecraft:blast_furnace": "minecraft:blast_furnace[facing=north,lit=true]"
  },
  "keys": {
    "C": "minecraft:blast_furnace[facing=north]",
    "S": {
      "block": "minecraft:polished_deepslate_stairs",
      "properties": {
        "facing": "south",
        "half": "top",
        "shape": "straight"
      }
    },
    "F": {
      "block": "minecraft:iron_block",
      "alternatives": [
        "minecraft:iron_block",
        "minecraft:gold_block",
        "#c:storage_blocks/steel"
      ]
    },
    "G": "#c:glass_blocks"
  },
  "layers": [
    [
      "FFF",
      "FFF",
      "FFF"
    ],
    [
      "FGF",
      "GCG",
      "FGF"
    ],
    [
      "FSF",
      "FFF",
      "FFF"
    ]
  ],
  "replaceGroups": [
    ["minecraft:glass", "minecraft:tinted_glass", "ae2:quartz_glass"]
  ]
}
```

#### 2. 坐标列表模式示例（适合不规则或稀疏大型结构）

```json
{
  "id": "mypack:orbital_beacon",
  "modId": "mypack",
  "nameKey": "multiblock.mypack.orbital_beacon",
  "icon": "minecraft:beacon",
  "blocks": [
    { "pos": [0, 0, 0], "state": "minecraft:iron_block" },
    { "pos": [1, 0, 0], "state": "minecraft:iron_block" },
    { "pos": [0, 1, 0], "state": "minecraft:beacon" }
  ]
}
```

#### 3. 全部 JSON 字段详解

| 字段 | 必填 | 类型 | 说明 |
| :--- | :---: | :--- | :--- |
| `id` | 否 | `string` | 蓝图唯一 `ResourceLocation`，缺省时自动取 `<namespace>:<相对路径>` |
| `modId` | 否 | `string` | 归属模组 ID（决定左栏模组分类），缺省取 `id` 命名空间 |
| `nameKey` | 推荐 | `string` | Minecraft 标准 i18n 翻译键，自动跟随客户端语言包切换 |
| `name` | 否 | `string` | `nameKey` 未命中时的回退显示名（亦会尝试作为翻译键解析） |
| `icon` | 否 | `string` | 列表图标物品/方块 ID，缺省自动取控制器或首个方块 |
| `specialKind` | 否 | `string` | 自定义分类标识（供 Java 钩子识别） |
| `keys` | 分层必填 | `object` | 单字符到方块定义映射。支持：<br>1. `"mod:block[prop=val,prop2=val2]"`（完整方括号属性语法）<br>2. `"#tag_namespace:tag_path"`（自动取首个方块，并将该标签下最多 32 个方块注册进 3D 预览右键白名单）<br>3. 对象：`{"block" / "state" / "id" / "tag": ..., "properties" / "states" / "state": {...}, "alternatives": [...]}` |
| `layers`（别名 `pattern` / `structure`） | 分层必填 | `string[][]` | 从底到顶（`y=0` → `y=H-1`）的三维字符模板；空格 `' '` 与 `'_'` 表示空气 |
| `blocks` | 坐标必填 | `object[]` | `[{"pos": [x, y, z], "state" / "block": <同 keys 灵活格式>}]` |
| `replaceGroups` | 否 | `string[][]` | 额外声明的 3D 预览右键合法替换白名单组，支持方块 ID 与 `#tag` |
| `requiredItem` | 否 | `string \| object` | 建造所需特定工具：可简写为 `"mod:wrench"`，或对象 `{"item": "mod:wrench", "vaultOnly": false}`（`vaultOnly: true` 时强制要求放入构筑器工具库） |
| `previewAfter` | 否 | `object` | 「构筑后」3D 预览状态覆盖映射：`{"原方块ID": "成型后方块ID或带属性状态"}`（自动继承原方块朝向） |
| `previewPowered` | 否 | `object` | 「通电效果」3D 预览状态覆盖映射：`{"原方块ID": "通电后方块ID或带属性状态"}` |

#### 4. KubeJS 快速接入步骤
1. 将蓝图 JSON 放在 `kubejs/data/mypack/ae2toolkit/multiblocks/void_reactor.json`；
2. 在 `kubejs/assets/mypack/lang/zh_cn.json` 与 `en_us.json` 中添加 `"multiblock.mypack.void_reactor"`；
3. 游戏内执行 `/reload`，打开 **ME 多方块构筑器** 即可立即预览、投影并一键从 AE 网络建造！

---

### 二、Java API 接入准备

#### 1. Gradle 依赖配置（推荐作为可选 `compileOnly`）

从 GitHub Releases 下载 `ae2toolkit-<version>.jar`（及可选 `ae2toolkit-<version>-sources.jar`），放入项目的 `libs/` 目录或在 `build.gradle` 中配置：

```groovy
dependencies {
    compileOnly files('libs/ae2toolkit-1.0.0.jar')
}
```

#### 2. 安全软依赖隔离（严禁在未加载时触发类加载）

```java
import net.neoforged.fml.ModList;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;

public final class MyModSetup {
    public static void onCommonSetup(FMLCommonSetupEvent event) {
        event.enqueueWork(() -> {
            if (ModList.get().isLoaded("ae2toolkit")) {
                MyModAe2ToolkitCompat.init();
            }
        });
    }
}
```

---

### 三、Java API 全量扩展点参考

所有公开入口均集中在线程安全门面类 **`com.ae2toolkit.api.Ae2ToolkitApi`**。

#### 3.1 注册静态多方块

使用流式构建器 `MultiblockDefinition` 一次声明结构、合法替换组、必需工具与 3D 预览外观：

```java
import com.ae2toolkit.api.Ae2ToolkitApi;
import com.ae2toolkit.api.MultiblockDefinition;
import java.util.List;
import net.minecraft.resources.ResourceLocation;

Ae2ToolkitApi.registerMultiblock(
        MultiblockDefinition.builder(ResourceLocation.fromNamespaceAndPath("mymod", "arc_reactor"))
                .modId("mymod")
                .displayNameKey("multiblock.mymod.arc_reactor")
                .fallbackDisplayName("Arc Reactor")
                .icon(MyBlocks.ARC_CONTROLLER.get())
                .key('C', MyBlocks.ARC_CONTROLLER.get())
                .key('F', MyBlocks.REACTOR_CASING.get())
                .key('G', MyBlocks.REACTOR_GLASS.get())
                .layer("FFF", "FFF", "FFF")
                .layer("FGF", "GCG", "FGF")
                .layer("FFF", "FFF", "FFF")
                .replaceableGroup(List.of(
                        MyBlocks.REACTOR_CASING.get(),
                        MyBlocks.INPUT_HATCH.get(),
                        MyBlocks.OUTPUT_HATCH.get()
                ))
                .requiredItem(ResourceLocation.fromNamespaceAndPath("mymod", "reactor_wrench"), false)
                .previewAfter(MyBlocks.REACTOR_CASING.get(), MyBlocks.REACTOR_CASING_FORMED.get().defaultBlockState())
                .previewPowered(MyBlocks.ARC_CONTROLLER.get(), MyBlocks.ARC_CONTROLLER.get().defaultBlockState().setValue(MyControllerBlock.ACTIVE, true))
                .build()
);
```

#### 3.2 注册动态蓝图提供器

适用于运行时动态生成的机器注册表（目录每次重建或 `/reload` 时自动回调）：

```java
Ae2ToolkitApi.registerMultiblockProvider((level, sink) -> {
    for (MyMachineDef def : MyMachineRegistry.all()) {
        MultiblockDefinition.Builder b = MultiblockDefinition.builder(def.id())
                .modId("mymod")
                .displayNameKey(def.translationKey())
                .icon(def.controllerBlock());
        def.forEachBlock((pos, state) -> b.block(pos.getX(), pos.getY(), pos.getZ(), state));
        var bp = b.build().toBlueprint();
        if (bp != null) {
            sink.accept(bp);
        }
    }
});
```

#### 3.3 注册参数化可配置多方块

在构筑器 UI 中自动渲染滑块 / 枚举 / 开关控件，玩家修改尺寸、等级或并行数时实时刷新 3D 预览、投影与材料统计：

```java
import com.ae2toolkit.api.Ae2ToolkitApi;
import com.ae2toolkit.module.builder.BlueprintConfig;
import com.ae2toolkit.module.builder.MultiblockBlueprint;
import com.ae2toolkit.module.builder.MultiblockCatalog;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

ResourceLocation towerId = ResourceLocation.fromNamespaceAndPath("mymod", "distillation_tower");
List<BlueprintConfig.ParamDef> schema = List.of(
        BlueprintConfig.ParamDef.intRange("height", "塔高", 5, 3, 15, 1),
        BlueprintConfig.ParamDef.choice("tier", "外壳等级", 0, List.of("基础", "进阶", "量子")),
        BlueprintConfig.ParamDef.toggle("energy_hatch", "附带能源仓", true)
);

Ae2ToolkitApi.registerConfigurableMultiblock(towerId, schema, cfg -> {
    int height = cfg.get("height");
    int tier = cfg.get("tier");
    boolean hasEnergy = cfg.get("energy_hatch") == 1;
    var casing = MyBlocks.casingForTier(tier).defaultBlockState();
    List<MultiblockBlueprint.BlockEntry> entries = new ArrayList<>();
    for (int y = 0; y < height; y++) {
        for (int z = 0; z < 3; z++) {
            for (int x = 0; x < 3; x++) {
                var state = (y == 0 && x == 1 && z == 0)
                        ? MyBlocks.TOWER_CONTROLLER.get().defaultBlockState()
                        : (hasEnergy && y == 0 && x == 2 && z == 0)
                        ? MyBlocks.ENERGY_HATCH.get().defaultBlockState()
                        : casing;
                entries.add(new MultiblockBlueprint.BlockEntry(new BlockPos(x, y, z), state));
            }
        }
    }
    return new MultiblockBlueprint(
            towerId, "mymod", MultiblockCatalog.resolveModDisplayName("mymod"),
            "Distillation Tower", new ItemStack(MyBlocks.TOWER_CONTROLLER.get()),
            "mymod_tower", entries, schema, cfg
    );
});
```

#### 3.4 注册合法方块替换白名单

允许玩家在构筑器「构筑前」3D 预览中右键点击某方块，将其替换为合法同类外壳、仓口或升级块（支持 `同类全部` 与 `仅此单格`）：

```java
Ae2ToolkitApi.registerReplacementPaletteProvider((blueprint, currentBlock) -> {
    if (!"mymod".equals(blueprint.modId())) return List.of();
    return List.of(
            List.of(MyBlocks.CASING_T1.get(), MyBlocks.CASING_T2.get(), MyBlocks.INPUT_BUS.get(), MyBlocks.OUTPUT_BUS.get())
    );
});
```

#### 3.5 自定义 3D 预览外观

```java
// 方式 A：单方块直接映射（自动继承原方块朝向）
Ae2ToolkitApi.registerPreviewBlockOverride(
        ResourceLocation.fromNamespaceAndPath("mymod", "coil_idle"),
        MultiblockBlueprint.PreviewMode.POWERED,
        MyBlocks.COIL_ACTIVE.get().defaultBlockState()
);

// 方式 B：通用状态变换器（在内置启发式属性之后执行，拥有最高决定权）
Ae2ToolkitApi.registerBlockStatePreviewTransformer((currentState, mode) -> {
    if (currentState.is(MyBlocks.PLASMA_CORE.get()) && mode == MultiblockBlueprint.PreviewMode.POWERED) {
        return currentState.setValue(MyCoreBlock.STAGE, 3);
    }
    return currentState;
});
```

#### 3.6 建造前置校验拦截

在扣除玩家材料与放置任何方块**之前**执行，适合对接领地权限、维度限制、科技阶段解锁等逻辑：

```java
Ae2ToolkitApi.registerPreBuildValidator((level, player, tool, blueprint, origin, rotation) -> {
    if ("mymod".equals(blueprint.modId()) && !MyClaimApi.canBuild(player, level, origin)) {
        return Ae2ToolkitApi.ValidationResult.deny("该区域受领地保护，无法一键构筑！");
    }
    return Ae2ToolkitApi.ValidationResult.allow();
});
```

#### 3.7 建造必需工具规则

```java
// 方式 A：按蓝图 ID 快捷绑定必需工具（vaultOnly=true 表示必须放进构筑器 18 格工具库）
Ae2ToolkitApi.registerRequiredItem(
        ResourceLocation.fromNamespaceAndPath("mymod", "arc_reactor"),
        ResourceLocation.fromNamespaceAndPath("mymod", "reactor_wrench"),
        false
);

// 方式 B：按蓝图属性动态判定
Ae2ToolkitApi.registerRequiredToolRule(bp -> {
    if ("mymod".equals(bp.modId()) && bp.totalBlocks() > 500) {
        return Optional.of(new RequiredBuilderRegistry.Requirement(
                ResourceLocation.fromNamespaceAndPath("mymod", "heavy_constructor"),
                "Heavy Constructor", true, false
        ));
    }
    return Optional.empty();
});
```

#### 3.8 无线 AE 自动连网处理器

多方块放置完成后自动触发，适合自定义无线连接器/频段卡/权柄自动绑定到玩家工具库或背包里的无线介质：

```java
Ae2ToolkitApi.registerWirelessAutoConnectHandler((level, player, builderTool, bp, placedPos, allPos) -> {
    int connected = 0;
    for (BlockPos pos : allPos) {
        if (level.getBlockEntity(pos) instanceof MyWirelessAeNode node) {
            if (MyWirelessHelper.tryBindFromPlayer(player, builderTool, node)) {
                connected++;
            }
        }
    }
    return connected;
});
```

#### 3.9 建造完成后置回调

```java
Ae2ToolkitApi.registerPostBuildHook((level, player, tool, bp, origin, rot, placed, allPos) -> {
    if (!"mymod".equals(bp.modId())) return;
    for (BlockPos pos : allPos) {
        if (level.getBlockEntity(pos) instanceof MyReactorControllerBe ctrl) {
            ctrl.tryFormStructure();
        }
    }
});
```

#### 3.10 一键拆除前置与后置钩子

```java
Ae2ToolkitApi.registerDismantleHook(new Ae2ToolkitApi.DismantleHook() {
    @Override
    public Ae2ToolkitApi.ValidationResult allowDismantle(
            ServerLevel level, ServerPlayer player, ItemStack tool, List<BlockPos> targets) {
        for (BlockPos pos : targets) {
            if (level.getBlockEntity(pos) instanceof MyReactorControllerBe ctrl && ctrl.isMeltdownRisk()) {
                return Ae2ToolkitApi.ValidationResult.deny("反应堆处于临界状态，禁止一键拆除！");
            }
        }
        return Ae2ToolkitApi.ValidationResult.allow();
    }

    @Override
    public void onDismantled(
            ServerLevel level, ServerPlayer player, ItemStack tool, List<BlockPos> removed, boolean recycledToAe) {
        // 清理附属缓存或记录审计日志
    }
});
```

#### 3.11 只读蓝图目录查询

供其他模组、指南书或任务系统直接读取 AE2 Toolkit 已采集的任意多方块蓝图：

```java
// 1) 获取全部已发现蓝图
List<MultiblockBlueprint> all = Ae2ToolkitApi.getAllBlueprints(level, resourceManager);

// 2) 按 ID 查询默认蓝图
Optional<MultiblockBlueprint> bp = Ae2ToolkitApi.findBlueprint(
        ResourceLocation.fromNamespaceAndPath("ae2", "crafting_cpu"), level, resourceManager);

// 3) 按自定义参数 + 替换表解析精确蓝图
Optional<MultiblockBlueprint> customCpu = Ae2ToolkitApi.resolveBlueprint(
        ResourceLocation.fromNamespaceAndPath("ae2", "crafting_cpu"),
        Map.of("sx", 5, "sy", 5, "sz", 5, "co_count", 32),
        null, null, level, resourceManager
);

// 4) 若你的模组动态新增了结构，可主动失效缓存触发重建
Ae2ToolkitApi.invalidateCatalog();
```

#### 3.12 接入 ME 诊断仪与 Jade

```java
import com.ae2toolkit.api.Ae2ToolkitApi;
import com.ae2toolkit.module.health.BlockEntityProfiler;
import com.ae2toolkit.module.multiblock.MultiblockInspector;
import com.ae2toolkit.network.MachineDetailPayload;
import java.util.List;
import java.util.Optional;

// 1) 注册自定义多方块诊断器（接入 ME 诊断仪详情、网络体检聚合与 Jade 提示）
Ae2ToolkitApi.registerMultiblockDiagnosticProvider((be, nowSecond) -> {
    if (be instanceof MyReactorControllerBe ctrl) {
        var timing = BlockEntityProfiler.summarizeIfTracked(ctrl, nowSecond);
        double avg = timing != null ? timing.avgTickMicros() : 0.0;
        double max = timing != null ? timing.maxTickMicros() : 0.0;
        return Optional.of(new MultiblockInspector.MultiblockInfo(
                "mb:mymod:" + ctrl.getBlockPos().asLong(),
                "mymod",
                ctrl.getBlockState().getBlock().getName().getString(),
                ctrl.isFormed(),
                ctrl.getBlockPos().immutable(),
                3, 3, 3, 27,
                avg, max,
                ctrl.isFormed() ? ("Output: " + ctrl.getEnergyPerTick() + " FE/t") : "Unformed"
        ));
    }
    return Optional.empty();
});

// 2) 向 ME 诊断仪单机详情页追加自定义总览行或可折叠 NBT/状态分组
Ae2ToolkitApi.registerMachineDetailContributor((level, pos, be, mbInfo, extraLines, extraSections) -> {
    if (be instanceof MyReactorControllerBe ctrl) {
        extraLines.add("Core Temp: " + ctrl.getTemperature() + " K");
        extraSections.add(new MachineDetailPayload.DetailSection(
                "Reactor Telemetry",
                "Temp " + ctrl.getTemperature() + "K",
                List.of("Fuel: " + ctrl.getFuelPercent() + "%", "Coolant: " + ctrl.getCoolantMb() + " mB")
        ));
    }
});
```

#### 3.13 自定义合成卡单规则与只读查询

```java
import com.ae2toolkit.api.Ae2ToolkitApi;
import com.ae2toolkit.module.craft.*;
import java.util.List;
import java.util.Optional;

// 1) 注册自定义 AE2 自动合成卡单诊断规则（插在内置 UnknownFallbackRule 之前执行）
Ae2ToolkitApi.registerCraftingStuckRule(new StuckRule() {
    @Override
    public String id() {
        return "mymod_missing_catalyst";
    }

    @Override
    public Optional<Finding> check(StuckContext ctx) {
        // 检查 ctx.pendingPatterns() / ctx.waitingItems() 并返回 Finding
        return Optional.empty();
    }
});

// 2) 只读查询任意 BlockEntity 的多方块识别结果与实时耗时统计
Optional<MultiblockInspector.MultiblockInfo> mb = Ae2ToolkitApi.inspectMultiblock(blockEntity);
Optional<NodeMetrics.WindowSummary> timing = Ae2ToolkitApi.getMachineTimingSummary(blockEntity);
```

---

### 四、零代码自动识别的第三方多方块框架

除上述官方接口外，AE2 Toolkit 内置**纯反射零依赖运行时自动发现**：

- **AE2 Toolkit 官方 JSON 蓝图**：`data/<ns>/ae2toolkit/multiblocks/*.json`
- **Modular Machinery Reborn (`mmreborn`)**：自动读取 `ModularMachineryReborn.MACHINES` 与原生多选方块替代组
- **CustomMachinery (`custommachinery`)**：自动读取 `CustomMachinery.MACHINES` 结构需求与原生翻译
- **Modern Industrialization (`modern_industrialization`)**：自动读取 `ReiMachineRecipes.multiblockShapes`（含附属及 KubeJS 自定义 MI 多方块）
- **Multiblocked2 (`mbd2`)**：自动读取 `MBDRegistries.MACHINE_DEFINITIONS`
- **AnvilCraft (`anvilcraft`)**：自动解析 `anvilcraft:multiblock_conversion` 配方结构
- **Immersive Engineering / Patchouli / Modonomicon / Oritech / Draconic Evolution / AE2 生态全家桶**

---

### 五、国际化（i18n）规范

AE2 Toolkit 全面遵循 Minecraft 原生 i18n：
- **模组显示名**：依次查询 `modmenu.nameTranslation.<modid>`、`fml.menu.mods.info.displayname.<modid>`、`mod.<modid>.name`、`itemGroup.<modid>`，未命中时读取 NeoForge `ModList` 元数据。
- **多方块显示名**：优先解析 `nameKey`、`multiblock.<modid>.<id>`、`machine.<modid>.<id>`、`block.<modid>.<id>` 及图标方块本地化名。
- 新模组只需提供标准 `assets/<modid>/lang/*.json`，无需在 AE2 Toolkit 内登记任何硬编码翻译。

---

---

## English API Documentation

This guide is for **mod developers**, **modpack authors**, and **KubeJS / datapack creators** looking to integrate custom multiblocks, parametric machines, block replacement whitelists, 3D preview visual overrides, build/dismantle hooks, wireless AE auto-connect, diagnostic detail views, and custom crafting-stuck rules into **AE2 Toolkit (`ae2toolkit`)**.

### Table of Contents (English)
1. [Zero-Code Integration: Data-Driven JSON Blueprints](#1-zero-code-integration-data-driven-json-blueprints)
2. [Java API Setup & Optional Dependency Isolation](#2-java-api-setup--optional-dependency-isolation)
3. [Complete Java API Reference (13 Extension & Query Points)](#3-complete-java-api-reference-13-extension--query-points)
4. [Auto-Discovered Third-Party Multiblock Frameworks](#4-auto-discovered-third-party-multiblock-frameworks)
5. [Internationalization (i18n) Conventions](#5-internationalization-i18n-conventions)

---

### 1. Zero-Code Integration: Data-Driven JSON Blueprints

The ME Multiblock Builder automatically scans **all loaded mod JARs, world datapacks, and KubeJS `kubejs/data/`** for JSON files under:

```
data/<namespace>/ae2toolkit/multiblocks/<blueprint_id>.json
```

Run `/reload` in-game to apply edits immediately—no Java code or restart required.

#### Full Schema Example

```json
{
  "id": "mypack:super_smelter",
  "modId": "mypack",
  "nameKey": "multiblock.mypack.super_smelter",
  "name": "Super Smelter",
  "icon": "minecraft:blast_furnace",
  "requiredItem": {
    "item": "mypack:engineer_wrench",
    "vaultOnly": false
  },
  "previewAfter": {
    "mypack:smelter_casing": "mypack:smelter_casing_formed"
  },
  "previewPowered": {
    "minecraft:blast_furnace": "minecraft:blast_furnace[facing=north,lit=true]"
  },
  "keys": {
    "C": "minecraft:blast_furnace[facing=north]",
    "S": {
      "block": "minecraft:polished_deepslate_stairs",
      "properties": { "facing": "south", "half": "top", "shape": "straight" }
    },
    "F": {
      "block": "minecraft:iron_block",
      "alternatives": ["minecraft:iron_block", "minecraft:gold_block", "#c:storage_blocks/steel"]
    },
    "G": "#c:glass_blocks"
  },
  "layers": [
    ["FFF", "FFF", "FFF"],
    ["FGF", "GCG", "FGF"],
    ["FSF", "FFF", "FFF"]
  ],
  "replaceGroups": [
    ["minecraft:glass", "minecraft:tinted_glass", "ae2:quartz_glass"]
  ]
}
```

#### Field Reference

| Field | Required | Type | Description |
| :--- | :---: | :--- | :--- |
| `id` | No | `string` | Unique `ResourceLocation` ID (defaults to `<namespace>:<relative_path>`) |
| `modId` | No | `string` | Owning mod ID for left-sidebar category grouping (defaults to `id` namespace) |
| `nameKey` | Recommended | `string` | Standard Minecraft i18n key resolved against the player's active language |
| `name` | No | `string` | Fallback display name if `nameKey` is missing |
| `icon` | No | `string` | Item or block ID for the list icon |
| `specialKind` | No | `string` | Custom tag string for Java hooks |
| `keys` | Layer mode | `object` | Character-to-block mapping supporting `"mod:block[k=v]"`, `"#block_tag"` (auto-registers up to 32 tag entries as right-click replacements), and objects `{block/state/id/tag, properties/states/state, alternatives}` |
| `layers` (`pattern` / `structure`) | Layer mode | `string[][]` | Bottom-to-top (`y = 0 .. H-1`) character grids; `' '` and `'_'` are air |
| `blocks` | Explicit mode | `object[]` | Explicit coordinate list: `[{"pos": [x, y, z], "state": ...}]` |
| `replaceGroups` | No | `string[][]` | Additional legal replacement whitelist groups for Pre-Build 3D right-click swapping |
| `requiredItem` | No | `string \| object` | Required tool item (`"mod:tool"` or `{"item": "mod:tool", "vaultOnly": true/false}`) |
| `previewAfter` | No | `object` | Source block ID → target BlockState override for `Formed` 3D preview (preserves facing) |
| `previewPowered` | No | `object` | Source block ID → target BlockState override for `Powered` 3D preview (preserves facing) |

---

### 2. Java API Setup & Optional Dependency Isolation

Add `ae2toolkit-<version>.jar` as a `compileOnly` dependency (optionally attach `ae2toolkit-<version>-sources.jar` for IDE Javadoc/source lookup), and isolate all calls behind `ModList.get().isLoaded("ae2toolkit")`:

```java
if (ModList.get().isLoaded("ae2toolkit")) {
    MyModAe2ToolkitCompat.init();
}
```

---

### 3. Complete Java API Reference (13 Extension & Query Points)

All entry points are thread-safe static methods on **`com.ae2toolkit.api.Ae2ToolkitApi`**:

| # | Method | Purpose |
| :-: | :--- | :--- |
| 1 | `registerMultiblock(MultiblockDefinition)` | Register a static multiblock with fluent builder (layers/blocks, replacement groups, `requiredItem`, `previewAfter`, `previewPowered`) |
| 2 | `registerMultiblockProvider(MultiblockBlueprintProvider)` | Dynamically emit blueprints whenever the catalog rebuilds |
| 3 | `registerConfigurableMultiblock(id, schema, generator)` | Register parametric multiblocks with interactive sliders (`intRange`), choices (`choice`), and toggles (`toggle`) via `BlueprintConfig.ParamDef` |
| 4 | `registerReplacementPaletteProvider(BlockReplacementProvider)` | Provide legal block-swapping groups for Pre-Build 3D right-click replacement |
| 5 | `registerBlockStatePreviewTransformer(PreviewStateTransformer)` / `registerPreviewBlockOverride(...)` | Customize `AFTER_BUILD` and `POWERED` 3D preview BlockStates |
| 6 | `registerPreBuildValidator(PreBuildValidator)` | Intercept and optionally cancel builds before materials are deducted or blocks placed (e.g., claim/stage/dimension checks) |
| 7 | `registerRequiredToolRule(RequiredToolRule)` / `registerRequiredItem(bpId, itemId, vaultOnly)` | Require a specific tool item in the player's inventory or Builder Vault |
| 8 | `registerWirelessAutoConnectHandler(WirelessAutoConnectHandler)` | Automatically link placed AE2-compatible machines wirelessly after build |
| 9 | `registerPostBuildHook(PostBuildHook)` | Run post-placement logic (auto-form controller, initialize NBT, trigger updates) |
| 10 | `registerDismantleHook(DismantleHook)` | Intercept (`allowDismantle`) or react to (`onDismantled`) one-click multiblock dismantling |
| 11 | `getAllBlueprints(...)` / `findBlueprint(...)` / `resolveBlueprint(...)` / `invalidateCatalog()` | Read-only catalog queries for guidebooks, quest mods, or external automation |
| 12 | `registerMultiblockDiagnosticProvider(...)` / `registerMachineDetailContributor(...)` | Expose custom multiblock formation/metrics to ME Diagnostic Tool & Jade, and add custom overview lines or collapsible NBT/telemetry sections |
| 13 | `registerCraftingStuckRule(StuckRule)` / `inspectMultiblock(BlockEntity)` / `getMachineTimingSummary(BlockEntity)` | Plug custom rules into the AE2 autocrafting stuck analyzer, or query live multiblock/timing diagnostics read-only |

> All code examples shown in the [Chinese Java API section above](#三java-api-全量扩展点参考) use standard English Java identifiers and can be copied directly into any NeoForge 1.21.1 mod.

---

### 4. Auto-Discovered Third-Party Multiblock Frameworks

AE2 Toolkit automatically discovers multiblocks at runtime via reflection with zero hard dependencies for:
- **AE2 Toolkit JSON Blueprints** (`data/<ns>/ae2toolkit/multiblocks/*.json`)
- **Modular Machinery Reborn (`mmreborn`)**, **CustomMachinery (`custommachinery`)**, **Modern Industrialization (`modern_industrialization`)**, **Multiblocked2 (`mbd2`)**, **AnvilCraft (`anvilcraft`)**
- **Immersive Engineering**, **Patchouli**, **Modonomicon**, **Oritech**, **Draconic Evolution**, and the full **AE2 addon ecosystem**.

---

### 5. Internationalization (i18n) Conventions

AE2 Toolkit follows standard Minecraft i18n:
- **Mod Display Names**: Resolves `modmenu.nameTranslation.<modid>`, `fml.menu.mods.info.displayname.<modid>`, `mod.<modid>.name`, `itemGroup.<modid>`, then falls back to NeoForge `ModList` display metadata.
- **Multiblock Names**: Resolves `nameKey`, `multiblock.<modid>.<id>`, `machine.<modid>.<id>`, `block.<modid>.<id>`, and the icon item/block hover name.
- New mods only need standard `assets/<modid>/lang/*.json` files—zero hardcoded translations required in AE2 Toolkit.
