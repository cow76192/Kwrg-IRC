package me.cookie.kwrg.gui.component.pane;

import com.mojang.blaze3d.platform.cursor.CursorTypes;
import me.cookie.cookieGlib.GuiColor;
import me.cookie.kwrg.gui.component.BasePaneComponent;
import me.cookie.kwrg.gui.component.TertiaryPanelComponent;
import me.cookie.kwrg.gui.component.UndoablePane;
import me.cookie.kwrg.gui.theme.GuiThemeService;
import me.cookie.kwrg.gui.util.AnimationUtil;
import me.cookie.kwrg.gui.util.FontManagerHelper;
import me.cookie.kwrg.gui.util.RenderUtil;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.IMEPreeditOverlay;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.PreeditEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

public class SlotInputPaneComponent extends BasePaneComponent implements UndoablePane {

    private static final int BASE_HEIGHT = 26;
    private static final int MAX_UNDO_HISTORY = 128;

    private record UndoState(String leftValue, int leftCursor, boolean leftFocused,
                             String[] slotValues, int activeSlot, int cursorPos) {
        boolean sameValues(@Nullable UndoState other) {
            return other != null
                    && Objects.equals(this.leftValue, other.leftValue)
                    && Arrays.equals(this.slotValues, other.slotValues);
        }
    }

    private final String leftLabel;
    private final Component styledLeftLabel;

    private boolean leftEditable = false;
    private String leftValue = "";
    private String leftPlaceholder = "";
    private int leftCursor = 0;
    private boolean leftFocused = false;
    private boolean leftSelectAll = false;
    private Consumer<String> onLeftChanged = null;

    private final int slotCount;
    private final String[] slotValues;
    private final String[] slotSuffixes;
    private final Component[] styledSlotSuffixes;
    private final float[] slotFocusProgress;

    private int activeSlot = -1;
    private int cursorPos = 0;
    private boolean selectAll = false;
    private long lastActionTime = 0;

    private Consumer<String[]> onValuesChanged = null;
    private Consumer<String[]> onValuesSubmit = null;
    private Consumer<SlotInputPaneComponent> onFocusLostCallback = null;

    private final Deque<UndoState> undoStack = new ArrayDeque<>();
    private final Deque<UndoState> redoStack = new ArrayDeque<>();
    private @Nullable UndoState dragStartState = null;
    private boolean dragRecorded = false;

    private double[][] slotBounds = null;
    private double dragStep = 1.0;
    private int decimalPrecision = 0;
    private boolean isDraggingSlot = false;
    private double dragAccumulator = 0.0;
    private double dragSensitivity = 1.2;
    private double presetDragSensitivity = 16.0;

    private boolean isMultiplicative = false;
    private double dragMultiplier = 1.1;
    private boolean rangeMode = false;
    private boolean rangeEdited = false;
    private double rangeInitialMin = Double.NaN;
    private double rangeInitialMax = Double.NaN;
    private String rangeSeparator = "~";
    private Component styledRangeSeparator = FontManagerHelper.apply("~");
    private final List<String>[] slotPresets;
    private IMEPreeditOverlay preeditOverlay = null;
    private boolean hasCursorInputArea = false;
    private int cursorInputX = 0;
    private int cursorInputY = 0;
    private int cursorInputHeight = BASE_HEIGHT;

    @SuppressWarnings("unchecked")
    public SlotInputPaneComponent(String leftLabel, String[] initialValues, String[] suffixes,
                                  Consumer<String[]> onValuesSubmit, Consumer<String[]> onValuesChanged) {
        super(BASE_HEIGHT);
        this.leftLabel = leftLabel != null ? leftLabel : "";
        this.styledLeftLabel = FontManagerHelper.apply(this.leftLabel);

        int count = 1;
        if (suffixes != null && suffixes.length > 0) {
            count = suffixes.length;
        } else if (initialValues != null && initialValues.length > 0) {
            count = initialValues.length;
        }
        this.slotCount = count;

        this.slotValues = new String[count];
        this.slotSuffixes = new String[count];
        this.styledSlotSuffixes = new Component[count];
        this.slotFocusProgress = new float[count];
        this.slotPresets = (List<String>[]) new List[count];

        for (int i = 0; i < count; i++) {
            this.slotValues[i] = (initialValues != null && i < initialValues.length && initialValues[i] != null) ? initialValues[i] : "";
            this.slotSuffixes[i] = (suffixes != null && i < suffixes.length && suffixes[i] != null) ? suffixes[i] : "";
            this.styledSlotSuffixes[i] = FontManagerHelper.apply(this.slotSuffixes[i]);
            this.slotFocusProgress[i] = 0.0f;
            this.slotPresets[i] = null;
        }

        this.onValuesSubmit = onValuesSubmit;
        this.onValuesChanged = onValuesChanged;

        this.cursorStyle(CursorTypes.IBEAM);
    }

    public SlotInputPaneComponent(String leftLabel, String[] suffixes, Consumer<String[]> onValuesSubmit) {
        this(leftLabel, null, suffixes, onValuesSubmit, null);
    }

    /**
     * 在单个面板中配置整数范围 [minValue, maxValue]，并自动约束边界与 min <= max。
     */
    public SlotInputPaneComponent(String leftLabel, int minValue, int maxValue,
                                  int minBound, int maxBound, String suffix,
                                  BiConsumer<Integer, Integer> onRangeSubmit,
                                  BiConsumer<Integer, Integer> onRangeChanged) {
        this(leftLabel,
                formatInitialIntRange(minValue, maxValue, minBound, maxBound),
                new String[]{"", suffix != null ? suffix : ""},
                wrapIntRangeConsumer(minBound, maxBound, onRangeSubmit),
                wrapIntRangeConsumer(minBound, maxBound, onRangeChanged));
        int lo = Math.min(minBound, maxBound);
        int hi = Math.max(minBound, maxBound);
        this.rangeMode = true;
        this.rangeInitialMin = Mth.clamp(Math.min(minValue, maxValue), lo, hi);
        this.rangeInitialMax = Mth.clamp(Math.max(minValue, maxValue), lo, hi);
        this.bounds(new int[][]{{lo, hi}, {lo, hi}});
        this.decimalPrecision = 0;
    }

    public SlotInputPaneComponent(String leftLabel, int minValue, int maxValue,
                                  int minBound, int maxBound, String suffix,
                                  BiConsumer<Integer, Integer> onRangeSubmit) {
        this(leftLabel, minValue, maxValue, minBound, maxBound, suffix, onRangeSubmit, null);
    }

    /**
     * 在单个面板中配置小数范围 [minValue, maxValue]，并自动约束边界、小数精度与 min <= max。
     */
    public SlotInputPaneComponent(String leftLabel, double minValue, double maxValue,
                                  double minBound, double maxBound, int precision, String suffix,
                                  BiConsumer<Double, Double> onRangeSubmit,
                                  BiConsumer<Double, Double> onRangeChanged) {
        this(leftLabel,
                formatInitialDoubleRange(minValue, maxValue, minBound, maxBound, Math.max(0, precision)),
                new String[]{"", suffix != null ? suffix : ""},
                wrapDoubleRangeConsumer(minBound, maxBound, onRangeSubmit),
                wrapDoubleRangeConsumer(minBound, maxBound, onRangeChanged));
        double lo = Math.min(minBound, maxBound);
        double hi = Math.max(minBound, maxBound);
        this.rangeMode = true;
        this.rangeInitialMin = Mth.clamp(Math.min(minValue, maxValue), lo, hi);
        this.rangeInitialMax = Mth.clamp(Math.max(minValue, maxValue), lo, hi);
        this.bounds(new double[][]{{lo, hi}, {lo, hi}});
        this.decimalPrecision = Math.max(0, precision);
    }

