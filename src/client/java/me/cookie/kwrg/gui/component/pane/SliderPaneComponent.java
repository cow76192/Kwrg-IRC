package me.cookie.kwrg.gui.component.pane;

import me.cookie.kwrg.gui.component.BaseGuiComponent;
import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.UndoablePane;
import me.cookie.kwrg.gui.theme.GuiThemeService;
import me.cookie.kwrg.gui.util.AnimationUtil;
import me.cookie.kwrg.gui.util.RenderUtil;
import me.cookie.kwrg.irc.config.IrcConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.function.Supplier;

public class SliderPaneComponent extends BaseGuiComponent implements UndoablePane {

    private static final int COMPONENT_HEIGHT = 36;
    private static final int PADDING_X = 10;
    private static final float CARD_RADIUS = 7.0f;
    private static final int MAX_UNDO_HISTORY = 64;

    private record SliderValue(float low, float high) {
        boolean sameAs(SliderValue other) {
            return other != null
                    && Math.abs(this.low - other.low) <= 1e-5f
                    && Math.abs(this.high - other.high) <= 1e-5f;
        }
    }

    // 动画速率与参数
    private static final float HOVER_ANIM_SPEED = 6.5f;
    private static final float ACTIVE_ANIM_SPEED = 8.5f;
    private static final long CLICK_GLIDE_DURATION_MS = 180L;
    private static final double DRAG_THRESHOLD_PX = 1.0;

    private String label = "";
    private float min = 0.0f;
    private float max = 1.0f;
    private float defaultValue = 0.0f;
    private float step = 0.0f;
    private Supplier<Float> getter = () -> 0.0f;
    private Consumer<Float> setter = val -> {};
    private Function<Float, String> formatter = val -> String.format("%.2f", val);

    // 双滑块范围模式
    private boolean rangeMode = false;
    private float defaultLow = 0.0f;
    private float defaultHigh = 1.0f;
    private Supplier<Float> lowGetter = () -> 0.0f;
    private Supplier<Float> highGetter = () -> 1.0f;
    private BiConsumer<Float, Float> rangeSetter = (lo, hi) -> {};
    private BiFunction<Float, Float, String> rangeFormatter = (lo, hi) -> String.format("%.2f ~ %.2f", lo, hi);

    private long saveDelayMs = 400L;
    private Runnable customDelayedSave = null;

    // 拖拽与点击状态
    private boolean focused = false;
    private boolean dragging = false;
    private boolean isDraggingMotion = false;
    private double mouseDownX = 0.0;
    private int activeThumb = 0; // 0 = 低端/单滑块, 1 = 高端
    private SliderValue dragStartState = null;
    private boolean dragRecorded = false;

    private final Deque<SliderValue> undoStack = new ArrayDeque<>();
    private final Deque<SliderValue> redoStack = new ArrayDeque<>();

    // 进度与过渡动画状态
    private float visualProgress = Float.NaN;
    private float visualHighProgress = Float.NaN;
    private float clickAnimFrom = 0.0f;
    private float clickAnimTo = 0.0f;
    private float clickAnimHighFrom = 0.0f;
    private float clickAnimHighTo = 0.0f;
    private long clickAnimStartMs = 0L;
    private boolean clickAnimating = false;

    private float hoverProgress = 0.0f;
    private float activeProgress = 0.0f;
    private float lowThumbActiveProgress = 0.0f;
    private float highThumbActiveProgress = 0.0f;
    private long lastFrameTimeMs = -1L;

    public SliderPaneComponent() {
        this.sizing(FILL, COMPONENT_HEIGHT);
    }

    public SliderPaneComponent(String label) {
        this();
        this.label = label != null ? label : "";
    }

