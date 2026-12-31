package me.cookie.kwrg.gui.component.pane;

import com.mojang.blaze3d.platform.cursor.CursorTypes;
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
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

public class TextInputPaneComponent extends BasePaneComponent implements UndoablePane {

    private static final int BASE_HEIGHT = 26;
    private static final int MAX_UNDO_HISTORY = 128;

    private final String placeholder;
    private final Component styledPlaceholder;
    private final String rightHint;
    private final Component styledRightHint;
    private float cachedRightHintWidth = 0.0f;

    private final Consumer<String> onEnterSubmit;
    private Consumer<String> onTextChanged = null;
    private String text = "";

    // 光标与选区管理
    private int cursorPos = 0;
    private int selectionAnchor = 0;
    private boolean isDraggingSelection = false;
    private long lastActionTime = 0;

    // 候选补全与撤销栈
    private List<String> suggestions = List.of();
    private List<String> tabCandidates = List.of();
    private int tabIndex = -1;
    private final Deque<UndoState> undoStack = new ArrayDeque<>();
    private final Deque<UndoState> redoStack = new ArrayDeque<>();

    private boolean readOnly = false;
    private Runnable onReadOnlyClick = null;
    private float rightHintAlpha = 0.0f;

    private boolean dirty = true;
    private int lastLayoutWidth = -1;
    private final List<LineInfo> cachedLines = new ArrayList<>();

    private IMEPreeditOverlay preeditOverlay = null;
    private boolean hasCursorInputArea = false;
    private int cursorInputX = 0;
    private int cursorInputY = 0;
    private int cursorInputHeight = BASE_HEIGHT;

    private record UndoState(String text, int cursorPos, int selectionAnchor) {}

    public TextInputPaneComponent(String placeholder, Consumer<String> onEnterSubmit) {
        this(placeholder, onEnterSubmit, "");
    }

    public TextInputPaneComponent(String placeholder, Consumer<String> onEnterSubmit, String rightHint) {
        super(BASE_HEIGHT);
        this.placeholder = placeholder != null ? placeholder : "";
        this.styledPlaceholder = FontManagerHelper.apply(this.placeholder);

        this.rightHint = rightHint != null ? rightHint : "";
        this.styledRightHint = FontManagerHelper.apply(this.rightHint);

        this.onEnterSubmit = onEnterSubmit;
        this.cursorStyle(CursorTypes.IBEAM);
    }

    public TextInputPaneComponent asButton(String text, Runnable onReadOnlyClick) {
        this.readOnly = true;
        this.text = text != null ? text : "";
        this.cursorPos = this.text.length();
        this.selectionAnchor = this.cursorPos;
        this.onReadOnlyClick = onReadOnlyClick;
        this.cursorStyle(CursorTypes.POINTING_HAND);
        clearHistory();
        clearTabCycle();
        markDirty();
        return this;
    }

    public TextInputPaneComponent setText(String text) {
        this.text = text != null ? text : "";
        this.cursorPos = this.text.length();
        this.selectionAnchor = this.cursorPos;
        clearHistory();
        clearTabCycle();
        markDirty();
        notifyTextChanged();
        return this;
    }

    /** 以可撤销方式替换文本并触发变更回调（供预设、重置、快捷清空使用）。 */
    public TextInputPaneComponent applyTextUndoable(String text) {
        String next = text != null ? text : "";
        if (next.equals(this.text)) {
            return this;
        }
        pushUndoState();
        this.text = next;
        this.cursorPos = this.text.length();
        this.selectionAnchor = this.cursorPos;
        clearTabCycle();
        notifyTextChanged();
        resetCursorBlink();
        return this;
    }

    /** 仅同步文本显示，不清空撤销栈也不触发 onTextChanged（供组合撤销/预设同步使用）。 */
    public TextInputPaneComponent replaceTextSilent(String text) {
        this.text = text != null ? text : "";
        this.cursorPos = this.text.length();
        this.selectionAnchor = this.cursorPos;
        clearTabCycle();
        markDirty();
        resetCursorBlink();
        return this;
    }

    /** 更新自动补全候选，候选内容相同时保留当前的 Tab 循环。 */
    public TextInputPaneComponent setSuggestions(List<String> suggestions) {
        List<String> next;
        if (suggestions == null || suggestions.isEmpty()) {
            next = List.of();
        } else {
            List<String> cleaned = new ArrayList<>(suggestions.size());
            for (String s : suggestions) {
                if (s != null && !s.isBlank() && !cleaned.contains(s)) {
                    cleaned.add(s);
                }
            }
            next = List.copyOf(cleaned);
        }
        if (!this.suggestions.equals(next)) {
            this.suggestions = next;
            clearTabCycle();
        }
        return this;
    }

