package me.cookie.cookieGlib;

/** 用一个 ARGB 整数保存界面颜色。 */
public record GuiColor(int argb) {

    public static final GuiColor WHITE = ofRgb(0xFFFFFF);

    /** 保留输入颜色的透明度。 */
    public static GuiColor ofArgb(int argb) {
        return new GuiColor(argb);
    }

    /** 用 RGB 构造完全不透明的颜色。 */
    public static GuiColor ofRgb(int rgb) {
        return new GuiColor(0xFF000000 | (rgb & 0xFFFFFF));
    }

}
