package outsider;

import net.minecraft.client.User;

import java.util.function.Supplier;

/** A second JAR with the same display name and version as the approved probe. */
public final class Outsider {
    public static void check(User dummy, Supplier<String> helper) {
        if (!dummy.getAccessToken().isEmpty()) throw new AssertionError("display name spoof");
        if (!helper.get().isEmpty()) throw new AssertionError("approved helper exposed token to outer mod");
    }
}