    public String getText() {
        return this.text;
    }

    public int getCursorPos() {
        return this.cursorPos;
    }

    public TextInputPaneComponent setCursorPos(int cursorPos) {
        this.cursorPos = cursorPos;
        clampCursor();
        this.selectionAnchor = this.cursorPos;
        clearTabCycle();
        resetCursorBlink();
        return this;
    }

    public TextInputPaneComponent onTextChanged(Consumer<String> onTextChanged) {
        this.onTextChanged = onTextChanged;
        return this;
    }

    // ==================== 选区工具方法 ====================

    public int getSelectionStart() {
        return Math.min(this.cursorPos, this.selectionAnchor);
    }

    public int getSelectionEnd() {
        return Math.max(this.cursorPos, this.selectionAnchor);
    }

    public boolean hasSelection() {
        return this.cursorPos != this.selectionAnchor;
    }

    public String getSelectedText() {
        if (!hasSelection()) return "";
        return this.text.substring(getSelectionStart(), getSelectionEnd());
    }

    public void selectAll() {
        this.selectionAnchor = 0;
        this.cursorPos = this.text.length();
        clearTabCycle();
        resetCursorBlink();
    }

    public void clearSelection() {
        this.selectionAnchor = this.cursorPos;
    }

    /** 用一次编辑替换选区，避免更新回调看到中间的删除状态。 */
    private void replaceSelection(String replacement) {
        clampCursor();
        int start = getSelectionStart();
        int end = getSelectionEnd();
        this.text = this.text.substring(0, start) + replacement + this.text.substring(end);
        this.cursorPos = start + replacement.length();
        this.selectionAnchor = this.cursorPos;
        notifyTextChanged();
        resetCursorBlink();
    }