    /**
     * 在单个滑块面板中配置整数范围 [defaultLow, defaultHigh]，提供双端点拖动、右键重置与撤销/重做支持。
     */
    public SliderPaneComponent(
            String label,
            int min,
            int max,
            int defaultLow,
            int defaultHigh,
            Supplier<Integer> lowGetter,
            Supplier<Integer> highGetter,
            BiConsumer<Integer, Integer> rangeSetter,
            BiFunction<Integer, Integer, String> rangeFormatter
    ) {
        this(label);
        this.rangeMode = true;
        this.range(min, max);
        this.defaultRange(defaultLow, defaultHigh);
        this.step(1.0f);
        this.rangeGetters(
                () -> {
                    Integer v = lowGetter != null ? lowGetter.get() : null;
                    return v != null ? v.floatValue() : this.defaultLow;
                },
                () -> {
                    Integer v = highGetter != null ? highGetter.get() : null;
                    return v != null ? v.floatValue() : this.defaultHigh;
                }
        );
        if (rangeSetter != null) {
            this.rangeSetter((lo, hi) -> {
                int a = Math.round(lo);
                int b = Math.round(hi);
                rangeSetter.accept(Math.min(a, b), Math.max(a, b));
            });
        }
        if (rangeFormatter != null) {
            this.rangeFormatter((lo, hi) -> {
                int a = Math.round(lo);
                int b = Math.round(hi);
                return rangeFormatter.apply(Math.min(a, b), Math.max(a, b));
            });
        }
    }

    /**
     * 在单个滑块面板中配置浮点范围 [defaultLow, defaultHigh]，提供双端点拖动、右键重置与撤销/重做支持。
     */
    public SliderPaneComponent(
            String label,
            float min,
            float max,
            float defaultLow,
            float defaultHigh,
            float step,
            Supplier<Float> lowGetter,
            Supplier<Float> highGetter,
            BiConsumer<Float, Float> rangeSetter,
            BiFunction<Float, Float, String> rangeFormatter
    ) {
        this(label);
        this.rangeMode = true;
        this.range(min, max);
        this.defaultRange(defaultLow, defaultHigh);
        this.step(step);
        this.rangeGetters(lowGetter, highGetter);
        this.rangeSetter(rangeSetter);
        this.rangeFormatter(rangeFormatter);
    }

    // ==================== 链式构造 API ====================

    public SliderPaneComponent label(String label) {
        this.label = label != null ? label : "";
        return this;
    }

    public SliderPaneComponent range(float min, float max) {
        this.min = Math.min(min, max);
        this.max = Math.max(min, max);
        this.defaultValue = Mth.clamp(this.defaultValue, this.min, this.max);
        this.defaultLow = Mth.clamp(this.defaultLow, this.min, this.max);
        this.defaultHigh = Mth.clamp(this.defaultHigh, this.min, this.max);
        if (this.defaultLow > this.defaultHigh) {
            float tmp = this.defaultLow;
            this.defaultLow = this.defaultHigh;
            this.defaultHigh = tmp;
        }
        return this;
    }

    public SliderPaneComponent defaultValue(float defaultValue) {
        this.defaultValue = Mth.clamp(defaultValue, this.min, this.max);
        return this;
    }

    public SliderPaneComponent defaultRange(float defaultLow, float defaultHigh) {
        float lo = Mth.clamp(Math.min(defaultLow, defaultHigh), this.min, this.max);
        float hi = Mth.clamp(Math.max(defaultLow, defaultHigh), this.min, this.max);
        this.defaultLow = lo;
        this.defaultHigh = hi;
        this.rangeMode = true;
        return this;
    }

    public SliderPaneComponent rangeGetters(Supplier<Float> lowGetter, Supplier<Float> highGetter) {
        if (lowGetter != null) this.lowGetter = lowGetter;
        if (highGetter != null) this.highGetter = highGetter;
        this.rangeMode = true;
        return this;
    }

    public SliderPaneComponent rangeSetter(BiConsumer<Float, Float> rangeSetter) {
        if (rangeSetter != null) this.rangeSetter = rangeSetter;
        this.rangeMode = true;
        return this;
    }

    public SliderPaneComponent rangeFormatter(BiFunction<Float, Float, String> rangeFormatter) {
        if (rangeFormatter != null) this.rangeFormatter = rangeFormatter;
        this.rangeMode = true;
        return this;
    }

    public boolean isRangeMode() {
        return this.rangeMode;
    }

    public SliderPaneComponent step(float step) {
        this.step = Math.max(0.0f, step);
        return this;
    }

    public SliderPaneComponent getter(Supplier<Float> getter) {
        if (getter != null) this.getter = getter;
        return this;
    }

    public SliderPaneComponent setter(Consumer<Float> setter) {
        if (setter != null) this.setter = setter;
        return this;
    }