    public SlotInputPaneComponent(String leftLabel, double minValue, double maxValue,
                                  double minBound, double maxBound, int precision, String suffix,
                                  BiConsumer<Double, Double> onRangeSubmit) {
        this(leftLabel, minValue, maxValue, minBound, maxBound, precision, suffix, onRangeSubmit, null);
    }

    private static String[] formatInitialIntRange(int minValue, int maxValue, int minBound, int maxBound) {
        int loBound = Math.min(minBound, maxBound);
        int hiBound = Math.max(minBound, maxBound);
        int lo = Mth.clamp(Math.min(minValue, maxValue), loBound, hiBound);
        int hi = Mth.clamp(Math.max(minValue, maxValue), loBound, hiBound);
        return new String[]{String.valueOf(lo), String.valueOf(hi)};
    }

    private static String[] formatInitialDoubleRange(double minValue, double maxValue, double minBound, double maxBound, int precision) {
        double loBound = Math.min(minBound, maxBound);
        double hiBound = Math.max(minBound, maxBound);
        double lo = Mth.clamp(Math.min(minValue, maxValue), loBound, hiBound);
        double hi = Mth.clamp(Math.max(minValue, maxValue), loBound, hiBound);
        return new String[]{
                String.format(Locale.ROOT, "%." + precision + "f", lo),
                String.format(Locale.ROOT, "%." + precision + "f", hi)
        };
    }

    private static Consumer<String[]> wrapIntRangeConsumer(int minBound, int maxBound, BiConsumer<Integer, Integer> consumer) {
        if (consumer == null) return null;
        int loBound = Math.min(minBound, maxBound);
        int hiBound = Math.max(minBound, maxBound);
        return values -> {
            if (values == null || values.length < 2) return;
            try {
                double a = Double.parseDouble(values[0].trim());
                double b = Double.parseDouble(values[1].trim());
                if (!Double.isFinite(a) || !Double.isFinite(b)) return;
                int v0 = Mth.clamp((int) Math.round(a), loBound, hiBound);
                int v1 = Mth.clamp((int) Math.round(b), loBound, hiBound);
                consumer.accept(Math.min(v0, v1), Math.max(v0, v1));
            } catch (NumberFormatException ignored) {}
        };
    }

    private static Consumer<String[]> wrapDoubleRangeConsumer(double minBound, double maxBound, BiConsumer<Double, Double> consumer) {
        if (consumer == null) return null;
        double loBound = Math.min(minBound, maxBound);
        double hiBound = Math.max(minBound, maxBound);
        return values -> {
            if (values == null || values.length < 2) return;
            try {
                double a = Double.parseDouble(values[0].trim());
                double b = Double.parseDouble(values[1].trim());
                if (!Double.isFinite(a) || !Double.isFinite(b)) return;
                double v0 = Mth.clamp(a, loBound, hiBound);
                double v1 = Mth.clamp(b, loBound, hiBound);
                consumer.accept(Math.min(v0, v1), Math.max(v0, v1));
            } catch (NumberFormatException ignored) {}
        };
    }

    public SlotInputPaneComponent rangeSeparator(String separator) {
        this.rangeSeparator = separator != null ? separator : "";
        this.styledRangeSeparator = FontManagerHelper.apply(this.rangeSeparator);
        return this;
    }

    public SlotInputPaneComponent leftEditable(String placeholder, String initialValue) {
        this.leftEditable = true;
        this.leftPlaceholder = placeholder != null ? placeholder : "";
        this.leftValue = initialValue != null ? initialValue : "";
        this.leftCursor = this.leftValue.length();
        return this;
    }

    public String getLeftValue() {
        return this.leftValue;
    }

    public SlotInputPaneComponent onLeftChanged(Consumer<String> onLeftChanged) {
        this.onLeftChanged = onLeftChanged;
        return this;
    }

    private void clampLeftCursor() {
        this.leftCursor = Mth.clamp(this.leftCursor, 0, this.leftValue.length());
    }

    private void notifyLeftChanged() {
        if (this.onLeftChanged != null) {
            this.onLeftChanged.accept(this.leftValue);
        }
    }

    public SlotInputPaneComponent bounds(double[][] bounds) {
        this.slotBounds = bounds;
        return this;
    }

    public SlotInputPaneComponent bounds(int[][] bounds) {
        if (bounds == null) {
            this.slotBounds = null;
            return this;
        }
        this.slotBounds = new double[bounds.length][2];
        for (int i = 0; i < bounds.length; i++) {
            if (bounds[i] != null) {
                this.slotBounds[i][0] = bounds[i][0];
                this.slotBounds[i][1] = bounds[i][1];
            }
        }
        return this;
    }

    public SlotInputPaneComponent dragStep(double step) {
        this.dragStep = step;
        this.isMultiplicative = false;
        return this;
    }

    public SlotInputPaneComponent dragMultiplier(double multiplier) {
        this.dragMultiplier = Math.max(1.0001, multiplier);
        this.isMultiplicative = true;
        return this;
    }

    public SlotInputPaneComponent dragSensitivity(double sensitivity) {
        this.dragSensitivity = Math.max(0.1, sensitivity);
        return this;
    }

    public SlotInputPaneComponent presetDragSensitivity(double sensitivity) {
        this.presetDragSensitivity = Math.max(1.0, sensitivity);
        return this;
    }

    public SlotInputPaneComponent precision(int precision) {
        this.decimalPrecision = Math.max(0, precision);
        if (isRangeModeActive()) {
            if (!this.rangeEdited && Double.isFinite(this.rangeInitialMin) && Double.isFinite(this.rangeInitialMax)) {
                this.slotValues[0] = formatSlotValue(clampSlotValue(0, this.rangeInitialMin));
                this.slotValues[1] = formatSlotValue(clampSlotValue(1, this.rangeInitialMax));
            } else {
                for (int i = 0; i < this.slotCount; i++) {
                    double val = parseSlotDouble(i);
                    if (Double.isFinite(val)) {
                        this.slotValues[i] = formatSlotValue(clampSlotValue(i, val));
                    }
                }
            }
        }
        return this;
    }

    public SlotInputPaneComponent presets(List<?> presets) {
        for (int i = 0; i < this.slotCount; i++) {
            presetSlot(i, presets);
        }
        return this;
    }

    public SlotInputPaneComponent presets(Object... presets) {
        List<String> list = new ArrayList<>();
        if (presets != null) {
            for (Object obj : presets) {
                if (obj != null) list.add(String.valueOf(obj));
            }
        }
        return presets(list);
    }

    public SlotInputPaneComponent presetSlot(int slotIndex, List<?> presets) {
        if (slotIndex >= 0 && slotIndex < this.slotCount) {
            if (presets == null || presets.isEmpty()) {
                this.slotPresets[slotIndex] = null;
            } else {
                List<String> strList = new ArrayList<>();
                for (Object obj : presets) {
                    if (obj != null) strList.add(String.valueOf(obj));
                }
                this.slotPresets[slotIndex] = strList;
            }
        }
        return this;
    }

    public SlotInputPaneComponent presetSlot(int slotIndex, Object... presets) {
        List<String> list = new ArrayList<>();
        if (presets != null) {
            for (Object obj : presets) {
                if (obj != null) list.add(String.valueOf(obj));
            }
        }
        return presetSlot(slotIndex, list);
    }