    // 补全与撤销逻辑
    private void pushUndoState() {
        UndoState current = new UndoState(this.text, this.cursorPos, this.selectionAnchor);
        if (!current.equals(this.undoStack.peekFirst())) {
            this.undoStack.push(current);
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

    private void clearHistory() {
        this.undoStack.clear();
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
        this.redoStack.push(new UndoState(this.text, this.cursorPos, this.selectionAnchor));
        UndoState prev = this.undoStack.pop();
        restoreState(prev);
        return true;
    }

    @Override
    public boolean redo() {
        if (this.redoStack.isEmpty()) return false;
        this.undoStack.push(new UndoState(this.text, this.cursorPos, this.selectionAnchor));
        UndoState next = this.redoStack.pop();
        restoreState(next);
        return true;
    }

    private void restoreState(UndoState state) {
        this.text = state.text();
        this.cursorPos = state.cursorPos();
        this.selectionAnchor = this.focused ? state.selectionAnchor() : this.cursorPos;
        clearTabCycle();
        clampCursor();
        notifyTextChanged();
        resetCursorBlink();
    }

    private void clearTabCycle() {
        this.tabCandidates = List.of();
        this.tabIndex = -1;
    }

    private boolean isTabCycling() {
        return !this.tabCandidates.isEmpty()
                && this.tabIndex >= 0
                && this.tabIndex < this.tabCandidates.size()
                && this.text.equals(this.tabCandidates.get(this.tabIndex));
    }

    private boolean canShowAutocomplete() {
        return !this.readOnly
                && this.focused
                && !this.text.isEmpty()
                && !hasSelection()
                && this.cursorPos == this.text.length()
                && this.preeditOverlay == null;
    }

    private List<String> findMatches(String query) {
        if (this.suggestions.isEmpty() || query == null || query.isEmpty()) {
            return List.of();
        }
        String lowerQuery = query.toLowerCase(Locale.ROOT);
        List<String> prefixMatches = new ArrayList<>();
        List<String> containsMatches = new ArrayList<>();

        for (String candidate : this.suggestions) {
            String lowerCandidate = candidate.toLowerCase(Locale.ROOT);
            if (lowerCandidate.startsWith(lowerQuery)) {
                if (!lowerCandidate.equals(lowerQuery) || !candidate.equals(query)) {
                    prefixMatches.add(candidate);
                }
            } else if (lowerCandidate.contains(lowerQuery)) {
                containsMatches.add(candidate);
            }
        }

        List<String> matches = new ArrayList<>(prefixMatches.size() + containsMatches.size());
        matches.addAll(prefixMatches);
        matches.addAll(containsMatches);
        return matches;
    }

    private String getActiveGhostText() {
        if (!canShowAutocomplete() || isTabCycling()) {
            return "";
        }
        List<String> matches = findMatches(this.text);
        if (matches.isEmpty()) {
            return "";
        }
        String best = matches.get(0);
        if (best.toLowerCase(Locale.ROOT).startsWith(this.text.toLowerCase(Locale.ROOT))) {
            return best.substring(this.text.length());
        }
        return "  → " + best;
    }

    private boolean handleTabAutocomplete(boolean reverse) {
        if (this.suggestions.isEmpty() || this.preeditOverlay != null) {
            return false;
        }

        if (isTabCycling()) {
            if (this.tabCandidates.size() <= 1) {
                return true;
            }
            int step = reverse ? -1 : 1;
            this.tabIndex = Math.floorMod(this.tabIndex + step, this.tabCandidates.size());
            applyCompletion(this.tabCandidates.get(this.tabIndex));
            return true;
        }

        if (!canShowAutocomplete()) {
            return false;
        }

        List<String> matches = findMatches(this.text);
        if (matches.isEmpty()) {
            return false;
        }

        pushUndoState();
        this.tabCandidates = matches;
        this.tabIndex = reverse ? matches.size() - 1 : 0;
        applyCompletion(this.tabCandidates.get(this.tabIndex));
        return true;
    }

    private void applyCompletion(String candidate) {
        this.text = candidate;
        this.cursorPos = candidate.length();
        this.selectionAnchor = this.cursorPos;
        clampCursor();
        notifyTextChanged();
        resetCursorBlink();
    }

    private static String trimToWidth(Font font, String value, int maxWidth) {
        if (value.isEmpty() || maxWidth <= 0) return "";
        if (font.width(FontManagerHelper.apply(value)) <= maxWidth) return value;

        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            String next = sb.toString() + c;
            if (font.width(FontManagerHelper.apply(next)) > maxWidth) {
                break;
            }
            sb.append(c);
        }
        return sb.toString();
    }

    private void markDirty() {
        this.dirty = true;
    }

    private void notifyTextChanged() {
        markDirty();
        if (this.onTextChanged != null) {
            this.onTextChanged.accept(this.text);
        }
    }

    private void clampCursor() {
        this.cursorPos = Mth.clamp(this.cursorPos, 0, this.text.length());
        this.selectionAnchor = Mth.clamp(this.selectionAnchor, 0, this.text.length());
    }

    private void resetCursorBlink() {
        this.lastActionTime = System.currentTimeMillis();
    }

    @Override
    public boolean preeditUpdated(@Nullable PreeditEvent event) {
        if (!this.focused || this.readOnly) return false;
        Minecraft client = Minecraft.getInstance();
        Font font = client != null ? client.font : null;
        this.preeditOverlay = (event != null && font != null)
                ? new IMEPreeditOverlay(event, font, font.lineHeight + 1)
                : null;
        return true;
    }

    @Override
    public boolean acceptsTextInput() {
        return !this.readOnly;
    }

    @Override
    public @Nullable ScreenRectangle textInputArea() {
        if (this.readOnly) return null;
        if (this.hasCursorInputArea) {
            return new ScreenRectangle(this.cursorInputX, this.cursorInputY, 2, this.cursorInputHeight);
        }
        return new ScreenRectangle(this.x() + 8, this.y() + 7, 2, BASE_HEIGHT);
    }

    @Override
    public boolean canFocus(FocusSource source) {
        return !this.readOnly;
    }

    @Override
    public void onFocusGained(FocusSource source) {
        super.onFocusGained(source);
        if (!this.readOnly) {
            this.focused = true;
            this.hasCursorInputArea = false;
            clampCursor();
            resetCursorBlink();
        }
    }

    @Override
    public void onFocusLost() {
        super.onFocusLost();
        this.focused = false;
        this.isDraggingSelection = false;
        this.preeditOverlay = null;
        this.hasCursorInputArea = false;
        clearTabCycle();
        clearSelection();
    }

    @Override
    protected int borderBaseRgb() {
        return this.focused
                ? GuiThemeService.paneBorderFocused()
                : (this.readOnly ? GuiThemeService.paneBorderReadOnly() : GuiThemeService.paneBorder());
    }

    // ==================== 物理 Shift 键判定 ====================

    private static boolean isShiftPressed() {
        long handle = Minecraft.getInstance().getWindow().handle();
        return GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_LEFT_SHIFT) == GLFW.GLFW_PRESS
                || GLFW.glfwGetKey(handle, GLFW.GLFW_KEY_RIGHT_SHIFT) == GLFW.GLFW_PRESS;
    }

