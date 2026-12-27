package me.cookie.kwrg.gui.component;

/**
 * 支持 Ctrl+Z 撤销与 Ctrl+Y / Ctrl+Shift+Z 重做的配置面板控件。
 */
public interface UndoablePane {

    boolean undo();

    boolean redo();

    boolean canUndo();

    boolean canRedo();
}