    public String[] getSlotValues() {
        return this.slotValues.clone();
    }

    public SlotInputPaneComponent setSlotValues(String[] values) {
        if (values != null) {
            this.rangeEdited = true;
            for (int i = 0; i < Math.min(this.slotCount, values.length); i++) {
                this.slotValues[i] = values[i] != null ? values[i] : "";
            }
            if (this.activeSlot >= 0 && this.activeSlot < this.slotCount) {
                this.cursorPos = this.slotValues[this.activeSlot].length();
            }
        }
        return this;
    }

    /** 以可撤销方式更新槽位值并触发变更回调（供预设或重置按钮使用）。 */
    public SlotInputPaneComponent applySlotValuesUndoable(String[] values) {
        if (values == null) return this;
        String[] next = this.slotValues.clone();
        for (int i = 0; i < Math.min(this.slotCount, values.length); i++) {
            next[i] = values[i] != null ? values[i] : "";
        }
        if (Arrays.equals(this.slotValues, next)) {
            return this;
        }
        pushUndoState();
        System.arraycopy(next, 0, this.slotValues, 0, this.slotCount);
        if (this.activeSlot >= 0 && this.activeSlot < this.slotCount) {
            this.cursorPos = this.slotValues[this.activeSlot].length();
        }
        this.selectAll = false;
        notifyValuesChanged();
        resetCursorBlink();
        return this;
    }

    public SlotInputPaneComponent onValuesChanged(Consumer<String[]> onValuesChanged) {
        this.onValuesChanged = onValuesChanged;
        return this;
    }

    public SlotInputPaneComponent onValuesSubmit(Consumer<String[]> onValuesSubmit) {
        this.onValuesSubmit = onValuesSubmit;
        return this;
    }

    public SlotInputPaneComponent onFocusLost(Consumer<SlotInputPaneComponent> onFocusLostCallback) {
        this.onFocusLostCallback = onFocusLostCallback;
        return this;
    }

    private UndoState captureUndoState() {
        return new UndoState(
                this.leftValue,
                this.leftCursor,
                this.leftFocused,
                this.slotValues.clone(),
                this.activeSlot,
                this.cursorPos
        );
    }

    private void pushUndoState() {
        pushUndoState(captureUndoState());
    }

    private void pushUndoState(UndoState snapshot) {
        if (!snapshot.sameValues(this.undoStack.peekFirst())) {
            this.undoStack.push(snapshot);
            while (this.undoStack.size() > MAX_UNDO_HISTORY) {
                this.undoStack.removeLast();
            }
            TertiaryPanelComponent owner = TertiaryPanelComponent.findOwner(this);
            if (owner != null) {
                owner.recordPaneEdit(this);
            }
        }
        this.redoStack.clear();
    }

    @Override
    public boolean canUndo() {
        return !this.undoStack.isEmpty();
    }

    @Override
    public boolean canRedo() {
        return !this.redoStack.isEmpty();
    }

    @Override
    public boolean undo() {
        if (this.undoStack.isEmpty()) return false;
        this.redoStack.push(captureUndoState());
        restoreState(this.undoStack.pop());
        return true;
    }

    @Override
    public boolean redo() {
        if (this.redoStack.isEmpty()) return false;
        this.undoStack.push(captureUndoState());
        restoreState(this.redoStack.pop());
        return true;
    }

    private void restoreState(UndoState state) {
        boolean leftChanged = !Objects.equals(this.leftValue, state.leftValue());
        boolean slotsChanged = !Arrays.equals(this.slotValues, state.slotValues());

        this.leftValue = state.leftValue();
        this.leftCursor = state.leftCursor();
        this.leftSelectAll = false;
        this.selectAll = false;

        System.arraycopy(state.slotValues(), 0, this.slotValues, 0, Math.min(this.slotCount, state.slotValues().length));
        this.cursorPos = state.cursorPos();

        if (this.focused) {
            if (this.leftEditable && state.leftFocused()) {
                this.leftFocused = true;
                this.activeSlot = -1;
            } else {
                this.leftFocused = false;
                this.activeSlot = Mth.clamp(state.activeSlot(), 0, this.slotCount - 1);
            }
        }
        clampLeftCursor();
        clampCursor();

        if (leftChanged) {
            notifyLeftChanged();
        }
        if (slotsChanged) {
            notifyValuesChanged();
        }
        resetCursorBlink();
    }

    private void finishDrag() {
        if (this.dragRecorded && this.dragStartState != null
                && captureUndoState().sameValues(this.dragStartState)
                && !this.undoStack.isEmpty()
                && this.undoStack.peekFirst().sameValues(this.dragStartState)) {
            this.undoStack.pop();
            TertiaryPanelComponent owner = TertiaryPanelComponent.findOwner(this);
            if (owner != null) {
                owner.discardLastPaneEdit(this);
            }
        }
        this.isDraggingSlot = false;
        this.dragAccumulator = 0.0;
        this.dragStartState = null;
        this.dragRecorded = false;
    }

    private boolean hasSlotPresets(int slotIndex) {
        return slotIndex >= 0 && slotIndex < this.slotCount && this.slotPresets[slotIndex] != null && !this.slotPresets[slotIndex].isEmpty();
    }

    private boolean isRangeModeActive() {
        return this.rangeMode && this.slotCount == 2;
    }

    private double parseSlotDouble(int slotIndex) {
        if (slotIndex < 0 || slotIndex >= this.slotCount) return Double.NaN;
        String cur = this.slotValues[slotIndex].trim();
        if (cur.isEmpty()) return Double.NaN;
        try {
            double val = Double.parseDouble(cur);
            return Double.isFinite(val) ? val : Double.NaN;
        } catch (NumberFormatException ignored) {
            return Double.NaN;
        }
    }

    private void enforceRangeOrderOnDrag(int draggedSlot, double newVal) {
        if (!isRangeModeActive() || hasSlotPresets(0) || hasSlotPresets(1)) return;
        int otherSlot = draggedSlot == 0 ? 1 : 0;
        double otherVal = parseSlotDouble(otherSlot);
        if (!Double.isFinite(otherVal)) {
            this.slotValues[otherSlot] = formatSlotValue(clampSlotValue(otherSlot, newVal));
            return;
        }
        if (draggedSlot == 0 && newVal > otherVal) {
            this.slotValues[1] = formatSlotValue(clampSlotValue(1, newVal));
        } else if (draggedSlot == 1 && newVal < otherVal) {
            this.slotValues[0] = formatSlotValue(clampSlotValue(0, newVal));
        }
    }

    private boolean normalizeSlotsForCommit() {
        boolean actualChanged = false;
        if (this.slotBounds != null) {
            for (int i = 0; i < this.slotCount; i++) {
                if (hasSlotPresets(i) || i >= this.slotBounds.length || this.slotBounds[i] == null) continue;

                String cur = this.slotValues[i].trim();
                if (cur.isEmpty()) {
                    this.slotValues[i] = formatSlotValue(this.slotBounds[i][0]);
                    actualChanged = true;
                } else {
                    try {
                        double val = Double.parseDouble(cur);
                        if (!Double.isFinite(val)) {
                            this.slotValues[i] = formatSlotValue(this.slotBounds[i][0]);
                            actualChanged = true;
                        } else {
                            double clamped = clampSlotValue(i, val);
                            String formatted = formatSlotValue(clamped);
                            if (!formatted.equals(cur)) {
                                this.slotValues[i] = formatted;
                                actualChanged = true;
                            }
                        }
                    } catch (NumberFormatException ignored) {
                        this.slotValues[i] = formatSlotValue(this.slotBounds[i][0]);
                        actualChanged = true;
                    }
                }
            }
        }

        if (isRangeModeActive() && !hasSlotPresets(0) && !hasSlotPresets(1)) {
            double v0 = parseSlotDouble(0);
            double v1 = parseSlotDouble(1);
            if (Double.isFinite(v0) && Double.isFinite(v1) && v0 > v1) {
                this.slotValues[0] = formatSlotValue(clampSlotValue(0, v1));
                this.slotValues[1] = formatSlotValue(clampSlotValue(1, v0));
                actualChanged = true;
            }
        }

        clampCursor();
        return actualChanged;
    }