    public SliderPaneComponent formatter(Function<Float, String> formatter) {
        if (formatter != null) this.formatter = formatter;
        return this;
    }

    public SliderPaneComponent saveDelayMs(long delayMs) {
        this.saveDelayMs = Math.max(50L, delayMs);
        return this;
    }

    public SliderPaneComponent onSaveDelayed(Runnable callback) {
        this.customDelayedSave = callback;
        return this;
    }

    public static SliderPaneComponent ofInt(
            String label,
            int min,
            int max,
            int defaultValue,
            Supplier<Integer> getter,
            Consumer<Integer> setter,
            IntFunction<String> formatter
    ) {
        return new SliderPaneComponent(label)
                .range(min, max)
                .defaultValue(defaultValue)
                .step(1.0f)
                .getter(() -> {
                    Integer v = getter.get();
                    return v != null ? v.floatValue() : (float) defaultValue;
                })
                .setter(val -> setter.accept(Math.round(val)))
                .formatter(val -> formatter.apply(Math.round(val)));
    }

    public static SliderPaneComponent ofFloat(
            String label,
            float min,
            float max,
            float defaultValue,
            float step,
            Supplier<Float> getter,
            Consumer<Float> setter,
            Function<Float, String> formatter
    ) {
        return new SliderPaneComponent(label)
                .range(min, max)
                .defaultValue(defaultValue)
                .step(step)
                .getter(getter)
                .setter(setter)
                .formatter(formatter);
    }

    public static SliderPaneComponent ofIntRange(
            String label,
            int min,
            int max,
            int defaultLow,
            int defaultHigh,
            Supplier<Integer> lowGetter,
            Supplier<Integer> highGetter,
            BiConsumer<Integer, Integer> rangeSetter,
            BiFunction<Integer, Integer, String> rangeFormatter
    ) {
        return new SliderPaneComponent(
                label, min, max, defaultLow, defaultHigh,
                lowGetter, highGetter, rangeSetter, rangeFormatter
        );
    }

    public static SliderPaneComponent ofFloatRange(
            String label,
            float min,
            float max,
            float defaultLow,
            float defaultHigh,
            float step,
            Supplier<Float> lowGetter,
            Supplier<Float> highGetter,
            BiConsumer<Float, Float> rangeSetter,
            BiFunction<Float, Float, String> rangeFormatter
    ) {
        return new SliderPaneComponent(
                label, min, max, defaultLow, defaultHigh, step,
                lowGetter, highGetter, rangeSetter, rangeFormatter
        );
    }

    public void resetToDefault() {
        SliderValue before = currentSliderValue();
        SliderValue target = rangeMode
                ? orderedRangeValue(quantize(defaultLow), quantize(defaultHigh))
                : singleValue(quantize(defaultValue));
        if (!target.sameAs(before)) {
            recordUndoValue(before);
        }
        applyValueWithGlide(target);
    }

    private void applyValueWithGlide(SliderValue target) {
        SliderValue clamped = rangeMode
                ? orderedRangeValue(quantize(target.low()), quantize(target.high()))
                : singleValue(quantize(target.low()));
        SliderValue current = currentSliderValue();
        if (Float.isNaN(visualProgress)) {
            visualProgress = normalize(current.low());
        }
        if (rangeMode && Float.isNaN(visualHighProgress)) {
            visualHighProgress = normalize(current.high());
        }
        clickAnimFrom = visualProgress;
        clickAnimTo = normalize(clamped.low());
        clickAnimHighFrom = visualHighProgress;
        clickAnimHighTo = normalize(clamped.high());
        clickAnimStartMs = System.currentTimeMillis();
        clickAnimating = true;

        emitValue(clamped);
        triggerDelayedSave();
    }

    private void emitValue(SliderValue value) {
        if (rangeMode) {
            rangeSetter.accept(value.low(), value.high());
        } else {
            setter.accept(value.low());
        }
    }

    private void recordUndoValue(SliderValue previousValue) {
        undoStack.push(previousValue);
        while (undoStack.size() > MAX_UNDO_HISTORY) {
            undoStack.removeLast();
        }
        redoStack.clear();
        TertiaryPanelComponent owner = TertiaryPanelComponent.findOwner(this);
        if (owner != null) {
            owner.recordPaneEdit(this);
        }
    }

