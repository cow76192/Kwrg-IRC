package me.cookie.kwrg.gui.component.route;

import me.cookie.kwrg.gui.util.FontManagerHelper;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

public class RouteTextInput extends EditBox {
    public RouteTextInput(int width, int height, int maxLength, Component label) {
        super(FontManagerHelper.getGuiInputFont(), 0, 0, width, height, label);
        setBordered(false);
        setTextShadow(false);
        setMaxLength(maxLength);
    }

    public void layout(int x, int y, int width) {
        setX(x);
        setY(y);
        setWidth(width);
    }
}