    private record SlotLayout(float slotLineWidth, float[] slotStartX, float[] slotOccupiedW, float totalStartX, float separatorX) {}

    private SlotLayout computeSlotLayout(@Nullable Font font, float rightEdge, float textScale) {
        float slotLineWidth;
        if (this.slotCount == 1) {
            slotLineWidth = this.decimalPrecision > 0 ? 38.0f : 32.0f;
        } else if (isRangeModeActive()) {
            slotLineWidth = this.decimalPrecision > 0 ? 30.0f : 28.0f;
        } else {
            slotLineWidth = this.decimalPrecision > 0 ? 30.0f : 26.0f;
        }

        float[] slotOccupiedW = new float[this.slotCount];
        float totalSlotsW = 0.0f;
        for (int i = 0; i < this.slotCount; i++) {
            float suffixW = (font != null && this.styledSlotSuffixes[i] != null && !this.slotSuffixes[i].isEmpty())
                    ? (font.width(this.styledSlotSuffixes[i]) * textScale + 2.0f) : 0.0f;
            slotOccupiedW[i] = slotLineWidth + suffixW;
            totalSlotsW += slotOccupiedW[i];
        }

        boolean drawRangeSep = isRangeModeActive() && !this.rangeSeparator.isEmpty();
        float sepPad = 3.5f;
        float sepW = drawRangeSep
                ? (font != null ? font.width(this.styledRangeSeparator) * textScale : 6.0f)
                : 0.0f;
        float slotGap = drawRangeSep ? (sepPad * 2.0f + sepW) : 8.0f;

        if (this.slotCount > 1) {
            totalSlotsW += slotGap * (this.slotCount - 1);
        }

        float startX = rightEdge - totalSlotsW;
        float[] slotStartX = new float[this.slotCount];
        float curX = startX;
        for (int i = 0; i < this.slotCount; i++) {
            slotStartX[i] = curX;
            curX += slotOccupiedW[i] + slotGap;
        }
        float separatorX = drawRangeSep ? (slotStartX[0] + slotOccupiedW[0] + sepPad) : Float.NaN;
        return new SlotLayout(slotLineWidth, slotStartX, slotOccupiedW, startX, separatorX);
    }

    private double clampSlotValue(int slotIndex, double value) {
        if (this.slotBounds != null && slotIndex >= 0 && slotIndex < this.slotBounds.length && this.slotBounds[slotIndex] != null) {
            return Mth.clamp(value, this.slotBounds[slotIndex][0], this.slotBounds[slotIndex][1]);
        }
        return value;
    }

    private String formatSlotValue(double value) {
        if (this.decimalPrecision <= 0) {
            return String.valueOf(Math.round(value));
        }
        return String.format(Locale.ROOT, "%." + this.decimalPrecision + "f", value);
    }

    private void notifyValuesChanged() {
        this.rangeEdited = true;
        if (this.onValuesChanged != null) {
            this.onValuesChanged.accept(this.slotValues);
        }
    }

    private void clampCursor() {
        if (this.activeSlot >= 0 && this.activeSlot < this.slotCount) {
            this.cursorPos = Mth.clamp(this.cursorPos, 0, this.slotValues[this.activeSlot].length());
        } else {
            this.cursorPos = 0;
        }
    }

    private void resetCursorBlink() {
        this.lastActionTime = System.currentTimeMillis();
    }

    @Override
    public boolean preeditUpdated(@Nullable PreeditEvent event) {
        if (!this.focused) return false;
        Minecraft client = Minecraft.getInstance();
        Font font = client != null ? client.font : null;
        this.preeditOverlay = (event != null && font != null)
                ? new IMEPreeditOverlay(event, font, font.lineHeight + 1)
                : null;
        return true;
    }

    @Override
    public boolean acceptsTextInput() {
        return true;
    }

    @Override
    public ScreenRectangle textInputArea() {
        if (this.hasCursorInputArea) {
            return new ScreenRectangle(this.cursorInputX, this.cursorInputY, 2, this.cursorInputHeight);
        }
        return new ScreenRectangle(this.x() + 8, this.y() + 7, 2, BASE_HEIGHT);
    }

    @Override
    public boolean canFocus(FocusSource source) {
        return true;
    }

    @Override
    public void onFocusGained(FocusSource source) {
        super.onFocusGained(source);
        this.focused = true;
        this.hasCursorInputArea = false;
        if (this.leftEditable && this.activeSlot == -1) {
            this.leftFocused = true;
            this.leftCursor = this.leftValue.length();
            this.leftSelectAll = !this.leftValue.isEmpty();
            clampLeftCursor();
        } else {
            if (this.activeSlot == -1) {
                this.activeSlot = 0;
                this.cursorPos = this.slotValues[0].length();
                this.selectAll = !this.slotValues[0].isEmpty();
            }
            clampCursor();
        }
        resetCursorBlink();
    }

    @Override
    public void onFocusLost() {
        super.onFocusLost();
        finishDrag();
        this.focused = false;
        this.selectAll = false;
        this.leftFocused = false;
        this.leftSelectAll = false;
        this.preeditOverlay = null;
        this.hasCursorInputArea = false;

        boolean actualChanged = normalizeSlotsForCommit();
        if (actualChanged) {
            notifyValuesChanged();
        }
        this.activeSlot = -1;
        if (this.onFocusLostCallback != null) {
            this.onFocusLostCallback.accept(this);
        }
    }

