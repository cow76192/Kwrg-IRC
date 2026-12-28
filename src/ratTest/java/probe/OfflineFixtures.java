package probe;

import org.objectweb.asm.tree.ClassNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import java.util.List;
import java.util.Set;

/** Do not alter gameplay if the test JAR is accidentally put into an ordinary installation. */
public final class OfflineFixtures implements IMixinConfigPlugin {
    private boolean active;
    @Override public void onLoad(String pkg) {
        active = Boolean.getBoolean("ratprotect.synthetic")
                && StackWalker.getInstance().walk(s -> s.anyMatch(f -> f.getClassName().equals("probe.CheckRatProtect")
                && f.getMethodName().equals("main")));
    }
    @Override public boolean shouldApplyMixin(String target, String mixin) { return active; }
    @Override public String getRefMapperConfig() { return null; }
    @Override public void acceptTargets(Set<String> own, Set<String> other) {}
    @Override public List<String> getMixins() { return null; }
    @Override public void preApply(String target, ClassNode node, String mixin, IMixinInfo info) {}
    @Override public void postApply(String target, ClassNode node, String mixin, IMixinInfo info) {}
}