    @Override
    public boolean canUndo() {
        return !undoStack.isEmpty();
    }

    @Override
    public boolean canRedo() {
        return !redoStack.isEmpty();
    }

    @Override
    public boolean undo() {
        if (undoStack.isEmpty()) {
            return false;
        }
        SliderValue current = currentSliderValue();
        SliderValue prev = undoStack.pop();
        redoStack.push(current);
        applyValueWithGlide(prev);
        return true;
    }

    @Override
    public boolean redo() {
        if (redoStack.isEmpty()) {
            return false;
        }
        SliderValue current = currentSliderValue();
        SliderValue next = redoStack.pop();
        undoStack.push(current);
        applyValueWithGlide(next);
        return true;
    }

    private void finishDrag() {
        if (dragRecorded && dragStartState != null
                && currentSliderValue().sameAs(dragStartState)
                && !undoStack.isEmpty()
                && dragStartState.sameAs(undoStack.peekFirst())) {
            undoStack.pop();
            TertiaryPanelComponent owner = TertiaryPanelComponent.findOwner(this);
            if (owner != null) {
                owner.discardLastPaneEdit(this);
            }
        }
        dragging = false;
        isDraggingMotion = false;
        dragRecorded = false;
        dragStartState = null;
    }

    private void triggerDelayedSave() {
        if (customDelayedSave != null) {
            customDelayedSave.run();
        } else {
            IrcConfig.saveDelayed(saveDelayMs);
        }
    }

    private static boolean isGlfwLeftMouseDown() {
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.getWindow() == null) return false;
        return GLFW.glfwGetMouseButton(client.getWindow().handle(), GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS;
    }

    @Override
    public boolean canFocus(FocusSource source) {
        return true;
    }

    @Override
    public void onFocusGained(FocusSource source) {
        this.focused = true;
    }

    @Override
    public void onFocusLost() {
        this.focused = false;
        if (this.dragging) {
            finishDrag();
            triggerDelayedSave();
        }
    }

    @Override
    public boolean onKeyPress(KeyEvent input) {
        if (!this.focused || !input.hasControlDown()) {
            return false;
        }
        boolean shift = input.hasShiftDown();
        if (!shift && input.key() == GLFW.GLFW_KEY_Z) {
            if (undo()) {
                TertiaryPanelComponent owner = TertiaryPanelComponent.findOwner(this);
                if (owner != null) owner.syncDirectPaneUndo(this);
                return true;
            }
            return false;
        }
        if (input.key() == GLFW.GLFW_KEY_Y || (shift && input.key() == GLFW.GLFW_KEY_Z)) {
            if (redo()) {
                TertiaryPanelComponent owner = TertiaryPanelComponent.findOwner(this);
                if (owner != null) owner.syncDirectPaneRedo(this);
                return true;
            }
            return false;
        }
        return false;
    }