    @Override
    protected void renderPaneContent(GuiGraphicsExtractor graphics, Font font, float halfW, float halfH,
                                     float textStartY, float textScale, float delta) {
        if (!this.leftEditable && !this.leftLabel.isEmpty()) {
            graphics.pose().pushMatrix();
            graphics.pose().translate(-halfW + 8.0f, textStartY);
            graphics.pose().scale(textScale, textScale);
            RenderUtil.drawText(graphics, this.styledLeftLabel, 0, 0, 1.0f, AnimationUtil.opaqueArgb(GuiThemeService.textLabel()));
            graphics.pose().popMatrix();
        }

        SlotLayout layout = computeSlotLayout(font, halfW - 8.0f, textScale);
        float slotLineWidth = layout.slotLineWidth();
        float startX = layout.totalStartX();
        boolean blink = (System.currentTimeMillis() - this.lastActionTime < 300) || (System.currentTimeMillis() % 1000 < 500);
        int cursorAbsX = this.x() + 8;
        int cursorAbsY = this.y() + 7;

        if (this.leftEditable) {
            String text = this.leftValue.isEmpty() ? this.leftPlaceholder : this.leftValue;
            int leftStartX = (int) (-halfW + 8.0f);
            int maxTextWidth = Math.max(10, (int) (startX - leftStartX - 4.0f));
            int maxFontWidth = Math.max(1, (int) (maxTextWidth / textScale));
            Component styled = FontManagerHelper.apply(text);
            if (font.width(styled) > maxFontWidth) {
                String clipped = font.plainSubstrByWidth(text, Math.max(1, maxFontWidth - 6));
                styled = FontManagerHelper.apply(clipped + "…");
            }
            int textColor = this.leftValue.isEmpty()
                    ? AnimationUtil.opaqueArgb(GuiThemeService.textFaint())
                    : AnimationUtil.opaqueArgb(this.leftFocused ? GuiThemeService.textStrong() : GuiThemeService.textBody());

            graphics.pose().pushMatrix();
            graphics.pose().translate(leftStartX, textStartY);
            graphics.pose().scale(textScale, textScale);

            if (this.focused && this.leftFocused && this.leftSelectAll && !this.leftValue.isEmpty()) {
                graphics.fill(0, -1, Math.min(font.width(styled), maxFontWidth), font.lineHeight, AnimationUtil.argb(GuiThemeService.accent(), 120));
            }
            RenderUtil.drawText(graphics, styled, 0, 0, 1.0f, textColor);

            if (this.focused && this.leftFocused) {
                String prefix = this.leftValue.substring(0, Math.min(this.leftCursor, this.leftValue.length()));
                int prefixW = prefix.isEmpty() ? 0 : font.width(FontManagerHelper.apply(prefix));
                cursorAbsX = this.x() + 8 + (int) (Math.min(prefixW, maxFontWidth) * textScale);
                if (blink && !this.leftSelectAll && prefixW <= maxFontWidth) {
                    graphics.fill(prefixW, -1, prefixW + 1, font.lineHeight, AnimationUtil.opaqueArgb(GuiThemeService.textStrong()));
                }
            }
            graphics.pose().popMatrix();
        }

        for (int i = 0; i < this.slotCount; i++) {
            boolean isCurFocused = (this.focused && this.activeSlot == i);

            float targetProgress = isCurFocused ? 1.0f : 0.0f;
            this.slotFocusProgress[i] = Mth.clamp(this.slotFocusProgress[i] + (targetProgress - this.slotFocusProgress[i]) * delta * 0.45f, 0.0f, 1.0f);
            float ease = AnimationUtil.easeOutCubic(this.slotFocusProgress[i]);

            float lineX1 = layout.slotStartX()[i];
            float lineY = textStartY + font.lineHeight * textScale + 1.5f;
            float lineH = 1.5f;
            float lineR = 0.75f;

            GuiColor baseLineColor = GuiColor.ofArgb(AnimationUtil.opaqueArgb(GuiThemeService.lineBase()));
            RenderUtil.drawSubpixelRoundedPanel(graphics, lineX1, lineY, slotLineWidth, lineH, lineR, baseLineColor, null);

            if (ease > 0.005f) {
                float centerLineX = lineX1 + slotLineWidth / 2.0f;
                float halfSpread = (slotLineWidth / 2.0f) * ease;
                float activeWidth = halfSpread * 2.0f;
                float activeX = centerLineX - halfSpread;
                float activeH = 2.0f;
                float activeR = 1.0f;
                GuiColor activeLineColor = AnimationUtil.withAlpha(GuiThemeService.accent(), (int) (255 * ease));
                RenderUtil.drawSubpixelRoundedPanel(graphics, activeX, lineY - 0.25f, activeWidth, activeH, activeR, activeLineColor, null);
            }

            String val = this.slotValues[i];

            graphics.pose().pushMatrix();
            graphics.pose().scale(textScale, textScale);

            float localSlotCenterX = (lineX1 + slotLineWidth / 2.0f) / textScale;
            float localTextY = textStartY / textScale;

            if (val.isEmpty()) {
                Component dash = Component.literal("_");
                float dashW = font.width(dash);
                RenderUtil.drawText(graphics, dash, localSlotCenterX - dashW / 2.0f, localTextY, 1.0f, AnimationUtil.opaqueArgb(GuiThemeService.textDim()));
            } else {
                Component styledVal = FontManagerHelper.apply(val);
                float valW = font.width(styledVal);
                float textDrawX = localSlotCenterX - valW / 2.0f;

                if (isCurFocused && this.selectAll) {
                    int selectBgColor = AnimationUtil.argb(GuiThemeService.accent(), 120);
                    graphics.fill((int) (textDrawX - 1), (int) (localTextY - 1), (int) (textDrawX + valW + 1), (int) (localTextY + font.lineHeight), selectBgColor);
                }

                int valTextColor = AnimationUtil.opaqueArgb(isCurFocused
                        ? GuiThemeService.textStrong()
                        : GuiThemeService.textBody());
                RenderUtil.drawText(graphics, styledVal, textDrawX, localTextY, 1.0f, valTextColor);
            }

            if (isCurFocused) {
                float prefixW = val.isEmpty() ? 0.0f : font.width(FontManagerHelper.apply(val.substring(0, Math.min(this.cursorPos, val.length()))));
                float totalW = val.isEmpty() ? 0.0f : font.width(FontManagerHelper.apply(val));
                float cursorDrawX = (lineX1 + slotLineWidth / 2.0f) / textScale - totalW / 2.0f + prefixW;
                cursorAbsX = this.x() + (int) (halfW + cursorDrawX * textScale);

                if (blink && !this.selectAll) {
                    graphics.fill((int) cursorDrawX, (int) localTextY - 1, (int) cursorDrawX + 1, (int) (localTextY + font.lineHeight), AnimationUtil.opaqueArgb(GuiThemeService.textStrong()));
                }
            }

            graphics.pose().popMatrix();

            if (this.styledSlotSuffixes[i] != null && !this.slotSuffixes[i].isEmpty()) {
                graphics.pose().pushMatrix();
                graphics.pose().translate(lineX1 + slotLineWidth + 2.0f, textStartY);
                graphics.pose().scale(textScale, textScale);
                RenderUtil.drawText(graphics, this.styledSlotSuffixes[i], 0, 0, 1.0f, AnimationUtil.opaqueArgb(GuiThemeService.textMuted()));
                graphics.pose().popMatrix();
            }

            if (i == 0 && !Float.isNaN(layout.separatorX())) {
                graphics.pose().pushMatrix();
                graphics.pose().translate(layout.separatorX(), textStartY);
                graphics.pose().scale(textScale, textScale);
                RenderUtil.drawText(graphics, this.styledRangeSeparator, 0, 0, 1.0f, AnimationUtil.opaqueArgb(GuiThemeService.textMuted()));
                graphics.pose().popMatrix();
            }
        }

        if (this.focused) {
            this.cursorInputX = cursorAbsX;
            this.cursorInputY = cursorAbsY;
            this.cursorInputHeight = font.lineHeight;
            this.hasCursorInputArea = true;
            if (this.preeditOverlay != null) {
                this.preeditOverlay.updateInputPosition(cursorAbsX, cursorAbsY);
                graphics.setPreeditOverlay(this.preeditOverlay);
            }
        }
    }

