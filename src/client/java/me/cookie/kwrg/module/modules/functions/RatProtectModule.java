package me.cookie.kwrg.module.modules.functions;

import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;
import me.cookie.kwrg.ratprotect.RatProtectScreen;

import java.util.function.Consumer;

/** A settings trigger. Opening or closing the overlay never toggles protection. */
public final class RatProtectModule extends Module {
    public RatProtectModule() {
        super("RatProtect", Category.FUNCTIONS, PanelItemComponent.ItemType.TRIGGER);
    }

    @Override public void onExecute() {
        RatProtectScreen.openFrom(null);
    }

    @Override public PanelItemComponent createPanelItem(Consumer<PanelItemComponent> openTertiaryCallback) {
        return new PanelItemComponent(getName(), getType(), (item, click) -> RatProtectScreen.openFrom(item),
                null, this::isActive);
    }
}