    @Override
    public void draw(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTicks, float delta) {
        long now = System.currentTimeMillis();
        float dt = lastFrameTimeMs < 0L ? 0.016f : Math.min(0.1f, (now - lastFrameTimeMs) / 1000.0f);
        lastFrameTimeMs = now;

        float trackX = this.x + PADDING_X;
        float trackW = Math.max(10.0f, this.width - PADDING_X * 2.0f);

        if (dragging) {
            if (isGlfwLeftMouseDown()) {
                if (!isDraggingMotion && Math.abs(mouseX - mouseDownX) >= DRAG_THRESHOLD_PX) {
                    isDraggingMotion = true;
                }
                if (isDraggingMotion) {
                    applyDragAt(mouseX, trackX, trackW);
                }
            } else {
                finishDrag();
                triggerDelayedSave();
            }
        }

        SliderValue actual = currentSliderValue();
        float targetProgress = normalize(actual.low());
        float targetHighProgress = normalize(actual.high());
        if (Float.isNaN(visualProgress)) {
            visualProgress = targetProgress;
        }
        if (Float.isNaN(visualHighProgress)) {
            visualHighProgress = targetHighProgress;
        }

        if (clickAnimating && !isDraggingMotion) {
            // 直接点击目标位置
            float raw = Mth.clamp((now - clickAnimStartMs) / (float) CLICK_GLIDE_DURATION_MS, 0.0f, 1.0f);
            float eased = AnimationUtil.easeOutCubic(raw);
            visualProgress = AnimationUtil.lerp(eased, clickAnimFrom, clickAnimTo);
            if (rangeMode) {
                visualHighProgress = AnimationUtil.lerp(eased, clickAnimHighFrom, clickAnimHighTo);
            }
            if (raw >= 1.0f) {
                visualProgress = clickAnimTo;
                visualHighProgress = clickAnimHighTo;
                clickAnimating = false;
            }
        } else {
            // 长按拖动
            float followFactor = 1.0f - (float) Math.pow(0.00005f, dt);
            visualProgress = AnimationUtil.lerp(followFactor, visualProgress, targetProgress);
            if (rangeMode) {
                visualHighProgress = AnimationUtil.lerp(followFactor, visualHighProgress, targetHighProgress);
            }
        }

        boolean hovered = isMouseInside(mouseX, mouseY);

        // 悬停与激活态进度更新
        float targetHover = (hovered || dragging) ? 1.0f : 0.0f;
        hoverProgress = approach(hoverProgress, targetHover, dt * HOVER_ANIM_SPEED);

        float targetActive = dragging ? 1.0f : 0.0f;
        activeProgress = approach(activeProgress, targetActive, dt * ACTIVE_ANIM_SPEED);

        float lowTargetActive = (dragging && (!rangeMode || activeThumb == 0)) ? 1.0f : 0.0f;
        float highTargetActive = (dragging && rangeMode && activeThumb == 1) ? 1.0f : 0.0f;
        lowThumbActiveProgress = approach(lowThumbActiveProgress, lowTargetActive, dt * ACTIVE_ANIM_SPEED);
        highThumbActiveProgress = approach(highThumbActiveProgress, highTargetActive, dt * ACTIVE_ANIM_SPEED);

        float hoverEase = easeDirection(hoverProgress, targetHover);
        float activeEase = easeDirection(activeProgress, targetActive);
        float lowActiveEase = easeDirection(lowThumbActiveProgress, lowTargetActive);
        float highActiveEase = easeDirection(highThumbActiveProgress, highTargetActive);
        float highlightEase = Math.max(hoverEase * 0.55f, activeEase);

        float panelAlpha = GuiThemeService.opacity();

        // 绘制卡片背景与边框
        int borderRgb = AnimationUtil.lerpRgb(GuiThemeService.cardBorder(), GuiThemeService.accent(), highlightEase * 0.65f);
        RenderUtil.drawSubpixelRoundedPanel(
                graphics,
                this.x, this.y, this.width, this.height,
                CARD_RADIUS, 1.0f,
                AnimationUtil.withAlpha(GuiThemeService.cardBg(), Math.round(panelAlpha * 225.0f)),
                AnimationUtil.withAlpha(borderRgb, Math.round(panelAlpha * 165.0f))
        );

        // 绘制左侧标题与右侧数值
        int labelRgb = AnimationUtil.lerpRgb(GuiThemeService.textBody(), textStrong(), hoverEase);
        RenderUtil.drawFluidSubpixelText(
                graphics,
                Component.literal(label),
                trackX, this.y + 6.0f,
                AnimationUtil.argb(labelRgb, Math.round(panelAlpha * 245.0f))
        );

        String valueText = rangeMode
                ? rangeFormatter.apply(actual.low(), actual.high())
                : formatter.apply(actual.low());
        float valueX = trackX + trackW - Minecraft.getInstance().font.width(valueText);
        int valueRgb = AnimationUtil.lerpRgb(GuiThemeService.textLabel(), GuiThemeService.accent(), highlightEase);
        RenderUtil.drawFluidSubpixelText(
                graphics,
                Component.literal(valueText),
                valueX, this.y + 6.0f,
                AnimationUtil.argb(valueRgb, Math.round(panelAlpha * 255.0f))
        );

        // 绘制轨道底槽
        float trackY = this.y + 23.0f;
        float trackH = AnimationUtil.lerp(activeEase, 4.5f, 5.5f);
        int trackBorderRgb = AnimationUtil.lerpRgb(paneBorder(), GuiThemeService.accentSoft(), highlightEase * 0.75f);

        RenderUtil.drawSubpixelRoundedPanel(
                graphics,
                trackX, trackY, trackW, trackH, trackH * 0.5f,
                AnimationUtil.withAlpha(circleBg(), Math.round(panelAlpha * 215.0f)),
                AnimationUtil.withAlpha(trackBorderRgb, Math.round(panelAlpha * 95.0f))
        );

        // 绘制轨道高亮填充条
        int hoverFillRgb = AnimationUtil.lerpRgb(rowBg(), GuiThemeService.accent(), hoverEase * 0.45f);
        int fillRgb = AnimationUtil.lerpRgb(hoverFillRgb, GuiThemeService.accent(), activeEase);
        float centerY = trackY + trackH * 0.5f;

        if (rangeMode) {
            float clampedLow = Mth.clamp(Math.min(visualProgress, visualHighProgress), 0.0f, 1.0f);
            float clampedHigh = Mth.clamp(Math.max(visualProgress, visualHighProgress), 0.0f, 1.0f);

            float lowTrackX = trackX + trackW * clampedLow;
            float highTrackX = trackX + trackW * clampedHigh;
            float fillStartX = Mth.clamp(lowTrackX - trackH * 0.5f, trackX, trackX + trackW - trackH);
            float fillEndX = Mth.clamp(highTrackX + trackH * 0.5f, fillStartX + trackH, trackX + trackW);
            RenderUtil.drawSubpixelRoundedPanel(
                    graphics,
                    fillStartX, trackY, fillEndX - fillStartX, trackH, trackH * 0.5f,
                    AnimationUtil.withAlpha(fillRgb, Math.round(panelAlpha * 240.0f)),
                    null
            );

            int hoveredThumb = hovered && !dragging ? pickClosestThumb(mouseX, trackX, trackW, clampedLow, clampedHigh) : -1;
            float lowHover = hovered ? (hoveredThumb == 0 ? hoverEase : hoverEase * 0.45f) : 0.0f;
            float highHover = hovered ? (hoveredThumb == 1 ? hoverEase : hoverEase * 0.45f) : 0.0f;

            boolean highOnTop = dragging ? (activeThumb == 1) : (hoveredThumb != 0);
            if (highOnTop) {
                drawKnob(graphics, trackX, trackW, centerY, clampedLow, lowHover, lowActiveEase, panelAlpha);
                drawKnob(graphics, trackX, trackW, centerY, clampedHigh, highHover, highActiveEase, panelAlpha);
            } else {
                drawKnob(graphics, trackX, trackW, centerY, clampedHigh, highHover, highActiveEase, panelAlpha);
                drawKnob(graphics, trackX, trackW, centerY, clampedLow, lowHover, lowActiveEase, panelAlpha);
            }
        } else {
            float clampedVisual = Mth.clamp(visualProgress, 0.0f, 1.0f);
            float fillW = Math.max(trackH, trackW * clampedVisual);

            if (clampedVisual > 0.002f) {
                RenderUtil.drawSubpixelRoundedPanel(
                        graphics,
                        trackX, trackY, fillW, trackH, trackH * 0.5f,
                        AnimationUtil.withAlpha(fillRgb, Math.round(panelAlpha * 240.0f)),
                        null
                );
            }

            drawKnob(graphics, trackX, trackW, centerY, clampedVisual, hoverEase, activeEase, panelAlpha);
        }
    }