    @Override
    public boolean onMouseDrag(MouseButtonEvent click, double deltaX, double deltaY) {
        if (click.button() == 0 && this.activeSlot >= 0 && this.activeSlot < this.slotCount) {
            this.dragAccumulator += deltaX;

            if (!this.isDraggingSlot && Math.abs(this.dragAccumulator) >= 2.0) {
                this.isDraggingSlot = true;
                this.selectAll = false;
                this.dragStartState = captureUndoState();
                this.dragRecorded = false;
            }

            if (this.isDraggingSlot) {
                boolean hasPreset = hasSlotPresets(this.activeSlot);
                double sensitivity = hasPreset ? this.presetDragSensitivity : this.dragSensitivity;

                int deltaStep = (int) (this.dragAccumulator / sensitivity);
                if (deltaStep != 0) {
                    this.dragAccumulator -= deltaStep * sensitivity;

                    String oldVal = this.slotValues[this.activeSlot];
                    String nextVal;
                    double draggedNumericVal = Double.NaN;
                    if (hasPreset) {
                        List<String> presets = this.slotPresets[this.activeSlot];
                        String currentStr = oldVal.trim();
                        int currentIndex = presets.indexOf(currentStr);

                        if (currentIndex == -1) {
                            for (int idx = 0; idx < presets.size(); idx++) {
                                if (presets.get(idx).equalsIgnoreCase(currentStr)) {
                                    currentIndex = idx;
                                    break;
                                }
                            }
                        }

                        if (currentIndex == -1) {
                            currentIndex = deltaStep > 0 ? -1 : presets.size();
                        }

                        int newIndex = Mth.clamp(currentIndex + deltaStep, 0, presets.size() - 1);
                        nextVal = presets.get(newIndex);
                    } else if (this.isMultiplicative) {
                        String currentStr = oldVal.trim();
                        double currentVal = 0.0;
                        if (!currentStr.isEmpty()) {
                            try {
                                currentVal = Double.parseDouble(currentStr);
                            } catch (NumberFormatException ignored) {}
                        }

                        if (Math.abs(currentVal) < 1e-9) {
                            currentVal = (deltaStep > 0 ? 1 : -1) * (this.dragStep > 0 ? this.dragStep : 1.0);
                            deltaStep = deltaStep > 0 ? deltaStep - 1 : deltaStep + 1;
                        }

                        double factor = Math.pow(this.dragMultiplier, Math.abs(deltaStep));
                        double newVal = deltaStep > 0 ? (currentVal * factor) : (currentVal / factor);
                        newVal = clampSlotValue(this.activeSlot, newVal);
                        draggedNumericVal = newVal;
                        nextVal = formatSlotValue(newVal);
                    } else {
                        String currentStr = oldVal.trim();
                        double currentVal = 0.0;
                        if (!currentStr.isEmpty()) {
                            try {
                                currentVal = Double.parseDouble(currentStr);
                            } catch (NumberFormatException ignored) {}
                        }

                        double newVal = currentVal + deltaStep * this.dragStep;
                        newVal = clampSlotValue(this.activeSlot, newVal);
                        draggedNumericVal = newVal;
                        nextVal = formatSlotValue(newVal);
                    }

                    if (!nextVal.equals(oldVal)) {
                        if (!this.dragRecorded && this.dragStartState != null) {
                            pushUndoState(this.dragStartState);
                            this.dragRecorded = true;
                        }
                        this.slotValues[this.activeSlot] = nextVal;
                        if (Double.isFinite(draggedNumericVal)) {
                            enforceRangeOrderOnDrag(this.activeSlot, draggedNumericVal);
                        }
                        this.cursorPos = nextVal.length();
                        notifyValuesChanged();
                        resetCursorBlink();
                    }
                }
                return true;
            }
        }
        return super.onMouseDrag(click, deltaX, deltaY);
    }

    @Override
    public boolean onMouseUp(MouseButtonEvent click) {
        if (click.button() == 0 && this.isDraggingSlot) {
            finishDrag();
            this.selectAll = false;
            return true;
        }
        return super.onMouseUp(click);
    }

    @Override
    public boolean onMouseDown(MouseButtonEvent click, boolean doubled) {
        if (super.onMouseDown(click, doubled)) return true;

        if (click.button() == 0) {
            this.focused = true;
            this.preeditOverlay = null;
            resetCursorBlink();

            double localX = click.x() - this.x();

            Minecraft client = Minecraft.getInstance();
            Font font = client != null ? client.font : null;
            float textScale = DEFAULT_TEXT_SCALE;
            SlotLayout layout = computeSlotLayout(font, this.width() - 8.0f, textScale);
            float startX = layout.totalStartX();

            if (this.leftEditable && localX < startX - 4.0f) {
                this.leftFocused = true;
                this.activeSlot = -1;
                this.leftCursor = this.leftValue.length();
                this.leftSelectAll = !this.leftValue.isEmpty();
                this.selectAll = false;
                this.isDraggingSlot = false;
                this.hasCursorInputArea = false;
                resetCursorBlink();
                return true;
            }
            this.leftFocused = false;

            int clickedSlot = -1;
            for (int i = 0; i < this.slotCount; i++) {
                float slotStart = layout.slotStartX()[i];
                float slotEnd = slotStart + layout.slotOccupiedW()[i];
                if (localX >= slotStart - 3.0f && localX <= slotEnd + 3.0f) {
                    clickedSlot = i;
                    break;
                }
            }
            if (clickedSlot == -1 && isRangeModeActive() && localX >= startX - 3.0f) {
                float mid = (layout.slotStartX()[0] + layout.slotLineWidth() + layout.slotStartX()[1]) * 0.5f;
                clickedSlot = localX <= mid ? 0 : 1;
            }

            if (clickedSlot != -1) {
                this.activeSlot = clickedSlot;
            } else if (this.activeSlot == -1) {
                this.activeSlot = 0;
            }

            this.isDraggingSlot = false;
            this.dragAccumulator = 0.0;

            this.cursorPos = this.slotValues[this.activeSlot].length();
            this.selectAll = !this.slotValues[this.activeSlot].isEmpty();
            this.hasCursorInputArea = false;
            clampCursor();
            return true;
        }
        return false;
    }

    @Override
    public boolean onCharTyped(CharacterEvent input) {
        if (this.leftEditable && this.focused && this.leftFocused) {
            this.preeditOverlay = null;
            int codepoint = input.codepoint();
            if (codepoint >= 32 && codepoint != 127) {
                String base = this.leftSelectAll ? "" : this.leftValue;
                int insertPos = this.leftSelectAll ? 0 : Mth.clamp(this.leftCursor, 0, base.length());
                if (base.length() < 64) {
                    String inserted = new String(Character.toChars(codepoint));
                    String candidate = base.substring(0, insertPos) + inserted + base.substring(insertPos);
                    if (!candidate.equals(this.leftValue)) {
                        pushUndoState();
                        this.leftValue = candidate;
                        this.leftCursor = insertPos + inserted.length();
                        this.leftSelectAll = false;
                        notifyLeftChanged();
                    } else {
                        this.leftSelectAll = false;
                        this.leftCursor = insertPos + inserted.length();
                    }
                }
                resetCursorBlink();
                return true;
            }
            return super.onCharTyped(input);
        }

        if (!this.focused || this.activeSlot < 0 || this.activeSlot >= this.slotCount) return false;
        this.preeditOverlay = null;
        int codepoint = input.codepoint();
        if (codepoint >= 32 && codepoint != 127) {
            String curVal = this.selectAll ? "" : this.slotValues[this.activeSlot];
            int insertPos = this.selectAll ? 0 : Mth.clamp(this.cursorPos, 0, curVal.length());

            boolean hasBounds = this.slotBounds != null
                    && this.activeSlot < this.slotBounds.length
                    && this.slotBounds[this.activeSlot] != null;

            if (hasBounds) {
                boolean isDigit = codepoint >= '0' && codepoint <= '9';
                boolean isDot = (codepoint == '.' && this.decimalPrecision > 0 && !curVal.contains("."));
                boolean isMinus = (codepoint == '-' && insertPos == 0 && !curVal.contains("-") && this.slotBounds[this.activeSlot][0] < 0);

                if (!isDigit && !isDot && !isMinus) return false;
            }

            String inserted = new String(Character.toChars(codepoint));
            String candidate = curVal.substring(0, insertPos) + inserted + curVal.substring(insertPos);
            int nextCursor = insertPos + inserted.length();

            if (hasBounds) {
                if (!candidate.equals("-") && !candidate.equals(".") && !candidate.equals("-.")) {
                    try {
                        double num = Double.parseDouble(candidate);
                        double max = this.slotBounds[this.activeSlot][1];
                        if (num > max) {
                            candidate = formatSlotValue(max);
                            nextCursor = candidate.length();
                        }
                    } catch (NumberFormatException ignored) {
                        return false;
                    }
                }
            }

            boolean changed = !candidate.equals(this.slotValues[this.activeSlot]);
            if (changed) {
                pushUndoState();
            }
            this.selectAll = false;
            this.cursorPos = nextCursor;
            this.slotValues[this.activeSlot] = candidate;
            if (changed) {
                notifyValuesChanged();
            }
            resetCursorBlink();
            return true;
        }
        return super.onCharTyped(input);
    }