    // ==================== 排版与换行缓存 ====================

    private record LineInfo(int start, int end, String text, Component styledText) {}

    private void updateLayoutCache(Font font, int stableWidth) {
        if (!this.dirty && this.lastLayoutWidth == stableWidth) return;

        this.cachedLines.clear();
        this.lastLayoutWidth = stableWidth;
        this.dirty = false;

        if (!this.rightHint.isEmpty() && this.cachedRightHintWidth == 0.0f) {
            this.cachedRightHintWidth = font.width(this.styledRightHint);
        }

        if (this.text.isEmpty()) {
            this.cachedLines.add(new LineInfo(0, 0, "", Component.literal("")));
            this.targetHeight = BASE_HEIGHT;
            return;
        }

        Component styledText = FontManagerHelper.apply(this.text);
        List<FormattedCharSequence> wrappedLines = font.split(styledText, stableWidth);
        if (wrappedLines.isEmpty()) {
            this.cachedLines.add(new LineInfo(0, 0, "", Component.literal("")));
            this.targetHeight = BASE_HEIGHT;
            return;
        }

        int searchIdx = 0;
        for (int i = 0; i < wrappedLines.size(); i++) {
            FormattedCharSequence seq = wrappedLines.get(i);
            String seqStr = sequenceToString(seq);
            int start = this.text.indexOf(seqStr, searchIdx);
            if (start == -1) start = searchIdx;

            int end;
            String lineStr;
            if (i == wrappedLines.size() - 1) {
                end = this.text.length();
                lineStr = this.text.substring(start);
            } else {
                end = Mth.clamp(start + seqStr.length(), start, this.text.length());
                lineStr = this.text.substring(start, end);
            }

            Component styledLine = FontManagerHelper.apply(lineStr);
            this.cachedLines.add(new LineInfo(start, end, lineStr, styledLine));
            searchIdx = end;
        }

        int lineCount = Math.max(1, this.cachedLines.size());
        this.targetHeight = BASE_HEIGHT + (lineCount - 1) * font.lineHeight;
    }

    private int getCursorLineIndex(List<LineInfo> lines) {
        clampCursor();
        for (int i = 0; i < lines.size(); i++) {
            LineInfo line = lines.get(i);
            if (i == lines.size() - 1 || this.cursorPos < line.end) {
                return i;
            }
            LineInfo next = lines.get(i + 1);
            if (this.cursorPos < next.start) {
                return i;
            }
        }
        return Math.max(0, lines.size() - 1);
    }

    private int getCharIndexAtX(Font font, String lineText, int targetX) {
        if (lineText.isEmpty() || targetX <= 0) return 0;
        int prevW = 0;
        for (int i = 1; i <= lineText.length(); i++) {
            int curW = font.width(FontManagerHelper.apply(lineText.substring(0, i)));
            int midPoint = (prevW + curW) / 2;
            if (targetX < midPoint) return i - 1;
            prevW = curW;
        }
        return lineText.length();
    }

    private int getCharIndexAt(Font font, double localX, double localY) {
        if (this.text.isEmpty()) return 0;

        float textScale = DEFAULT_TEXT_SCALE;
        double textRelX = (localX - 8.0) / textScale;
        double textRelY = (localY - 7.0) / textScale;

        updateLayoutCache(font, Math.max(154, this.width() - 16));
        if (this.cachedLines.isEmpty()) return this.text.length();

        int lineIdx = (int) (textRelY / font.lineHeight);
        if (lineIdx < 0) return 0;
        if (lineIdx >= this.cachedLines.size()) return this.text.length();

        LineInfo targetLine = this.cachedLines.get(lineIdx);
        int lineWidth = font.width(targetLine.styledText);

        if (textRelX <= 0) {
            return targetLine.start;
        } else if (textRelX >= lineWidth) {
            return (lineIdx == this.cachedLines.size() - 1) ? this.text.length() : targetLine.end;
        } else {
            int charIdx = getCharIndexAtX(font, targetLine.text, (int) textRelX);
            return targetLine.start + charIdx;
        }
    }

