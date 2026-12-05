package com.wenzai.neosim.client.preview;

import com.wenzai.neosim.compat.tweakeroo.TweakerooFreeCamera;
import net.minecraft.client.Minecraft;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

// 建筑预览的「灵魂出窍」：已装 Tweakerge 时交给它的 Free Camera；
// 未装时退回自带的创造飞行视角（开启飞行 + 无敌，退出时传送回原位）
public class FreeCamera
{
	// 工具类：只有静态成员，禁止实例化
	private FreeCamera()
	{
	}

	private static Vec3 savedPos;
	private static float savedYaw, savedPitch;
	private static boolean wasFlying, wasMayFly, wasInvulnerable;
	private static Object hudListener;
	private static boolean active;

	// 本次灵魂出窍是否已交给 Tweakerge 的 Free Camera
	private static boolean delegated;

	public static boolean isActive()
	{
		return active;
	}

	public static void enter()
	{
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) return;

		// 已装 Tweakerge：灵魂出窍直接切到它的 Free Camera（纯反射；未装时返回 false，走下面的自带视角）
		if (TweakerooFreeCamera.enter())
		{
			delegated = true;
			registerHudListener();
			active = true;
			return;
		}

		savedPos = mc.player.position();
		savedYaw = mc.player.getYRot();
		savedPitch = mc.player.getXRot();
		wasFlying = mc.player.getAbilities().flying;
		wasMayFly = mc.player.getAbilities().mayfly;
		wasInvulnerable = mc.player.getAbilities().invulnerable;

		mc.player.getAbilities().mayfly = true;
		mc.player.getAbilities().flying = true;

		// 灵魂出窍期间玩家无敌
		mc.player.getAbilities().invulnerable = true;
		mc.player.onUpdateAbilities();

		registerHudListener();

		active = true;
	}

	public static void exit()
	{
		if (!active) return;

		// 交给 Tweakerge 的那份：关掉它的 Free Camera，玩家本体没动过，不需要回传位置
		if (delegated)
		{
			TweakerooFreeCamera.exit();
			delegated = false;
			unregisterHudListener();
			active = false;
			return;
		}

		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) return;

		mc.player.getAbilities().mayfly = wasMayFly;
		mc.player.getAbilities().flying = wasFlying;
		mc.player.getAbilities().invulnerable = wasInvulnerable;
		mc.player.onUpdateAbilities();

		if (savedPos != null)
		{
			// 重置客户端掉落距离，防止高空坠落
			mc.player.fallDistance = 0.0F;
			mc.player.setOnGround(true);

			// 单机：直接走服务端传送，服务端重置掉落并忽略后续移动包，避免坠落判定/回弹
			if (mc.hasSingleplayerServer() && mc.getSingleplayerServer() != null)
			{
				ServerPlayer serverPlayer = mc.getSingleplayerServer()
						.getPlayerList().getPlayer(mc.player.getUUID());
				if (serverPlayer != null)
				{
					serverPlayer.resetFallDistance();
					serverPlayer.teleportTo(serverPlayer.serverLevel(),
							savedPos.x, savedPos.y, savedPos.z,
							java.util.Collections.emptySet(), savedYaw, savedPitch);
				}
			}
			else
			{
				// 多人：告知服务端传送回原位置，避免坠落/回弹
				net.neoforged.neoforge.network.PacketDistributor.sendToServer(
						new com.wenzai.neosim.network.ClientToServerPayloads.SoulReturnPayload(
								savedPos.x, savedPos.y, savedPos.z, savedYaw, savedPitch));
			}

			mc.player.setPos(savedPos.x, savedPos.y, savedPos.z);
			mc.player.setYRot(savedYaw);
			mc.player.setXRot(savedPitch);
			mc.player.setDeltaMovement(Vec3.ZERO);

			// 同步服务端位置
			mc.player.connection.send(new net.minecraft.network.protocol.game.ServerboundMovePlayerPacket.PosRot(
					savedPos.x, savedPos.y, savedPos.z, savedYaw, savedPitch, true));
		}

		unregisterHudListener();
		savedPos = null;
		active = false;
	}

	// 注册HUD隐藏
	private static void registerHudListener()
	{
		hudListener = new Object()
		{
			@net.neoforged.bus.api.SubscribeEvent
			public void onHud(net.neoforged.neoforge.client.event.RenderGuiEvent.Pre e)
			{
				FreeCamera.onRenderHud(e);
			}
		};
		net.neoforged.neoforge.common.NeoForge.EVENT_BUS.register(hudListener);
	}

	private static void unregisterHudListener()
	{
		if (hudListener != null)
		{
			net.neoforged.neoforge.common.NeoForge.EVENT_BUS.unregister(hudListener);
			hudListener = null;
		}
	}

	// 隐藏HUD
	static void onRenderHud(net.neoforged.neoforge.client.event.RenderGuiEvent.Pre event)
	{
		if (active)
		{
			event.setCanceled(true);
		}
	}

	// ESC返回预览GUI
	public static void returnToGui()
	{
		exit();
		SchematicPreviewManager mgr = SchematicPreviewManager.getInstance();
		Minecraft mc = Minecraft.getInstance();
		if (mc != null && mgr.getState().getSchematic() != null)
		{
			mc.setScreen(new com.wenzai.neosim.client.gui.PreviewAdjustGui(
					mgr.getState().getSchematic(), mgr.getConstructorPos()));
		}
	}
}