    private boolean handleLeftKey(KeyEvent input) {
        clampLeftCursor();

        if (input.key() == GLFW.GLFW_KEY_ENTER || input.key() == GLFW.GLFW_KEY_KP_ENTER) {
            if (this.onValuesSubmit != null) {
                this.onValuesSubmit.accept(this.slotValues);
            }
            this.leftSelectAll = false;
            return true;
        }

        boolean ctrl = input.hasControlDown();
        boolean shift = input.hasShiftDown();

        if (ctrl && !shift && input.key() == GLFW.GLFW_KEY_Z) {
            if (undo()) {
                TertiaryPanelComponent owner = TertiaryPanelComponent.findOwner(this);
                if (owner != null) owner.syncDirectPaneUndo(this);
                return true;
            }
            return false;
        }

        if ((ctrl && input.key() == GLFW.GLFW_KEY_Y) || (ctrl && shift && input.key() == GLFW.GLFW_KEY_Z)) {
            if (redo()) {
                TertiaryPanelComponent owner = TertiaryPanelComponent.findOwner(this);
                if (owner != null) owner.syncDirectPaneRedo(this);
                return true;
            }
            return false;
        }

        if (input.key() == GLFW.GLFW_KEY_TAB) {
            this.leftFocused = false;
            this.preeditOverlay = null;
            this.activeSlot = shift ? this.slotCount - 1 : 0;
            this.cursorPos = this.slotValues[this.activeSlot].length();
            this.selectAll = !this.slotValues[this.activeSlot].isEmpty();
            resetCursorBlink();
            return true;
        }

        if (ctrl && input.key() == GLFW.GLFW_KEY_A) {
            this.leftSelectAll = !this.leftValue.isEmpty();
            return true;
        }

        if (input.key() == GLFW.GLFW_KEY_LEFT) {
            this.leftSelectAll = false;
            if (this.leftCursor > 0) this.leftCursor--;
            resetCursorBlink();
            return true;
        }

        if (input.key() == GLFW.GLFW_KEY_RIGHT) {
            this.leftSelectAll = false;
            if (this.leftCursor < this.leftValue.length()) this.leftCursor++;
            resetCursorBlink();
            return true;
        }

        if (input.key() == GLFW.GLFW_KEY_HOME) {
            this.leftSelectAll = false;
            this.leftCursor = 0;
            resetCursorBlink();
            return true;
        }

        if (input.key() == GLFW.GLFW_KEY_END) {
            this.leftSelectAll = false;
            this.leftCursor = this.leftValue.length();
            resetCursorBlink();
            return true;
        }

        if (input.key() == GLFW.GLFW_KEY_BACKSPACE) {
            if (this.leftSelectAll) {
                if (!this.leftValue.isEmpty()) {
                    pushUndoState();
                    this.leftValue = "";
                    this.leftCursor = 0;
                    this.leftSelectAll = false;
                    notifyLeftChanged();
                } else {
                    this.leftSelectAll = false;
                }
            } else if (this.leftCursor > 0) {
                pushUndoState();
                this.leftValue = this.leftValue.substring(0, this.leftCursor - 1) + this.leftValue.substring(this.leftCursor);
                this.leftCursor--;
                notifyLeftChanged();
            }
            resetCursorBlink();
            return true;
        }

        if (input.key() == GLFW.GLFW_KEY_DELETE) {
            if (this.leftSelectAll) {
                if (!this.leftValue.isEmpty()) {
                    pushUndoState();
                    this.leftValue = "";
                    this.leftCursor = 0;
                    this.leftSelectAll = false;
                    notifyLeftChanged();
                } else {
                    this.leftSelectAll = false;
                }
            } else if (this.leftCursor < this.leftValue.length()) {
                pushUndoState();
                this.leftValue = this.leftValue.substring(0, this.leftCursor) + this.leftValue.substring(this.leftCursor + 1);
                notifyLeftChanged();
            }
            resetCursorBlink();
            return true;
        }

        if (ctrl && input.key() == GLFW.GLFW_KEY_V) {
            Minecraft client = Minecraft.getInstance();
            String clip = client != null ? client.keyboardHandler.getClipboard() : null;
            if (clip != null && !clip.isEmpty()) {
                String clean = clip.replaceAll("[\r\n]", "");
                String base = this.leftSelectAll ? "" : this.leftValue;
                int insertPos = this.leftSelectAll ? 0 : this.leftCursor;
                String candidate = base.substring(0, insertPos) + clean + base.substring(insertPos);
                if (candidate.length() > 64) {
                    candidate = candidate.substring(0, 64);
                }
                if (!candidate.equals(this.leftValue)) {
                    pushUndoState();
                    this.leftValue = candidate;
                    this.leftCursor = Math.min(candidate.length(), insertPos + clean.length());
                    this.leftSelectAll = false;
                    notifyLeftChanged();
                }
            }
            resetCursorBlink();
            return true;
        }

        if (ctrl && input.key() == GLFW.GLFW_KEY_C) {
            Minecraft client = Minecraft.getInstance();
            if (client != null) {
                client.keyboardHandler.setClipboard(this.leftValue);
            }
            return true;
        }

        if (ctrl && input.key() == GLFW.GLFW_KEY_X) {
            if (!this.leftValue.isEmpty()) {
                Minecraft client = Minecraft.getInstance();
                if (client != null) {
                    client.keyboardHandler.setClipboard(this.leftValue);
                }
                pushUndoState();
                this.leftValue = "";
                this.leftCursor = 0;
                this.leftSelectAll = false;
                notifyLeftChanged();
                resetCursorBlink();
            }
            return true;
        }

        return super.onKeyPress(input);
    }

