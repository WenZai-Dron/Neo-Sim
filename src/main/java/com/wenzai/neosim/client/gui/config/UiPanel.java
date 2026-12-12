package com.wenzai.neosim.client.gui.config;

import com.wenzai.neosim.client.gui.HudRenderer;
import com.wenzai.neosim.client.ui.UiSettings;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.narration.NarrationElementOutput;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.DoubleConsumer;
import java.util.function.Function;
import java.util.function.IntSupplier;

// 「界面」页（城市信息 GUI → 配置 → 界面）：HUD 与世界投影的个人外观设置
// 一人一份文件 NeoSim/Json/ui/<玩家名>.json；控件直接改内存里的 UiSettings，按「保存」才落盘
// 布局：子标签（HUD 外观 / HUD 内容 / 投影预览）→ 设置行（名称 + 控件 / 字段列表 / 实时预览）→ 底部保存 / 重载 / 重置
public class UiPanel
{
	private static final String P = "gui.neosim.ui.";

	// 与配置页同一套紧凑间距：行高 16、行间不留白，窗口矮时整体收紧
	private static final int EDGE = 24;
	private static final int TAB_Y = 86;
	private static final int TAB_H = 16;
	private static final int CTRL_X = EDGE + 92;
	private static final int ACTION_Y_OFFSET = 46;

	// 三个子标签：HUD 外观 / HUD 内容 / 投影预览
	private static final int PAGE_APPEARANCE = 0;
	private static final int PAGE_CONTENT = 1;
	private static final int PAGE_PREVIEW = 2;

	// 子标签个数：重置确认按页各记一份，页与页不互相取消
	private static final int PAGE_COUNT = PAGE_PREVIEW + 1;

	// 每页行数上限：行高按窗口高度自适应（见 computeLayout），保证再多一行也不会压到底部按钮
	private static final int APPEARANCE_ROWS = 5;

	// 内容页是「1 行排版 + 一字段一行」，字段数见 UiSettings.FIELD_KEYS
	private static final int CONTENT_ROWS = 8;
	private static final int PREVIEW_ROWS = 3;

	// 开关按钮宽度（HUD显示 / 阴影显示 两行）
	private static final int TOGGLE_W = 70;

	// 内容页字段拖动阈值（像素）：超过才算拖动，否则松手仍按一次普通点击处理
	private static final int DRAG_THRESHOLD = 3;

	// 行高上下限：太矮看不清，太高又会把页面撑出可用高度
	private static final int ROW_H_MAX = 16;
	private static final int ROW_H_MIN = 10;

	// 重置的二次确认时长（毫秒）：第一次点只换文案，超时自动还原
	private static final long CONFIRM_MS = 3000L;

	// 投影示意用的方块
	private static final ItemStack[] SAMPLE_BLOCKS = {
			new ItemStack(Items.STONE), new ItemStack(Items.OAK_PLANKS),
			new ItemStack(Items.GLASS), new ItemStack(Items.STONE_BRICKS) };

	// 一行设置：行名画在左列（控件在 build 时已经摆好）
	// labelColor 非空时行名用这个颜色画（颜色行：行名本身就是颜色预览）
	private record Row(String labelKey, int posY, IntSupplier labelColor)
	{
	}

	private final List<Row> rows = new ArrayList<>();

	private ConfigPanel.Host host;
	private int page = PAGE_APPEARANCE;
	private String message = "";

	// build() 期间置位：控件回调不能在重建过程中再触发重建（会无限递归）
	private boolean building;

	// 本页排版：build() 开头按窗口高度算一次，render() 与 drag 都读它（两边永远一致）
	private int rowTop = 110;
	private int rowSizeH = ROW_H_MAX;
	private int rowLimit = 300;

	// 窗口太矮导致有设置行没排下：状态行改成提示"调高窗口/降低 GUI 缩放"
	private boolean crowded;

	// 外观页：拖动 HUD 本体改位置
	// 按下点相对 HUD 左上角的偏移 + 按下瞬间的锚点基准（posX = 基准 + 偏移），拖动期间两者都固定
	private boolean hudDragging;
	private double hudGrabOffsetX;
	private double hudGrabOffsetY;
	private float hudBaseX;
	private float hudBaseY;

	// 内容页：字段拖动排序
	// 拖动中的源下标与落点下标（-1 表示没在拖），落点线按这两个算
	private int dragFrom = -1;
	private int dragTo = -1;

	// 重置确认：待确认的动作与过期时间，每个子页一格（索引 = page，null = 这一页没有待确认）
	private final String[] confirmAction = new String[PAGE_COUNT];
	private final long[] confirmUntil = new long[PAGE_COUNT];