    private void drawKnob(GuiGraphicsExtractor graphics, float trackX, float trackW, float centerY,
                          float clampedVisual, float hoverEase, float activeEase, float panelAlpha) {
        float highlightEase = Math.max(hoverEase * 0.55f, activeEase);
        float baseKnobSize = AnimationUtil.lerp(hoverEase, 7.0f, 8.8f);
        float knobSize = AnimationUtil.lerp(activeEase, baseKnobSize, 10.8f);

        float centerX = Mth.clamp(trackX + trackW * clampedVisual, trackX + knobSize * 0.5f, trackX + trackW - knobSize * 0.5f);

        if (hoverEase > 0.01f || activeEase > 0.01f) {
            float haloExpand = AnimationUtil.lerp(activeEase, 3.5f, 6.5f);
            float haloSize = knobSize + haloExpand;
            int haloAlpha = Math.round(panelAlpha * AnimationUtil.lerp(activeEase, hoverEase * 42.0f, 88.0f));
            if (haloAlpha > 2) {
                RenderUtil.drawSubpixelRoundedPanel(
                        graphics,
                        centerX - haloSize * 0.5f,
                        centerY - haloSize * 0.5f,
                        haloSize, haloSize, haloSize * 0.5f,
                        AnimationUtil.withAlpha(GuiThemeService.accent(), haloAlpha),
                        null
                );
            }
        }

        int knobIdleToHoverRgb = AnimationUtil.lerpRgb(toggleOn(), dotHover(), hoverEase);
        int knobFillRgb = AnimationUtil.lerpRgb(knobIdleToHoverRgb, textStrong(), activeEase);
        int knobBorderRgb = AnimationUtil.lerpRgb(rowBorder(), GuiThemeService.accent(), highlightEase);

        RenderUtil.drawSubpixelRoundedPanel(
                graphics,
                centerX - knobSize * 0.5f,
                centerY - knobSize * 0.5f,
                knobSize, knobSize, knobSize * 0.5f,
                AnimationUtil.lerp(activeEase, 1.0f, 1.5f),
                AnimationUtil.withAlpha(knobFillRgb, Math.round(panelAlpha * 255.0f)),
                AnimationUtil.withAlpha(knobBorderRgb, Math.round(panelAlpha * 235.0f))
        );
    }

