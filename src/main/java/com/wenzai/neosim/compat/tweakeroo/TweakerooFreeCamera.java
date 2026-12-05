package com.wenzai.neosim.compat.tweakeroo;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.neoforged.fml.ModList;
import org.slf4j.Logger;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import javax.annotation.Nullable;

// Tweakerge（Tweakeroo 的 NeoForge 移植）Free Camera 兼容层：纯反射实现
// 本类不 import 任何 fi.dy.masa.* 类型，编译期与运行期都没有对 Tweakerge 的硬依赖；
// 未安装时 resolve() 只查模组列表，不加载它的任何类
// 接管的是它自己的「灵魂出窍」开关：切换后相机交给旁观者相机实体，玩家本体留在原地
public final class TweakerooFreeCamera
{
	// 工具类：只有静态成员，禁止实例化
	private TweakerooFreeCamera()
	{
	}

	private static final Logger LOGGER = LogUtils.getLogger();

	// 已确认的模组 id：Tweakerge 是 NeoForge 移植，tweakeroo 是上游原版（经 Connector 加载时用）
	private static final String[] MOD_IDS = { "tweakerge", "tweakeroo" };

	private static final String FEATURE_TOGGLE_CLASS = "fi.dy.masa.tweakeroo.config.FeatureToggle";
	private static final String CAMERA_ENTITY_CLASS = "fi.dy.masa.tweakeroo.util.CameraEntity";

	private static boolean resolved;
	private static Object feature;
	private static Method getEnabled;
	private static Method setEnabled;

	// 内部相机类：配置回调缺失时用它兜底；解析失败不影响主路径
	@Nullable
	private static Method setCameraState;

	// 0.4.x 的 setCameraState 多一个 CameraPreset 参数，null 表示不带预设
	private static boolean cameraStateTakesPreset;

	@Nullable
	private static Method getCamera;

	// 接管前的开关状态：退出时按原值还原，不覆盖玩家自己的设置
	private static boolean previousEnabled;
	private static boolean delegated;

	// 成功日志只打一次，避免每次灵魂出窍刷屏
	private static boolean logged;

	// 尝试把灵魂出窍交给 Tweakerge 的 Free Camera：成功返回 true，失败返回 false 且不改动任何状态
	public static boolean enter()
	{
		if (!resolve()) return false;

		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null || mc.level == null) return false;

		boolean touched = false;
		try
		{
			previousEnabled = (boolean) getEnabled.invoke(feature);

			// 已经开着（玩家自己开的）：直接沿用，不重复创建相机实体
			if (previousEnabled && cameraActive()) return markDelegated();

			touched = true;

			// 主路径：特性开关的值变更回调会切到 Tweakeroo 的相机实体
			setEnabled.invoke(feature, true);
			if (cameraActive()) return markDelegated();

			// 回调缺失（配置未初始化等）：直接调内部相机类兜底
			if (setCameraState != null)
			{
				applyCameraState(true);
				if (cameraActive()) return markDelegated();
			}

			// 两条路径都没切过去：恢复配置，交回本模组自带视角
			restoreQuietly(previousEnabled);
			touched = false;
			return false;
		}
		catch (Throwable t)
		{
			if (touched) restoreQuietly(previousEnabled);
			LOGGER.warn("NeoSim-TweakerooFreeCamera: failed to delegate soul-out to Tweakerge, using built-in camera", t);
			return false;
		}
	}

	// 退出接管：接管前已开启的保持开启（玩家自己的状态），否则关掉
	public static void exit()
	{
		if (!delegated) return;
		delegated = false;
		if (previousEnabled) return;

		try
		{
			setEnabled.invoke(feature, false);

			// 正常路径回调会恢复玩家相机；没恢复时用内部相机类兜底
			if (cameraActive() && setCameraState != null)
			{
				applyCameraState(false);
			}
		}
		catch (Throwable t)
		{
			LOGGER.warn("NeoSim-TweakerooFreeCamera: failed to restore camera after soul-out", t);
		}
	}

	// 解析反射句柄（懒加载，只尝试一次）；模组未加载或 API 不符时返回 false
	private static boolean resolve()
	{
		if (resolved) return feature != null;
		resolved = true;

		if (!isLoaded()) return false;

		try
		{
			Class<?> toggleClass = Class.forName(FEATURE_TOGGLE_CLASS);
			Field field = toggleClass.getField("TWEAK_FREE_CAMERA");
			feature = field.get(null);
			getEnabled = feature.getClass().getMethod("getBooleanValue");
			setEnabled = feature.getClass().getMethod("setBooleanValue", boolean.class);
		}
		catch (Throwable t)
		{
			LOGGER.warn("NeoSim-TweakerooFreeCamera: Tweakerge Free Camera API not found, compatibility disabled", t);
			feature = null;
			return false;
		}

		try
		{
			Class<?> cameraClass = Class.forName(CAMERA_ENTITY_CLASS);
			getCamera = cameraClass.getMethod("getCamera");

			// 0.3.x：setCameraState(boolean)；0.4.x：setCameraState(boolean, CameraPreset)
			try
			{
				setCameraState = cameraClass.getMethod("setCameraState", boolean.class);
			}
			catch (NoSuchMethodException ignored)
			{
				Class<?> presetClass = Class.forName("fi.dy.masa.tweakeroo.util.CameraPreset");
				setCameraState = cameraClass.getMethod("setCameraState", boolean.class, presetClass);
				cameraStateTakesPreset = true;
			}
		}
		catch (Throwable t)
		{
			// 内部相机类换名时仍可依赖配置回调，只是失去兜底
			setCameraState = null;
			getCamera = null;
			LOGGER.debug("NeoSim-TweakerooFreeCamera: camera entity fallback unavailable", t);
		}
		return true;
	}

	// 直接切换内部相机实体：兼容带/不带 CameraPreset 两种签名
	private static void applyCameraState(boolean enabled) throws Exception
	{
		if (cameraStateTakesPreset)
		{
			setCameraState.invoke(null, enabled, null);
		}
		else
		{
			setCameraState.invoke(null, enabled);
		}
	}

	private static boolean isLoaded()
	{
		for (String id : MOD_IDS)
		{
			if (ModList.get().isLoaded(id)) return true;
		}
		return false;
	}

	// Tweakeroo 的相机实体是否已接管：优先问内部静态字段，拿不到再退回相机实体比较
	private static boolean cameraActive()
	{
		if (getCamera != null)
		{
			try
			{
				return getCamera.invoke(null) != null;
			}
			catch (Throwable t)
			{
				LOGGER.debug("NeoSim-TweakerooFreeCamera: camera entity query failed, using camera entity fallback", t);
				getCamera = null;
			}
		}

		Minecraft mc = Minecraft.getInstance();
		return mc.player != null && mc.getCameraEntity() != mc.player;
	}

	private static boolean markDelegated()
	{
		delegated = true;
		if (!logged)
		{
			logged = true;
			LOGGER.info("NeoSim-TweakerooFreeCamera: soul-out delegated to Tweakerge Free Camera");
		}
		return true;
	}

	// 异常路径恢复配置：失败也不能把异常抛回给调用方
	private static void restoreQuietly(boolean value)
	{
		try
		{
			setEnabled.invoke(feature, value);
		}
		catch (Throwable t)
		{
			LOGGER.debug("NeoSim-TweakerooFreeCamera: failed to restore feature toggle", t);
		}
	}
}