    @Override
    protected void renderPaneContent(GuiGraphicsExtractor graphics, Font font, float halfW, float halfH,
                                     float textStartY, float textScale, float delta) {
        int stableWidth = Math.max(154, this.width() - 16);
        updateLayoutCache(font, stableWidth);

        boolean blink = (System.currentTimeMillis() - this.lastActionTime < 300) || (System.currentTimeMillis() % 1000 < 500);
        boolean showCursor = !this.readOnly && this.focused && blink;
        int textColor = AnimationUtil.opaqueArgb(this.readOnly
                ? (this.hovered ? GuiThemeService.textStrong() : GuiThemeService.textReadOnly())
                : (this.focused ? GuiThemeService.textStrong() : GuiThemeService.textBody()));

        int cursorLineIdx = getCursorLineIndex(this.cachedLines);
        int selStart = getSelectionStart();
        int selEnd = getSelectionEnd();
        boolean hasSel = hasSelection();
        String ghostText = getActiveGhostText();

        if (this.text.isEmpty() && !this.focused && !this.placeholder.isEmpty()) {
            graphics.pose().pushMatrix();
            graphics.pose().translate(-halfW + 8.0f, textStartY);
            graphics.pose().scale(textScale, textScale);
            RenderUtil.drawText(graphics, this.styledPlaceholder, 0, 0, 1.0f, AnimationUtil.opaqueArgb(GuiThemeService.textFaint()));
            graphics.pose().popMatrix();
        } else {
            int maxLineWidth = (int) (Math.max(154.0f, this.width() - 16.0f) / textScale);
            for (int i = 0; i < this.cachedLines.size(); i++) {
                LineInfo line = this.cachedLines.get(i);
                float curLineY = (int) (textStartY + i * font.lineHeight);

                graphics.pose().pushMatrix();
                graphics.pose().translate(-halfW + 8.0f, curLineY);
                graphics.pose().scale(textScale, textScale);

                if (hasSel) {
                    int overlapStart = Math.max(selStart, line.start);
                    int overlapEnd = Math.min(selEnd, line.end);

                    if (overlapStart < overlapEnd) {
                        int lineOffsetStart = overlapStart - line.start;
                        int lineOffsetEnd = overlapEnd - line.start;

                        String preSub = line.text.substring(0, lineOffsetStart);
                        String selSub = line.text.substring(lineOffsetStart, lineOffsetEnd);

                        int hX1 = preSub.isEmpty() ? 0 : font.width(FontManagerHelper.apply(preSub));
                        int hX2 = hX1 + font.width(FontManagerHelper.apply(selSub));

                        graphics.fill(hX1, -1, hX2, font.lineHeight, AnimationUtil.argb(GuiThemeService.selectionTint(), 110));
                    }
                }

                RenderUtil.drawText(graphics, line.styledText, 0, 0, 1.0f, textColor);

                if (i == this.cachedLines.size() - 1 && !ghostText.isEmpty()) {
                    int lineWidth = line.text.isEmpty() ? 0 : font.width(line.styledText);
                    int availableWidth = maxLineWidth - lineWidth;
                    String fittedGhost = trimToWidth(font, ghostText, availableWidth);
                    if (!fittedGhost.isEmpty()) {
                        Component styledGhost = FontManagerHelper.apply(fittedGhost);
                        int ghostColor = AnimationUtil.argb(GuiThemeService.textFaint(), 180);
                        RenderUtil.drawText(graphics, styledGhost, lineWidth, 0, 1.0f, ghostColor);
                    }
                }

                if (showCursor && i == cursorLineIdx) {
                    int offsetInLine = Mth.clamp(this.cursorPos - line.start, 0, line.text.length());
                    String subStr = line.text.substring(0, offsetInLine);
                    int cursorX = subStr.isEmpty() ? 0 : font.width(FontManagerHelper.apply(subStr));
                    graphics.fill(cursorX, -1, cursorX + 1, font.lineHeight, AnimationUtil.opaqueArgb(GuiThemeService.textStrong()));
                }

                graphics.pose().popMatrix();
            }
        }

        if (this.focused && this.preeditOverlay != null) {
            graphics.setPreeditOverlay(this.preeditOverlay);
        }

        if (this.focused && !this.readOnly) {
            int curLineIdx = getCursorLineIndex(this.cachedLines);
            int cursorOffsetInLineX = 0;
            if (curLineIdx >= 0 && curLineIdx < this.cachedLines.size()) {
                LineInfo curLine = this.cachedLines.get(curLineIdx);
                int offsetInLine = Mth.clamp(this.cursorPos - curLine.start, 0, curLine.text.length());
                String subStr = curLine.text.substring(0, offsetInLine);
                cursorOffsetInLineX = subStr.isEmpty() ? 0 : font.width(FontManagerHelper.apply(subStr));
            }

            int cursorAbsX = this.x() + 8 + (int) (cursorOffsetInLineX * DEFAULT_TEXT_SCALE);
            int cursorAbsY = this.y() + 7 + (int) (curLineIdx * font.lineHeight);
            this.cursorInputX = cursorAbsX;
            this.cursorInputY = cursorAbsY;
            this.cursorInputHeight = font.lineHeight;
            this.hasCursorInputArea = true;

            if (this.preeditOverlay != null) {
                this.preeditOverlay.updateInputPosition(cursorAbsX, cursorAbsY);
                graphics.setPreeditOverlay(this.preeditOverlay);
            }
        }

        drawRightHint(graphics, font, halfW, textStartY, textScale, this.width(), !ghostText.isEmpty(), delta);
    }

