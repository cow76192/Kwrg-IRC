package me.cookie.kwrg.module.modules.debug;

import me.cookie.kwrg.gui.component.PanelItemComponent;
import me.cookie.kwrg.irc.manager.BroadcastManager;
import me.cookie.kwrg.module.Category;
import me.cookie.kwrg.module.Module;

public final class BroadcastTestModule extends Module {
    public BroadcastTestModule() {
        super("broadcastTest", Category.DEBUG, PanelItemComponent.ItemType.TRIGGER);
    }

    @Override
    public void onExecute() {
        BroadcastManager.testBroadcast();
    }
}
