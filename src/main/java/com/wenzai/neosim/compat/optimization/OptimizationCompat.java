package com.wenzai.neosim.compat.optimization;

import com.mojang.logging.LogUtils;
import net.neoforged.fml.ModList;
import net.neoforged.neoforgespi.language.IModInfo;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

// 优化模组兼容层：识别已装的优化模组并按风险打一份启动报告
// Neo-Sim 不注册 mixin、不依赖任何优化模组，区块只通过 region ticket 与主线程读写交互，
// 所以这里不加载任何模组代码，只做一件事：把已知优化模组与兼容结论写进启动日志，出问题时能直接看到同装了哪些优化模组
public final class OptimizationCompat
{
	// 工具类：只有静态成员，禁止实例化
	private OptimizationCompat()
	{
	}

	private static final Logger LOGGER = LogUtils.getLogger();

	// 已知优化模组：表驱动，新增一条即可被检测到
	// 模组 id 取自 Modrinth / 模组元数据；CurseForge 独占且未核到 id 的条目按显示名兜底匹配
	private static final List<OptimizationMod> KNOWN = List.of(
			new OptimizationMod("sodium", "Sodium", OptimizationMod.Scope.CLIENT,
					OptimizationMod.Risk.CAUTION,
					"preview uses its own VBO and bypasses Sodium's chunk pipeline; verify the ghost preview visually"),
			new OptimizationMod("iris", "Iris Shaders", OptimizationMod.Scope.CLIENT,
					OptimizationMod.Risk.CAUTION,
					"shader packs replace terrain shaders; the ghost preview keeps vanilla shader state"),
			new OptimizationMod("immediatelyfast", "ImmediatelyFast", OptimizationMod.Scope.CLIENT,
					OptimizationMod.Risk.SAFE,
					"batches immediate-mode draws; preview geometry is drawn from its own buffers"),
			new OptimizationMod("entityculling", "Entity Culling", OptimizationMod.Scope.CLIENT,
					OptimizationMod.Risk.SAFE,
					"culls entities by visibility; NPCs are regular entities"),
			new OptimizationMod("badoptimizations", "BadOptimizations", OptimizationMod.Scope.CLIENT,
					OptimizationMod.Risk.SAFE,
					"client-side micro optimizations only"),
			new OptimizationMod("lithium", "Lithium", OptimizationMod.Scope.SERVER,
					OptimizationMod.Risk.SAFE,
					"rewrites vanilla AI and ticking internals; NPCs use the standard Goal and PathNavigation APIs"),
			new OptimizationMod("ferritecore", "FerriteCore", OptimizationMod.Scope.BOTH,
					OptimizationMod.Risk.SAFE,
					"changes BlockState and model memory layout; Neo-Sim reads states through public APIs"),
			new OptimizationMod("modernfix", "ModernFix", OptimizationMod.Scope.BOTH,
					OptimizationMod.Risk.CAUTION,
					"dynamic resources may lazy-load models; preview rebuilds meshes from BakedModel on demand"),
			new OptimizationMod("saturn", "Saturn", OptimizationMod.Scope.BOTH,
					OptimizationMod.Risk.SAFE,
					"GC and memory tuning"),
			new OptimizationMod("clumps", "Clumps", OptimizationMod.Scope.SERVER,
					OptimizationMod.Risk.SAFE,
					"merges XP orbs; Neo-Sim does not use XP orbs"),
			new OptimizationMod("c2me", "C2ME", OptimizationMod.Scope.BOTH,
					OptimizationMod.Risk.CAUTION,
					"alpha chunk-system rewrite; Neo-Sim only touches chunks on the server thread via region tickets"),
			new OptimizationMod("noisium", "Noisium", OptimizationMod.Scope.BOTH,
					OptimizationMod.Risk.SAFE,
					"world generation only"),
			new OptimizationMod("aiimprovements", "AI Improvements", OptimizationMod.Scope.SERVER,
					OptimizationMod.Risk.SAFE,
					"vanilla AI and pathfinding tuning; NPCs use the standard APIs"),
			new OptimizationMod("sepals", "Sepals", OptimizationMod.Scope.SERVER,
					OptimizationMod.Risk.CONFLICT,
					"1.0.15 pins neoforge 21.1.132 in its metadata and fails to load on other NeoForge builds"),
			new OptimizationMod("alternate_current", "Alternate Current", OptimizationMod.Scope.BOTH,
					OptimizationMod.Risk.SAFE,
					"redstone propagation only"),
			new OptimizationMod("fastfurnace", "FastFurnace", OptimizationMod.Scope.SERVER,
					OptimizationMod.Risk.SAFE,
					"recipe cache; Neo-Sim registers no recipes"),
			new OptimizationMod("fastbench", "FastWorkbench", OptimizationMod.Scope.SERVER,
					OptimizationMod.Risk.SAFE,
					"recipe cache; Neo-Sim registers no recipes"),
			new OptimizationMod("fastsuite", "FastSuite", OptimizationMod.Scope.SERVER,
					OptimizationMod.Risk.SAFE,
					"recipe cache; Neo-Sim registers no recipes"),
			new OptimizationMod("ksyxis", "Ksyxis", OptimizationMod.Scope.SERVER,
					OptimizationMod.Risk.SAFE,
					"removes spawn chunks; Neo-Sim force-loads the chunks it needs"),
			new OptimizationMod("adaptive_performance_tweaks", "Adaptive Performance Tweaks",
					OptimizationMod.Scope.SERVER, OptimizationMod.Risk.CAUTION,
					"adjusts view distance, simulation distance and mob caps at runtime; Neo-Sim still applies its own distances at startup"),
			new OptimizationMod("servercore", "ServerCore", OptimizationMod.Scope.SERVER,
					OptimizationMod.Risk.CAUTION,
					"broad server-side patches; watch startup and tick logs for conflicts"),
			new OptimizationMod("annuus", "Annuus", OptimizationMod.Scope.SERVER,
					OptimizationMod.Risk.SAFE,
					"network codec only; Neo-Sim payloads use the standard StreamCodec"),
			new OptimizationMod("dimensional_ripper", "Dimensional Ripper", OptimizationMod.Scope.SERVER,
					OptimizationMod.Risk.CONFLICT,
					"parallel dimension ticking conflicts with Neo-Sim's global static city and NPC state; do not install together"),
			new OptimizationMod("create_server_optimizer", "Create: Server Optimizer", OptimizationMod.Scope.SERVER,
					OptimizationMod.Risk.SAFE,
					"Create kinetic-network only; Neo-Sim interacts through block and container APIs")
	);