    private void drawRightHint(GuiGraphicsExtractor graphics, Font font, float halfW, float textStartY,
                               float textScale, int width, boolean hasGhostText, float delta) {
        if (this.rightHint.isEmpty()) return;

        float scaledHintW = this.cachedRightHintWidth * textScale;
        float firstLineW = this.cachedLines.isEmpty() ? 0.0f : (font.width(this.cachedLines.get(0).styledText) * textScale);

        boolean hasSpace = !hasGhostText
                && (this.cachedLines.size() <= 1)
                && (!this.text.isEmpty() || this.placeholder.isEmpty())
                && ((width - 16.0f - firstLineW - 24.0f) >= scaledHintW);

        float targetAlpha = hasSpace ? 1.0f : 0.0f;
        this.rightHintAlpha = Mth.clamp(this.rightHintAlpha + (targetAlpha - this.rightHintAlpha) * delta * 0.40f, 0.0f, 1.0f);

        if (this.rightHintAlpha > 0.02f) {
            int alpha = (int) (255 * this.rightHintAlpha);
            int color = AnimationUtil.argb(GuiThemeService.textFaint(), alpha);

            graphics.pose().pushMatrix();
            graphics.pose().translate(halfW - 8.0f, textStartY);
            graphics.pose().scale(textScale, textScale);
            RenderUtil.drawRightAlignedText(graphics, this.styledRightHint, 0, 0, 1.0f, color);
            graphics.pose().popMatrix();
        }
    }

    @Override
    public boolean onMouseDown(MouseButtonEvent click, boolean doubled) {
        if (super.onMouseDown(click, doubled)) return true;

        if (this.readOnly) {
            if (click.button() == 0 && this.onReadOnlyClick != null) {
                this.onReadOnlyClick.run();
                return true;
            }
            return false;
        }

        if (click.button() == 0) {
            this.focused = true;
            this.hasCursorInputArea = false;
            clearTabCycle();
            resetCursorBlink();

            double localX = click.x() - this.x();
            double localY = click.y() - this.y();

            Minecraft client = Minecraft.getInstance();
            Font font = client != null ? client.font : null;
            int clickedIdx = font != null ? getCharIndexAt(font, localX, localY) : this.text.length();

            this.cursorPos = clickedIdx;
            if (!click.hasShiftDown() && (client == null || !isShiftPressed())) {
                this.selectionAnchor = clickedIdx;
            }

            this.isDraggingSelection = true;
            clampCursor();
            return true;
        }
        return false;
    }

    @Override
    public boolean onMouseDrag(MouseButtonEvent click, double deltaX, double deltaY) {
        if (this.isDraggingSelection && !this.readOnly && this.focused) {
            var font = Minecraft.getInstance().font;
            double localX = click.x() - this.x();
            double localY = click.y() - this.y();

            this.cursorPos = getCharIndexAt(font, localX, localY);
            clampCursor();
            resetCursorBlink();
            return true;
        }
        return super.onMouseDrag(click, deltaX, deltaY);
    }

    @Override
    public boolean onMouseUp(MouseButtonEvent click) {
        if (this.isDraggingSelection) {
            this.isDraggingSelection = false;
            return true;
        }
        return super.onMouseUp(click);
    }

    @Override
    public boolean onCharTyped(CharacterEvent input) {
        if (this.readOnly || !this.focused) return false;
        this.preeditOverlay = null;
        int codepoint = input.codepoint();

        if (codepoint >= 32 && codepoint != 127) {
            pushUndoState();
            clearTabCycle();
            replaceSelection(new String(Character.toChars(codepoint)));
            return true;
        }
        return super.onCharTyped(input);
    }