	// 保存按钮：滑块 / 输入框这类改完不重建控件的操作，必须直接把它点亮（见 markDirty）
	private Button saveButton;

	// 颜色输入框的草稿（重建时按草稿恢复，避免输入一半被覆盖）
	private String hudColorDraft = "";
	private String tintDraft = "";

	// 对外接口

	public void build(ConfigPanel.Host host)
	{
		this.host = host;
		building = true;
		rows.clear();
		crowded = false;
		saveButton = null;

		// 拖动状态不带过重建：拖到一半被打断（切页 / ESC / 丢焦点）时落点线和拖动框不能挂在半路
		hudDragging = false;
		dragFrom = -1;
		dragTo = -1;

		computeLayout();

		// 每次重建都从当前设置刷新草稿，保证输入框显示的是最新颜色
		hudColorDraft = UiSettings.rgbHex(UiSettings.hud().color);
		tintDraft = UiSettings.rgbHex(UiSettings.preview().tint);

		buildTabRow(host);

		if (page == PAGE_APPEARANCE)
		{
			buildAppearancePage(host);
		}
		else if (page == PAGE_CONTENT)
		{
			buildContentPage(host);
		}
		else
		{
			buildPreviewPage(host);
		}

		buildActionRow(host);

		// 拖动层最后 add：它只吃 HUD 矩形内的点击，排最后才会让按钮 / 输入框先拿到点击
		if (page == PAGE_APPEARANCE)
		{
			addHudDragLayer(host);
		}

		building = false;
	}

	public void render(GuiGraphics gfx, int mouseX, int mouseY, float partialTick)
	{
		int screenWidth = Minecraft.getInstance().getWindow().getGuiScaledWidth();
		int screenHeight = Minecraft.getInstance().getWindow().getGuiScaledHeight();

		// 重置确认过期：把按钮文案还原（每帧一次纯数值比较，只看当前页那一格）
		if (confirmAction[page] != null && System.currentTimeMillis() > confirmUntil[page])
		{
			confirmAction[page] = null;
			rebuild();
		}

		if (page == PAGE_PREVIEW)
		{
			drawProjectionSample(gfx);
		}
		else if (page == PAGE_CONTENT)
		{
			drawContentPreview(gfx, screenWidth);
		}

		drawRows(gfx);
		drawStatus(gfx, screenWidth, screenHeight);

		// 外观页的 HUD 与拖动框、内容页的落点线都放在最后画：
		// 面板文字是在控件之后画的，放这里才压得住原版按钮
		if (page == PAGE_APPEARANCE)
		{
			drawHudBox(gfx, mouseX, mouseY, screenWidth, screenHeight);
		}
		else if (page == PAGE_CONTENT)
		{
			drawFieldDrag(gfx, screenWidth);
		}
	}

	// build 分块

	// 三个子标签：外观 / 内容 / 投影；每页的行数都控制在"任意窗口高度都排得下"的范围里
	private void buildTabRow(ConfigPanel.Host host)
	{
		int tabSizeW = Math.max(72, host.width() / 10);
		int posX = host.width() / 2 - (tabSizeW + 2) * 3 / 2;

		host.add(tabBean(host, posX, "tab.hud", PAGE_APPEARANCE, tabSizeW));
		host.add(tabBean(host, posX + tabSizeW + 2, "tab.content", PAGE_CONTENT, tabSizeW));
		host.add(tabBean(host, posX + (tabSizeW + 2) * 2, "tab.preview", PAGE_PREVIEW, tabSizeW));
	}

	private Button tabBean(ConfigPanel.Host host, int posX, String key, int target, int sizeW)
	{
		Button button = Button.builder(Component.translatable(P + key), b ->
				{
					if (page == target) return;
					page = target;
					message = "";
					host.rebuild();
				})
				.pos(posX, TAB_Y).size(sizeW, TAB_H).build();
		button.active = page != target;
		return button;
	}