    private static float approach(float current, float target, float stepDelta) {
        if (current < target) return Math.min(target, current + stepDelta);
        if (current > target) return Math.max(target, current - stepDelta);
        return current;
    }

    private static float easeDirection(float progress, float target) {
        return target >= 1.0f
                ? AnimationUtil.easeOutCubic(progress)
                : (1.0f - AnimationUtil.easeOutCubic(1.0f - progress));
    }

    @Override
    public boolean onMouseDown(MouseButtonEvent click, boolean doubled) {
        double globalX = click.x();
        float trackX = this.x + PADDING_X;
        float trackW = Math.max(10.0f, this.width - PADDING_X * 2.0f);

        if (click.button() == 0) {
            this.dragging = true;
            this.isDraggingMotion = false;
            this.mouseDownX = globalX;
            SliderValue current = currentSliderValue();
            this.dragStartState = current;
            this.dragRecorded = false;
            this.activeThumb = rangeMode
                    ? pickClosestThumb(globalX, trackX, trackW, normalize(current.low()), normalize(current.high()))
                    : 0;
            applyClickAt(globalX, trackX, trackW);
            return true;
        } else if (click.button() == 1) {
            // 右键平滑重置为默认值
            resetToDefault();
            return true;
        }
        return super.onMouseDown(click, doubled);
    }

    @Override
    public boolean onMouseDrag(MouseButtonEvent click, double deltaX, double deltaY) {
        if (this.dragging && click.button() == 0) {
            double globalX = click.x();
            if (!this.isDraggingMotion && Math.abs(globalX - this.mouseDownX) >= DRAG_THRESHOLD_PX) {
                this.isDraggingMotion = true;
            }
            float trackX = this.x + PADDING_X;
            float trackW = Math.max(10.0f, this.width - PADDING_X * 2.0f);
            applyDragAt(globalX, trackX, trackW);
            return true;
        }
        return super.onMouseDrag(click, deltaX, deltaY);
    }

    @Override
    public boolean onMouseUp(MouseButtonEvent click) {
        if (this.dragging && click.button() == 0) {
            double globalX = click.x();
            float trackX = this.x + PADDING_X;
            float trackW = Math.max(10.0f, this.width - PADDING_X * 2.0f);
            if (this.isDraggingMotion || Math.abs(globalX - this.mouseDownX) >= DRAG_THRESHOLD_PX) {
                this.isDraggingMotion = true;
                applyDragAt(globalX, trackX, trackW);
            }
            finishDrag();
            triggerDelayedSave();
            return true;
        }
        return super.onMouseUp(click);
    }