	// 启动报告：safe 只进汇总行，caution / conflict 逐条打警告
	// 先按模组 id 命中；CurseForge 独占、id 未核实的条目再按显示名兜底
	public static void logReport()
	{
		List<OptimizationMod> detected = new ArrayList<>();
		for (OptimizationMod mod : KNOWN)
		{
			if (isPresent(mod)) detected.add(mod);
		}

		if (detected.isEmpty())
		{
			LOGGER.debug("NeoSim-OptimizationCompat: no known optimization mods detected");
			return;
		}

		String names = detected.stream()
				.map(OptimizationMod::displayName)
				.collect(Collectors.joining(", "));
		LOGGER.info("NeoSim-OptimizationCompat: detected {} optimization mod(s): {}", detected.size(), names);

		for (OptimizationMod mod : detected)
		{
			if (mod.risk() == OptimizationMod.Risk.SAFE) continue;
			LOGGER.warn("NeoSim-OptimizationCompat: {} ({}) — {}", mod.displayName(), mod.modId(), mod.note());
		}
	}

	// 模组是否已加载
	public static boolean isLoaded(String modId)
	{
		return ModList.get().isLoaded(modId);
	}

	// 条目是否命中：先按模组 id；id 未核实的 CurseForge 独占模组再按显示名兜底
	private static boolean isPresent(OptimizationMod mod)
	{
		if (isLoaded(mod.modId())) return true;

		for (IModInfo info : ModList.get().getMods())
		{
			if (info.getDisplayName().equals(mod.displayName())) return true;
		}
		return false;
	}
}