	// 外观页（5 行）：HUD 总开关 / 文字阴影 / 文字颜色 / 阴影与背景 / 大小
	// 位置靠直接拖 HUD 本体（见 addHudDragLayer）：拖动只改偏移，锚点仍决定从哪条边算起
	private void buildAppearancePage(ConfigPanel.Host host)
	{
		UiSettings.Hud hud = UiSettings.hud();

		// 0 HUD 总开关
		addRow(0, "hud", List.of(button(CTRL_X, rowY(0), TOGGLE_W,
				Component.translatable(P + (hud.enabled ? "on" : "off")), () ->
				{
					hud.enabled = !hud.enabled;
					markDirty();
				})));

		// 1 文字阴影
		addRow(1, "shadow", List.of(button(CTRL_X, rowY(1), TOGGLE_W,
				Component.translatable(P + (hud.shadow ? "on" : "off")), () ->
				{
					hud.shadow = !hud.shadow;
					markDirty();
				})));

		// 2 文字颜色：十六进制输入 + 原版样式的「预设」按钮；行名本身用当前颜色画（见 drawRows）
		EditBox colorBox = colorField(2, hudColorDraft, text ->
				{
					Integer parsed = UiSettings.parseColor(text);
					if (parsed == null) return;
					hud.color = parsed;
					markDirty();
				});

		List<AbstractWidget> colorControls = new ArrayList<>();
		colorControls.add(colorBox);
		colorControls.add(button(CTRL_X + 92, rowY(2), 64, Component.translatable(P + "preset"), () ->
				{
					hud.color = UiSettings.nextPreset(hud.color);
					hudColorDraft = UiSettings.rgbHex(hud.color);
					markDirty();
				}));
		addRow(2, "color", colorControls, () -> hud.color);

		// 3 背景板 + 背景不透明度
		List<AbstractWidget> blockControls = new ArrayList<>();
		blockControls.add(button(CTRL_X, rowY(3), 68, Component.translatable(P + (hud.background ? "on" : "off")), () ->
				{
					hud.background = !hud.background;
					markDirty();
				}));
		blockControls.add(new Slider(CTRL_X + 76, rowY(3), 96, ctrlHeight(), 0.0D, 255.0D, 1.0D, hud.backgroundAlpha,
				v ->
				{
					hud.backgroundAlpha = (int) Math.round(v);
					markDirty();
				},
				v -> Component.literal(Math.round(v / 255.0D * 100.0D) + "%")));
		addRow(3, "block", blockControls);

		// 4 大小
		addRow(4, "scale", List.of(new Slider(CTRL_X, rowY(4), 160, ctrlHeight(), 0.3D, 2.0D, 0.05D, hud.scale,
				v ->
				{
					hud.scale = v;
					markDirty();
				},
				v -> Component.literal(String.format("%.2fx", v)))));
	}