    @Override
    public boolean onKeyPress(KeyEvent input) {
        if (!this.focused) return false;
        if (this.leftEditable && this.leftFocused) return handleLeftKey(input);

        // 回车提交
        if (input.key() == GLFW.GLFW_KEY_ENTER || input.key() == GLFW.GLFW_KEY_KP_ENTER) {
            if (isRangeModeActive()) {
                UndoState beforeNormalize = captureUndoState();
                if (normalizeSlotsForCommit()) {
                    pushUndoState(beforeNormalize);
                    notifyValuesChanged();
                }
            }
            if (this.onValuesSubmit != null) {
                this.onValuesSubmit.accept(this.slotValues);
            }
            this.selectAll = false;
            return true;
        }

        boolean ctrl = input.hasControlDown();
        boolean shift = input.hasShiftDown();

        // 撤销 (Ctrl + Z)
        if (ctrl && !shift && input.key() == GLFW.GLFW_KEY_Z) {
            if (undo()) {
                TertiaryPanelComponent owner = TertiaryPanelComponent.findOwner(this);
                if (owner != null) owner.syncDirectPaneUndo(this);
                return true;
            }
            return false;
        }

        // 重做 (Ctrl + Y 或 Ctrl + Shift + Z)
        if ((ctrl && input.key() == GLFW.GLFW_KEY_Y) || (ctrl && shift && input.key() == GLFW.GLFW_KEY_Z)) {
            if (redo()) {
                TertiaryPanelComponent owner = TertiaryPanelComponent.findOwner(this);
                if (owner != null) owner.syncDirectPaneRedo(this);
                return true;
            }
            return false;
        }

        // Tab / Shift+Tab 跨槽切换
        if (input.key() == GLFW.GLFW_KEY_TAB && this.slotCount > 1) {
            if (shift) {
                this.activeSlot = (this.activeSlot - 1 + this.slotCount) % this.slotCount;
            } else {
                this.activeSlot = (this.activeSlot + 1) % this.slotCount;
            }
            this.preeditOverlay = null;
            this.cursorPos = this.slotValues[this.activeSlot].length();
            this.selectAll = !this.slotValues[this.activeSlot].isEmpty();
            resetCursorBlink();
            return true;
        }

        // 全选 Ctrl+A
        if (ctrl && input.key() == GLFW.GLFW_KEY_A) {
            if (this.activeSlot >= 0 && this.activeSlot < this.slotCount && !this.slotValues[this.activeSlot].isEmpty()) {
                this.selectAll = true;
            }
            return true;
        }

        // 左右移动
        if (input.key() == GLFW.GLFW_KEY_LEFT) {
            if (this.selectAll) {
                this.selectAll = false;
                this.cursorPos = 0;
            } else if (this.cursorPos > 0) {
                this.cursorPos--;
            } else if (this.activeSlot > 0) {
                this.activeSlot--;
                this.cursorPos = this.slotValues[this.activeSlot].length();
            }
            resetCursorBlink();
            return true;
        }

        if (input.key() == GLFW.GLFW_KEY_RIGHT) {
            if (this.selectAll) {
                this.selectAll = false;
                this.cursorPos = this.slotValues[this.activeSlot].length();
            } else if (this.cursorPos < this.slotValues[this.activeSlot].length()) {
                this.cursorPos++;
            } else if (this.activeSlot < this.slotCount - 1) {
                this.activeSlot++;
                this.cursorPos = 0;
            }
            resetCursorBlink();
            return true;
        }

        // Backspace
        if (input.key() == GLFW.GLFW_KEY_BACKSPACE && this.activeSlot >= 0 && this.activeSlot < this.slotCount) {
            if (this.selectAll) {
                if (!this.slotValues[this.activeSlot].isEmpty()) {
                    pushUndoState();
                    this.slotValues[this.activeSlot] = "";
                    this.cursorPos = 0;
                    this.selectAll = false;
                    notifyValuesChanged();
                } else {
                    this.selectAll = false;
                }
                resetCursorBlink();
                return true;
            }

            String cur = this.slotValues[this.activeSlot];
            clampCursor();
            if (this.cursorPos > 0) {
                pushUndoState();
                this.slotValues[this.activeSlot] = cur.substring(0, this.cursorPos - 1) + cur.substring(this.cursorPos);
                this.cursorPos--;
                notifyValuesChanged();
                resetCursorBlink();
            } else if (this.activeSlot > 0) {
                this.activeSlot--;
                this.cursorPos = this.slotValues[this.activeSlot].length();
                resetCursorBlink();
            }
            return true;
        }

        // Delete
        if (input.key() == GLFW.GLFW_KEY_DELETE && this.activeSlot >= 0 && this.activeSlot < this.slotCount) {
            if (this.selectAll) {
                if (!this.slotValues[this.activeSlot].isEmpty()) {
                    pushUndoState();
                    this.slotValues[this.activeSlot] = "";
                    this.cursorPos = 0;
                    this.selectAll = false;
                    notifyValuesChanged();
                } else {
                    this.selectAll = false;
                }
                resetCursorBlink();
                return true;
            }

            String cur = this.slotValues[this.activeSlot];
            clampCursor();
            if (this.cursorPos < cur.length()) {
                pushUndoState();
                this.slotValues[this.activeSlot] = cur.substring(0, this.cursorPos) + cur.substring(this.cursorPos + 1);
                notifyValuesChanged();
                resetCursorBlink();
            }
            return true;
        }

        // 剪贴板支持
        if (ctrl && input.key() == GLFW.GLFW_KEY_V && this.activeSlot >= 0 && this.activeSlot < this.slotCount) {
            Minecraft client = Minecraft.getInstance();
            String clip = client != null ? client.keyboardHandler.getClipboard() : null;
            if (clip != null && !clip.isEmpty()) {
                String cleanClip = clip.replaceAll("[\r\n]", "").trim();
                String cur = this.selectAll ? "" : this.slotValues[this.activeSlot];
                int insertPos = this.selectAll ? 0 : Mth.clamp(this.cursorPos, 0, cur.length());
                String candidate = cur.substring(0, insertPos) + cleanClip + cur.substring(insertPos);
                int nextCursor = insertPos + cleanClip.length();

                boolean hasBounds = this.slotBounds != null
                        && this.activeSlot < this.slotBounds.length
                        && this.slotBounds[this.activeSlot] != null;
                if (hasBounds && !candidate.isEmpty()) {
                    if (this.decimalPrecision == 0 && candidate.contains(".")) return true;
                    if (this.slotBounds[this.activeSlot][0] >= 0 && candidate.contains("-")) return true;
                    try {
                        double num = Double.parseDouble(candidate);
                        if (!Double.isFinite(num)) return true;
                        double max = this.slotBounds[this.activeSlot][1];
                        if (num > max) {
                            candidate = formatSlotValue(max);
                            nextCursor = candidate.length();
                        }
                    } catch (NumberFormatException ignored) {
                        return true;
                    }
                }

                if (!candidate.equals(this.slotValues[this.activeSlot])) {
                    pushUndoState();
                    this.slotValues[this.activeSlot] = candidate;
                    this.cursorPos = nextCursor;
                    this.selectAll = false;
                    notifyValuesChanged();
                    resetCursorBlink();
                }
            }
            return true;
        }

        if (ctrl && input.key() == GLFW.GLFW_KEY_C && this.activeSlot >= 0 && this.activeSlot < this.slotCount) {
            Minecraft client = Minecraft.getInstance();
            if (client != null) {
                client.keyboardHandler.setClipboard(this.slotValues[this.activeSlot]);
            }
            return true;
        }

        if (ctrl && input.key() == GLFW.GLFW_KEY_X && this.activeSlot >= 0 && this.activeSlot < this.slotCount) {
            if (!this.slotValues[this.activeSlot].isEmpty()) {
                Minecraft client = Minecraft.getInstance();
                if (client != null) {
                    client.keyboardHandler.setClipboard(this.slotValues[this.activeSlot]);
                }
                pushUndoState();
                this.slotValues[this.activeSlot] = "";
                this.cursorPos = 0;
                this.selectAll = false;
                notifyValuesChanged();
                resetCursorBlink();
            }
            return true;
        }

        return super.onKeyPress(input);
    }
}