    @Override
    public boolean onKeyPress(KeyEvent input) {
        if (!this.focused || this.readOnly) return false;

        // 回车提交
        if (input.key() == GLFW.GLFW_KEY_ENTER || input.key() == GLFW.GLFW_KEY_KP_ENTER) {
            String val = this.text.trim();
            clearTabCycle();
            if (this.onEnterSubmit != null) {
                this.onEnterSubmit.accept(val);
            }
            clearSelection();
            return true;
        }

        boolean shift = input.hasShiftDown();
        boolean ctrl = input.hasControlDown();

        // Tab 补全 ( Tab / Shift+Tab 切换候选)
        if (input.key() == GLFW.GLFW_KEY_TAB && !ctrl) {
            if (handleTabAutocomplete(shift)) {
                return true;
            }
        }

        // 撤销填充 / 编辑 (Ctrl + Z)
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

        // 全选 Ctrl+A
        if (ctrl && input.key() == GLFW.GLFW_KEY_A) {
            selectAll();
            return true;
        }

        // 光标左移
        if (input.key() == GLFW.GLFW_KEY_LEFT) {
            clearTabCycle();
            if (shift) {
                this.cursorPos = ctrl ? findPreviousWord(this.text, this.cursorPos) : Math.max(0, this.cursorPos - 1);
            } else {
                if (hasSelection()) {
                    this.cursorPos = getSelectionStart();
                    this.selectionAnchor = this.cursorPos;
                } else {
                    this.cursorPos = ctrl ? findPreviousWord(this.text, this.cursorPos) : Math.max(0, this.cursorPos - 1);
                    this.selectionAnchor = this.cursorPos;
                }
            }
            resetCursorBlink();
            return true;
        }

        // 光标右移
        if (input.key() == GLFW.GLFW_KEY_RIGHT) {
            clearTabCycle();
            if (shift) {
                this.cursorPos = ctrl ? findNextWord(this.text, this.cursorPos) : Math.min(this.text.length(), this.cursorPos + 1);
            } else {
                if (hasSelection()) {
                    this.cursorPos = getSelectionEnd();
                    this.selectionAnchor = this.cursorPos;
                } else {
                    this.cursorPos = ctrl ? findNextWord(this.text, this.cursorPos) : Math.min(this.text.length(), this.cursorPos + 1);
                    this.selectionAnchor = this.cursorPos;
                }
            }
            resetCursorBlink();
            return true;
        }

        // 光标上移 / 下移 / Home / End（仅在这些导航键按需更新行缓存，避免无客户端测试环境 NPE）
        if (input.key() == GLFW.GLFW_KEY_UP || input.key() == GLFW.GLFW_KEY_DOWN
                || input.key() == GLFW.GLFW_KEY_HOME || input.key() == GLFW.GLFW_KEY_END) {
            Minecraft client = Minecraft.getInstance();
            Font font = client != null ? client.font : null;
            if (font != null) {
                updateLayoutCache(font, Math.max(154, this.width() - 16));
            }

            if (input.key() == GLFW.GLFW_KEY_UP) {
                clearTabCycle();
                if (font != null && !this.cachedLines.isEmpty()) {
                    int curLineIdx = getCursorLineIndex(this.cachedLines);
                    if (curLineIdx > 0) {
                        LineInfo curLine = this.cachedLines.get(curLineIdx);
                        LineInfo prevLine = this.cachedLines.get(curLineIdx - 1);
                        int curOffset = Mth.clamp(this.cursorPos - curLine.start, 0, curLine.text.length());
                        int targetX = font.width(FontManagerHelper.apply(curLine.text.substring(0, curOffset)));
                        int prevOffset = getCharIndexAtX(font, prevLine.text, targetX);
                        this.cursorPos = prevLine.start + prevOffset;
                    } else {
                        this.cursorPos = 0;
                    }
                } else {
                    this.cursorPos = 0;
                }
                if (!shift) {
                    this.selectionAnchor = this.cursorPos;
                }
                clampCursor();
                resetCursorBlink();
                return true;
            }

            if (input.key() == GLFW.GLFW_KEY_DOWN) {
                clearTabCycle();
                if (font != null && !this.cachedLines.isEmpty()) {
                    int curLineIdx = getCursorLineIndex(this.cachedLines);
                    if (curLineIdx < this.cachedLines.size() - 1) {
                        LineInfo curLine = this.cachedLines.get(curLineIdx);
                        LineInfo nextLine = this.cachedLines.get(curLineIdx + 1);
                        int curOffset = Mth.clamp(this.cursorPos - curLine.start, 0, curLine.text.length());
                        int targetX = font.width(FontManagerHelper.apply(curLine.text.substring(0, curOffset)));
                        int nextOffset = getCharIndexAtX(font, nextLine.text, targetX);
                        this.cursorPos = nextLine.start + nextOffset;
                    } else {
                        this.cursorPos = this.text.length();
                    }
                } else {
                    this.cursorPos = this.text.length();
                }
                if (!shift) {
                    this.selectionAnchor = this.cursorPos;
                }
                clampCursor();
                resetCursorBlink();
                return true;
            }

            if (input.key() == GLFW.GLFW_KEY_HOME) {
                clearTabCycle();
                if (ctrl || this.cachedLines.isEmpty()) {
                    this.cursorPos = 0;
                } else {
                    int curLineIdx = getCursorLineIndex(this.cachedLines);
                    this.cursorPos = this.cachedLines.get(curLineIdx).start;
                }
                if (!shift) {
                    this.selectionAnchor = this.cursorPos;
                }
                clampCursor();
                resetCursorBlink();
                return true;
            }

            clearTabCycle();
            if (ctrl || this.cachedLines.isEmpty()) {
                this.cursorPos = this.text.length();
            } else {
                int curLineIdx = getCursorLineIndex(this.cachedLines);
                this.cursorPos = this.cachedLines.get(curLineIdx).end;
            }
            if (!shift) {
                this.selectionAnchor = this.cursorPos;
            }
            clampCursor();
            resetCursorBlink();
            return true;
        }

        // Backspace
        if (input.key() == GLFW.GLFW_KEY_BACKSPACE) {
            clearTabCycle();
            if (hasSelection()) {
                pushUndoState();
                replaceSelection("");
                return true;
            }
            clampCursor();
            if (this.cursorPos > 0) {
                pushUndoState();
                this.text = this.text.substring(0, this.cursorPos - 1) + this.text.substring(this.cursorPos);
                this.cursorPos--;
                this.selectionAnchor = this.cursorPos;
                notifyTextChanged();
                resetCursorBlink();
            }
            return true;
        }

        // Delete
        if (input.key() == GLFW.GLFW_KEY_DELETE) {
            clearTabCycle();
            if (hasSelection()) {
                pushUndoState();
                replaceSelection("");
                return true;
            }
            clampCursor();
            if (this.cursorPos < this.text.length()) {
                pushUndoState();
                this.text = this.text.substring(0, this.cursorPos) + this.text.substring(this.cursorPos + 1);
                notifyTextChanged();
                resetCursorBlink();
            }
            return true;
        }

        // 剪贴板粘贴 (Ctrl + V)
        if (ctrl && input.key() == GLFW.GLFW_KEY_V) {
            Minecraft client = Minecraft.getInstance();
            String clip = client != null ? client.keyboardHandler.getClipboard() : null;
            if (clip != null && !clip.isEmpty()) {
                String cleanClip = clip.replaceAll("[\r\n]", "");
                if (!cleanClip.isEmpty() || hasSelection()) {
                    pushUndoState();
                    clearTabCycle();
                    replaceSelection(cleanClip);
                }
            }
            return true;
        }

        // 复制 (Ctrl + C)
        if (ctrl && input.key() == GLFW.GLFW_KEY_C) {
            Minecraft client = Minecraft.getInstance();
            if (client != null && hasSelection()) {
                client.keyboardHandler.setClipboard(getSelectedText());
            }
            return true;
        }

        // 剪切 (Ctrl + X)
        if (ctrl && input.key() == GLFW.GLFW_KEY_X) {
            if (!this.readOnly && hasSelection()) {
                pushUndoState();
                clearTabCycle();
                Minecraft client = Minecraft.getInstance();
                if (client != null) {
                    client.keyboardHandler.setClipboard(getSelectedText());
                }
                replaceSelection("");
            }
            return true;
        }

        return super.onKeyPress(input);
    }

    private static String sequenceToString(FormattedCharSequence sequence) {
        StringBuilder sb = new StringBuilder();
        sequence.accept((index, style, codePoint) -> {
            sb.appendCodePoint(codePoint);
            return true;
        });
        return sb.toString();
    }

    private static int findPreviousWord(String text, int cursor) {
        int pos = cursor - 1;
        while (pos > 0 && Character.isWhitespace(text.charAt(pos))) pos--;
        while (pos > 0 && !Character.isWhitespace(text.charAt(pos - 1))) pos--;
        return Math.max(0, pos);
    }

    private static int findNextWord(String text, int cursor) {
        int pos = cursor;
        int len = text.length();
        while (pos < len && !Character.isWhitespace(text.charAt(pos))) pos++;
        while (pos < len && Character.isWhitespace(text.charAt(pos))) pos++;
        return Math.min(len, pos);
    }
}