	// 外观页的拖动层：一块全屏透明控件，只有按在 HUD 矩形里才接管鼠标（改偏移），
	// 别处的点击一律返回 false 交回下层按钮 / 输入框
	private void addHudDragLayer(ConfigPanel.Host host)
	{
		Minecraft mc = Minecraft.getInstance();
		int screenWidth = host.width();
		int screenHeight = host.height();

		host.add(new AbstractWidget(0, 0, screenWidth, screenHeight, Component.empty())
		{
			@Override
			protected void renderWidget(GuiGraphics gfx, int mouseX, int mouseY, float partialTick)
			{
				// 这块只负责吃鼠标：HUD 与拖动框在 render 里最后画（见 drawHudBox），才盖得住面板文字
			}

			@Override
			protected void updateWidgetNarration(NarrationElementOutput narrationElementOutput)
			{
			}

			@Override
			public boolean mouseClicked(double mouseX, double mouseY, int button)
			{
				if (button != 0) return false;

				UiSettings.Hud hud = UiSettings.hud();
				List<String> lines = HudRenderer.lines(mc, hud);
				float[] bounds = HudRenderer.bounds(mc.font, hud, lines, screenWidth, screenHeight);
				if (bounds == null) return false;

				// 全屏层只接管 HUD 矩形内的点击，其余原样放行
				if (!HudRenderer.contains(bounds, mouseX, mouseY)) return false;

				hudDragging = true;
				hudGrabOffsetX = mouseX - bounds[0];
				hudGrabOffsetY = mouseY - bounds[1];

				// 锚点基准固定：posX = 基准 + 偏移，拖动期间锚点与 HUD 尺寸视为不变
				hudBaseX = bounds[0] - hud.offsetX;
				hudBaseY = bounds[1] - hud.offsetY;
				return true;
			}

			@Override
			public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY)
			{
				if (!hudDragging || button != 0) return false;

				UiSettings.Hud hud = UiSettings.hud();
				int newPosX = Mth.clamp((int) Math.round(mouseX - hudGrabOffsetX), 0, screenWidth - 4);
				int newPosY = Mth.clamp((int) Math.round(mouseY - hudGrabOffsetY), 0, screenHeight - 4);

				hud.offsetX = newPosX - (int) hudBaseX;
				hud.offsetY = newPosY - (int) hudBaseY;

				// 拖动中只改内存，绝不重建控件：重建会换掉正在收 drag 的这个控件，拖动立刻断
				markDirty();
				return true;
			}

			@Override
			public boolean mouseReleased(double mouseX, double mouseY, int button)
			{
				if (!hudDragging || button != 0) return false;

				hudDragging = false;
				rebuildLater();
				return true;
			}
		});
	}

	// 内容页：排版行 + 左列可拖动排序的字段列表 + 右列实时预览（预览画在 render 里，见 drawContentPreview）
	private void buildContentPage(ConfigPanel.Host host)
	{
		UiSettings.Hud hud = UiSettings.hud();

		// 0 排版：单行 / 多行 + 分隔符循环
		List<AbstractWidget> layoutControls = new ArrayList<>();
		layoutControls.add(button(CTRL_X, rowY(0), 84,
				Component.translatable(P + (hud.multiLine ? "layout.multi" : "layout.single")), () ->
				{
					hud.multiLine = !hud.multiLine;
					markDirty();
				}));
		layoutControls.add(button(CTRL_X + 92, rowY(0), 96,
				Component.translatable(UiSettings.separatorName(hud.separator)), () ->
				{
					hud.cycleSeparator();
					markDirty();
				}));
		addRow(0, "layout", layoutControls);

		buildFieldList(host);
	}

	// 字段列表：左列一行一个字段，行的样子交给原版按钮（置灰 = 不在 HUD 上显示）
	// 行序就是 HUD 上的显示顺序：单击切换显示、按住上下拖换序（见 FieldButton）
	private void buildFieldList(ConfigPanel.Host host)
	{
		UiSettings.Hud hud = UiSettings.hud();
		int listSizeW = contentListSizeW(host.width());

		for (int i = 0; i < hud.fields.size(); i++)
		{
			// 第 0 行是排版，字段从第 1 行起；窗口太矮就整行不排（状态行会提示）
			if (!fits(1 + i))
			{
				crowded = true;
				break;
			}

			UiSettings.Field field = hud.fields.get(i);
			final int fieldIndex = i;

			Button row = Button.builder(Component.literal(UiSettings.fieldName(field.key)), b ->
					{
						field.enabled = !field.enabled;
						markDirty();
						rebuildLater();
					})
					.pos(EDGE, rowY(1 + i)).size(listSizeW, ctrlHeight())
					.build(builder -> new FieldButton(builder, fieldIndex));

			// 不显示 = 原版的置灰外观；点击由 FieldButton 自己接管，所以灰着也点得回来
			row.active = field.enabled;
			host.add(row);
		}
	}

	// 投影页：颜色 / 不透明度 / 纹理显示度
	private void buildPreviewPage(ConfigPanel.Host host)
	{
		UiSettings.Preview preview = UiSettings.preview();

		// 0 投影颜色
		EditBox tintBox = colorField(0, tintDraft, text ->
				{
					Integer parsed = UiSettings.parseColor(text);
					if (parsed == null) return;
					preview.tint = parsed;
					markDirty();
				});

		// 投影染色：按钮走原版样式 + 「预设」；行名「投影颜色」本身用当前染色画（见 drawRows）
		List<AbstractWidget> tintControls = new ArrayList<>();
		tintControls.add(tintBox);
		tintControls.add(button(CTRL_X + 92, rowY(0), 64, Component.translatable(P + "preset"), () ->
				{
					preview.tint = UiSettings.nextPreset(preview.tint);
					tintDraft = UiSettings.rgbHex(preview.tint);
					markDirty();
				}));
		addRow(0, "tint", tintControls, () -> preview.tint);

		// 1 不透明度
		addRow(1, "alpha", List.of(new Slider(CTRL_X, rowY(1), 160, ctrlHeight(), 0.0D, 255.0D, 1.0D, preview.alpha,
				v ->
				{
					preview.alpha = (int) Math.round(v);
					markDirty();
				},
				v -> Component.literal(Math.round(v / 255.0D * 100.0D) + "%"))));

		// 2 方块纹理显示度：0 = 纯色投影，1 = 完整的方块贴图
		addRow(2, "mix", List.of(new Slider(CTRL_X, rowY(2), 160, ctrlHeight(), 0.0D, 1.0D, 0.01D, preview.textureMix,
				v ->
				{
					preview.textureMix = v;
					markDirty();
				},
				v -> Component.literal(Math.round(v * 100.0D) + "%"))));
	}

	// 底部：保存 / 重载 / 重置
	// 三个都只作用于「界面」这一份个人设置文件（NeoSim/Json/ui/<玩家名>.json），不碰内容表、不碰城市数据
	// 排布交给 ConfigPanel.layoutActions：它按可用宽度整体收窄，并已经扣掉右下角关闭按钮的预留区
	private void buildActionRow(ConfigPanel.Host host)
	{
		int limit = host.width() - EDGE - ConfigPanel.CLOSE_RESERVE - 8;
		List<ConfigPanel.BottomAction> actions = new ArrayList<>();

		actions.add(new ConfigPanel.BottomAction(64, Component.translatable(P + "save"), dirty(), this::save,
				b -> saveButton = b));
		actions.add(new ConfigPanel.BottomAction(64, Component.translatable(P + "reload"), true, this::reload));
		actions.add(new ConfigPanel.BottomAction(52, Component.translatable(confirmKey("page")), true, this::resetPage));

		ConfigPanel.layoutActions(host, actions, host.height() - ACTION_Y_OFFSET, limit);
	}

	// render 分块

	// 设置行：行名画在左列
	private void drawRows(GuiGraphics gfx)
	{
		Font font = Minecraft.getInstance().font;

		for (Row row : rows)
		{
			// 颜色行的行名就用当前颜色画：改没改、改成什么样，行名上直接看得见
			int color = row.labelColor() != null ? row.labelColor().getAsInt() : 0xAAAAAA;
			gfx.drawString(font, Component.translatable(P + "row." + row.labelKey()).getString(),
					EDGE, row.posY() + 4, color);
		}
	}

	// 外观页：按当前偏移把真实 HUD 画出来，外加一圈可拖动的框
	// 拖动中偏黄、悬停偏白、平时半透明：让玩家看出这块可以直接拖
	private void drawHudBox(GuiGraphics gfx, int mouseX, int mouseY, int screenWidth, int screenHeight)
	{
		Minecraft mc = Minecraft.getInstance();
		UiSettings.Hud hud = UiSettings.hud();
		List<String> lines = HudRenderer.lines(mc, hud);
		float[] bounds = HudRenderer.bounds(mc.font, hud, lines, screenWidth, screenHeight);
		if (bounds == null) return;

		int boxPosX1 = (int) bounds[0] - 2;
		int boxPosY1 = (int) bounds[1] - 2;
		int boxPosX2 = (int) (bounds[0] + bounds[2]) + 2;
		int boxPosY2 = (int) (bounds[1] + bounds[3]) + 2;

		boolean hover = HudRenderer.contains(bounds, mouseX, mouseY);

		gfx.fill(boxPosX1, boxPosY1, boxPosX2, boxPosY2,
				hudDragging ? 0x60FFFF55 : (hover ? 0x40FFFFFF : 0x20FFFFFF));
		gfx.renderOutline(boxPosX1, boxPosY1, boxPosX2 - boxPosX1, boxPosY2 - boxPosY1, 0xFFFFFFFF);

		// 内容照原样画：区域仍是整屏，与 HUD 在世界里同一套锚点，所以位置分毫不差
		HudRenderer.draw(gfx, mc.font, hud, lines, 0, 0, screenWidth, screenHeight);
	}

	// 内容页右列：按当前字段顺序画一份 HUD 实时预览（画在 render 里，不占控件，也不会挡住左列的字段按钮）
	private void drawContentPreview(GuiGraphics gfx, int screenWidth)
	{
		Minecraft mc = Minecraft.getInstance();
		UiSettings.Hud hud = UiSettings.hud();

		int listSizeW = contentListSizeW(screenWidth);
		int previewPosX = EDGE + listSizeW + 12;
		int previewPosY = rowY(1);

		// 预览框一直伸到右边界：关闭按钮在底部、预览框在它上面，不会叠
		int previewSizeW = screenWidth - previewPosX - EDGE;
		int previewSizeH = rowLimit - previewPosY;

		// 窗口太窄 / 太矮就不画预览：左列字段列表与底部按钮优先
		if (previewSizeW < 60 || previewSizeH < 32) return;

		// 预览框从排版行下面开始：窗口窄时它的左沿会压到排版那两个按钮上
		// 上沿只留 2：底板再往上画就会盖住排版行按钮的下边
		gfx.fill(previewPosX - 4, previewPosY - 2, previewPosX + previewSizeW + 4,
				previewPosY + previewSizeH + 4, 0x90000000);
		gfx.renderOutline(previewPosX - 4, previewPosY - 2, previewSizeW + 8, previewSizeH + 6, 0x40FFFFFF);

		List<String> lines = HudRenderer.lines(mc, hud);
		if (lines.isEmpty())
		{
			gfx.drawCenteredString(mc.font, Component.translatable(P + "preview.empty").getString(),
					previewPosX + previewSizeW / 2, previewPosY + previewSizeH / 2, 0xAAAAAA);
			return;
		}

		// 预览用副本：固定左上对齐、偏移归零，其余外观照搬（否则锚点会把预览甩到预览框的另一角）
		UiSettings.Hud preview = hud.copy();
		preview.anchor = "top_left";
		preview.offsetX = 0;
		preview.offsetY = 0;

		// 裁在预览框里：放大或某行特别长时不会画到左列的字段按钮上
		gfx.enableScissor(previewPosX, previewPosY, previewPosX + previewSizeW, previewPosY + previewSizeH);
		HudRenderer.draw(gfx, mc.font, preview, lines, previewPosX, previewPosY, previewSizeW, previewSizeH);
		gfx.disableScissor();
	}

	// 内容页拖动中：只在落点画一条灰线，按钮外观不跟着变
	private void drawFieldDrag(GuiGraphics gfx, int screenWidth)
	{
		if (dragFrom < 0 || dragFrom == dragTo) return;

		int listSizeW = contentListSizeW(screenWidth);
		int toPosY = rowY(1 + dragTo);
		int linePosY = dragFrom < dragTo ? toPosY + ctrlHeight() : toPosY;
		gfx.fill(EDGE, linePosY - 1, EDGE + listSizeW, linePosY + 1, 0xFFAAAAAA);
	}

	// 投影示意：四个方块按当前染色与透明度叠一层，纹理显示度越低纯色越重
	private void drawProjectionSample(GuiGraphics gfx)
	{
		Font font = Minecraft.getInstance().font;
		UiSettings.Preview preview = UiSettings.preview();
		int posY = rowY(PREVIEW_ROWS) + 6;
		if (posY + 40 > rowLimit) return;

		int posX = EDGE;
		int tint = preview.tint & 0xFFFFFF;
		int flat = (int) Math.round(preview.alpha * (1.0D - preview.textureMix));
		int texture = (int) Math.round(preview.alpha * preview.textureMix);

		gfx.fill(EDGE - 4, posY - 4, EDGE + SAMPLE_BLOCKS.length * 24 + 4, posY + 20, 0xC0101618);

		for (ItemStack stack : SAMPLE_BLOCKS)
		{
			gfx.renderItem(stack, posX, posY);

			// 与真实渲染同序：先纯色层，再贴图层（这里是近似示意，不是逐像素复刻）
			if (flat > 0) gfx.fill(posX, posY, posX + 16, posY + 16, (flat << 24) | tint);
			if (texture > 0) gfx.fill(posX, posY, posX + 16, posY + 16, (texture << 24) | tint);
			posX += 24;
		}

		gfx.drawString(font, Component.translatable(P + "preview.hint2").getString(), EDGE, posY + 26, 0x777777);
	}

	// 底部状态行：保存状态 / 操作结果 / 窗口提示
	private void drawStatus(GuiGraphics gfx, int screenWidth, int screenHeight)
	{
		Font font = Minecraft.getInstance().font;
		int posY = screenHeight - 20;

		int limit = screenWidth - ConfigPanel.CLOSE_RESERVE - 8;
		boolean unsaved = dirty();
		boolean otherDirty = UiSettings.isDirty(page == PAGE_PREVIEW ? UiSettings.Section.HUD : UiSettings.Section.PREVIEW);

		String text;
		if (!message.isEmpty())
		{
			text = message;
		}
		else if (crowded && !unsaved)
		{
			// 有设置行没排下：告诉玩家是窗口太矮，而不是设置丢了
			text = Component.translatable(P + "status.crowded").getString();
		}
		else
		{
			text = Component.translatable(P + (unsaved ? "status.unsaved" : "status.saved")).getString();

			// 另一段还挂着未保存的改动：说一声，免得玩家切过去才发现没存
			if (otherDirty)
			{
				text = text + "  ·  " + Component.translatable(P + "status.other").getString();
			}
		}

		String shown = font.plainSubstrByWidth(text, Math.max(40, limit - EDGE));
		gfx.drawString(font, shown, EDGE, posY, unsaved && message.isEmpty() ? 0xFFFF55 : 0x55FF55);
	}

	// 操作

	private void save()
	{
		boolean ok = UiSettings.save(section());
		message = Component.translatable(P + (ok ? "saved" : "saveFailed")).getString();
		rebuild();
	}

	private void reload()
	{
		UiSettings.reloadSection(section());
		message = Component.translatable(P + "reloaded").getString();
		rebuild();
	}

	// 重置本页：只恢复当前子页管的那部分设置，另两页原样保留
	// （外观页与内容页落在同一份 HUD 设置里，所以按项分而不是按段分）
	private void resetPage()
	{
		if (!confirm("page")) return;

		if (page == PAGE_PREVIEW)
		{
			UiSettings.resetPreview();
		}
		else if (page == PAGE_CONTENT)
		{
			UiSettings.resetHudContent();
		}
		else
		{
			UiSettings.resetHudAppearance();
		}

		finishReset("resetPage");
	}

	private void finishReset(String messageKey)
	{
		UiSettings.save(section());
		message = Component.translatable(P + messageKey).getString();
		rebuild();
	}

	// 二次确认：第一次点只把按钮文案换成「确认重置」，3 秒内再点才真的重置
	// 状态按当前子页那一格记：一页的「确认重置？」不会取消或触发别的页
	private boolean confirm(String action)
	{
		long now = System.currentTimeMillis();
		if (action.equals(confirmAction[page]) && now <= confirmUntil[page])
		{
			confirmAction[page] = null;
			return true;
		}

		confirmAction[page] = action;
		confirmUntil[page] = now + CONFIRM_MS;
		rebuild();
		return false;
	}

	// 按钮文案：平时是「重置」，点过一次变「确认重置？」
	// 注意用的是 reset.page（按钮短文案），不是 resetPage（重置完成后的提示句）
	private String confirmKey(String action)
	{
		boolean pending = action.equals(confirmAction[page]) && System.currentTimeMillis() <= confirmUntil[page];
		return P + (pending ? "confirm" : "reset.page");
	}

	// 当前子页对应的设置段：外观页与内容页都是 HUD，投影页单独一段
	private UiSettings.Section section()
	{
		return page == PAGE_PREVIEW ? UiSettings.Section.PREVIEW : UiSettings.Section.HUD;
	}

	// 本段是否有未保存的改动（保存按钮的可用状态、状态行都读它）
	private boolean dirty()
	{
		return UiSettings.isDirty(section());
	}

	// 改内存状态：置脏 + 让 HUD 的缓存失效。**不重建控件**——
	// 重建会把正在输入的 EditBox、正在拖的滑块换成新实例（表现就是"一次只能输入一个字"、拖一下就断）
	private void markDirty()
	{
		message = "";
		UiSettings.markDirty(section());
		UiSettings.touch();

		// 保存按钮的可用状态挂在控件上：拖滑块 / 改颜色不重建控件（重建会把正在拖的滑块、正在输入的框换掉），
		// 所以这里直接把它点亮——否则一直是灰的，看着像"拖了却没生效"
		if (saveButton != null)
		{
			saveButton.active = true;
		}
	}

	private void rebuild()
	{
		if (building || host == null) return;
		host.rebuild();
	}

	// 延迟一帧再重建：控件正被 Screen 引用、正在收这次事件，就地重建会把它销毁在事件里
	private void rebuildLater()
	{
		if (host == null) return;
		Minecraft.getInstance().execute(host::rebuild);
	}

	// 小工具

	// 本页排几行：行高按它自适应
	private int rowsOnPage()
	{
		return switch (page)
		{
			case PAGE_CONTENT -> CONTENT_ROWS;
			case PAGE_PREVIEW -> PREVIEW_ROWS;
			default -> APPEARANCE_ROWS;
		};
	}

	// 排版：顶边固定，行高 = 可用高度 ÷ 本页行数，夹在上下限之间
	// 底部操作行在 height - 46，这里留 6px 余量——所以设置行永远不会压到保存 / 关闭那排按钮上
	private void computeLayout()
	{
		int bottom = host.height() - ACTION_Y_OFFSET - 6;

		// 子标签行是 y=86、高 16（占到 102），顶边至少留 4px 才不会顶上去
		rowTop = host.height() < 380 ? 106 : 110;
		rowSizeH = Math.max(ROW_H_MIN, Math.min(ROW_H_MAX, (bottom - rowTop) / Math.max(1, rowsOnPage())));
		rowLimit = bottom;
	}

	// 这一行放得下吗：放不下就整行不排（状态行会提示"窗口太矮"），绝不叠到下面的按钮上
	private boolean fits(int index)
	{
		return rowY(index) + rowSizeH <= rowLimit;
	}

	// 控件比行高矮 2：行间不留白，也不让相邻控件贴在一起
	private int ctrlHeight()
	{
		return Math.max(9, rowSizeH - 2);
	}

	private int rowY(int index)
	{
		return rowTop + index * rowSizeH;
	}

	private void addRow(int index, String labelKey, List<? extends AbstractWidget> controls)
	{
		addRow(index, labelKey, controls, null);
	}

	private void addRow(int index, String labelKey, List<? extends AbstractWidget> controls, IntSupplier labelColor)
	{
		if (!fits(index))
		{
			// 窗口太矮：整行不排，避免压到底部操作行上
			crowded = true;
			return;
		}

		for (AbstractWidget widget : controls)
		{
			host.add(widget);
		}
		rows.add(new Row(labelKey, rowY(index), labelColor));
	}

	private Button button(int posX, int posY, int sizeW, Component label, Runnable press)
	{
		return Button.builder(label, b ->
				{
					press.run();
					markDirty();
					rebuild();
				})
				.pos(posX, posY).size(sizeW, ctrlHeight()).build();
	}

	// 十六进制颜色输入框：格式不对就保持当前颜色不动（行名就是当前颜色的预览）
	private EditBox colorField(int index, String value, Consumer<String> apply)
	{
		EditBox box = new EditBox(Minecraft.getInstance().font, CTRL_X, rowY(index), 88, ctrlHeight(),
				Component.translatable(P + "row.color"));
		box.setMaxLength(9);
		box.setValue(value);
		box.setHint(Component.literal("#RRGGBB"));
		box.setResponder(apply::accept);
		return box;
	}

	// 内容页左列宽度：字段名放得下就行，窗口再窄也留 120；窄一点右列预览才够宽
	private static int contentListSizeW(int screenWidth)
	{
		return Math.max(120, screenWidth / 4);
	}

	// 字段行按钮：外观走原版按钮，但「不显示」只置灰、不失去点击
	// 原版按钮禁用了就不收点击，这里自己接管：单击切换显示（onPress），按住上下拖换序
	private class FieldButton extends Button
	{
		private final int index;
		private double pressMouseY;
		private boolean dragged;

		private FieldButton(Button.Builder builder, int index)
		{
			super(builder);
			this.index = index;
		}

		@Override
		public boolean isHoveredOrFocused()
		{
			// 原版贴图只认这个状态：恒定 false = 只用「普通 / 禁用」两张贴图，悬停和点击都不换样子
			return false;
		}

		@Override
		public boolean mouseClicked(double mouseX, double mouseY, int button)
		{
			// 不看 active：置灰只是外观，按钮本身必须还能点（原版 isMouseOver / clicked 都会看 active）
			if (button != 0 || mouseX < getX() || mouseY < getY()
					|| mouseX >= getRight() || mouseY >= getBottom()) return false;

			pressMouseY = mouseY;
			dragged = false;
			dragFrom = index;
			dragTo = index;
			return true;
		}

		@Override
		public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY)
		{
			if (dragFrom != index || button != 0) return false;

			// 手抖几像素不算拖动：没超过阈值就一直按「普通点击」算
			if (!dragged && Math.abs(mouseY - pressMouseY) < DRAG_THRESHOLD) return true;
			dragged = true;

			// 鼠标 y → 落点下标：以第一行顶为基准，夹在 [0, size-1]（拖动中不重建，size 稳定）
			int target = (int) Math.floor((mouseY - rowY(1)) / (double) rowSizeH);
			dragTo = Mth.clamp(target, 0, UiSettings.hud().fields.size() - 1);
			return true;
		}

		@Override
		public boolean mouseReleased(double mouseX, double mouseY, int button)
		{
			if (dragFrom != index || button != 0) return false;

			int from = dragFrom;
			int to = dragTo;
			boolean moved = dragged;
			dragged = false;
			dragFrom = -1;
			dragTo = -1;

			if (!moved)
			{
				// 单击：走原版按钮的点击音效与 onPress（字段的显示开关就在 onPress 里）
				playDownSound(Minecraft.getInstance().getSoundManager());
				onPress();
				return true;
			}

			// 拖回原位就不动顺序，也不用重建
			List<UiSettings.Field> fields = UiSettings.hud().fields;
			if (from == to || from < 0 || from >= fields.size() || to < 0) return true;

			// 先取出再插回：remove 之后 size 已经 -1，落点按剩下的长度重新夹一次
			UiSettings.Field movedField = fields.remove(from);
			fields.add(Mth.clamp(to, 0, fields.size()), movedField);
			markDirty();
			rebuildLater();
			return true;
		}
	}

	// 通用滑块：归一化后交给原版 AbstractSliderButton，标签与写回由调用方给
	// 滑动过程中只改内存（不重建控件），否则正在拖的那个滑块会被换掉
	private static class Slider extends AbstractSliderButton
	{
		private final double min;
		private final double max;
		private final double step;
		private final DoubleConsumer onChange;
		private final Function<Double, Component> label;

		Slider(int posX, int posY, int sizeW, int sizeH, double min, double max, double step, double value,
				DoubleConsumer onChange, Function<Double, Component> label)
		{
			super(posX, posY, sizeW, sizeH, Component.empty(),
					(Math.min(Math.max(value, min), max) - min) / (max - min));
			this.min = min;
			this.max = max;
			this.step = step;
			this.onChange = onChange;
			this.label = label;
			updateMessage();
		}

		// 当前值：按步长取整，免得攒出 0.30000000000000004 这种数字
		private double current()
		{
			double raw = min + (max - min) * this.value;
			return step <= 0.0D ? raw : Math.round(raw / step) * step;
		}

		@Override
		protected void updateMessage()
		{
			setMessage(label.apply(current()));
		}

		@Override
		protected void applyValue()
		{
			onChange.accept(current());
		}
	}
}