    private int pickClosestThumb(double mouseX, float trackX, float trackW, float lowNorm, float highNorm) {
        float ratio = Mth.clamp((float) ((mouseX - trackX) / trackW), 0.0f, 1.0f);
        float distLow = Math.abs(ratio - lowNorm);
        float distHigh = Math.abs(ratio - highNorm);
        if (Math.abs(distLow - distHigh) <= 1e-4f) {
            if (highNorm >= 0.999f) return 0;
            if (lowNorm <= 0.001f) return 1;
            return ratio < lowNorm ? 0 : 1;
        }
        return distLow < distHigh ? 0 : 1;
    }

    private SliderValue computeUpdatedValue(SliderValue current, float newValue) {
        if (!rangeMode) {
            return singleValue(newValue);
        }
        if (activeThumb == 0) {
            if (newValue > current.high()) {
                activeThumb = 1;
                return orderedRangeValue(current.high(), newValue);
            }
            return orderedRangeValue(newValue, current.high());
        } else {
            if (newValue < current.low()) {
                activeThumb = 0;
                return orderedRangeValue(newValue, current.low());
            }
            return orderedRangeValue(current.low(), newValue);
        }
    }

    private void applyClickAt(double mouseX, float trackX, float trackW) {
        SliderValue before = currentSliderValue();
        float ratio = Mth.clamp((float) ((mouseX - trackX) / trackW), 0.0f, 1.0f);
        float newValue = quantize(min + ratio * (max - min));
        SliderValue next = computeUpdatedValue(before, newValue);

        if (Float.isNaN(visualProgress)) {
            visualProgress = normalize(before.low());
        }
        if (rangeMode && Float.isNaN(visualHighProgress)) {
            visualHighProgress = normalize(before.high());
        }

        clickAnimFrom = visualProgress;
        clickAnimTo = normalize(next.low());
        clickAnimHighFrom = visualHighProgress;
        clickAnimHighTo = normalize(next.high());
        clickAnimStartMs = System.currentTimeMillis();
        clickAnimating = true;

        if (!next.sameAs(before)) {
            if (!dragRecorded && dragStartState != null) {
                recordUndoValue(dragStartState);
                dragRecorded = true;
            }
            emitValue(next);
            triggerDelayedSave();
        }
    }

    private void applyDragAt(double mouseX, float trackX, float trackW) {
        SliderValue before = currentSliderValue();
        float ratio = Mth.clamp((float) ((mouseX - trackX) / trackW), 0.0f, 1.0f);
        float newValue = quantize(min + ratio * (max - min));
        clickAnimating = false;
        SliderValue next = computeUpdatedValue(before, newValue);

        if (!next.sameAs(before)) {
            if (!dragRecorded && dragStartState != null) {
                recordUndoValue(dragStartState);
                dragRecorded = true;
            }
            emitValue(next);
            triggerDelayedSave();
        }
    }

    private float normalize(float val) {
        if (max <= min) return 0.0f;
        return Mth.clamp((val - min) / (max - min), 0.0f, 1.0f);
    }

    private float quantize(float rawValue) {
        float clamped = Mth.clamp(rawValue, min, max);
        if (step > 0.0f) {
            clamped = min + Math.round((clamped - min) / step) * step;
            clamped = Mth.clamp(clamped, min, max);
        }
        return clamped;
    }

    private float currentActualValue() {
        Float v = getter.get();
        return v != null && Float.isFinite(v) ? Mth.clamp(v, min, max) : defaultValue;
    }

    private SliderValue currentSliderValue() {
        if (!rangeMode) {
            return singleValue(currentActualValue());
        }
        Float rawLow = lowGetter.get();
        Float rawHigh = highGetter.get();
        float lo = rawLow != null && Float.isFinite(rawLow) ? Mth.clamp(rawLow, min, max) : defaultLow;
        float hi = rawHigh != null && Float.isFinite(rawHigh) ? Mth.clamp(rawHigh, min, max) : defaultHigh;
        return orderedRangeValue(lo, hi);
    }

    private static SliderValue singleValue(float val) {
        return new SliderValue(val, val);
    }

    private static SliderValue orderedRangeValue(float a, float b) {
        return a <= b ? new SliderValue(a, b) : new SliderValue(b, a);
    }

    private boolean isMouseInside(double mx, double my) {
        return mx >= this.x && mx <= this.x + this.width && my >= this.y && my <= this.y + this.height;
    }

}