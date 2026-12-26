package me.cookie.kwrg.ratprotect;

import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

public final class NoticeCheck {
    public static void run() {
        var queue = new AccessNotices();
        var identity = new ModSources.Identity("probe", "1", "-");
        var allow = new AccessNotices.Notice(identity, true);
        var block = new AccessNotices.Notice(identity, false);
        var accepted = new AtomicInteger();
        IntStream.range(0, 1000).parallel().forEach(i -> {
            if (queue.offer(allow, 0)) accepted.incrementAndGet();
        });
        if (accepted.get() != 1 || !queue.offer(block, 0)) throw new AssertionError("deduplication");
        if (queue.poll(false, 0) != null || queue.poll(true, 1) != allow) throw new AssertionError("early access");
        if (queue.poll(true, 2) != null || queue.poll(true, 2_000_000_000L) != block) throw new AssertionError("rate limit");
        if (queue.poll(true, 4_000_000_000L) != null || queue.offer(allow, 5_000_000_000L)) throw new AssertionError("replay");
        if (!queue.offer(allow, 61_000_000_000L)) throw new AssertionError("cooldown");
        var startup = new AccessNotices();
        for (int i = 0; i < 100; i++) {
            var mod = new ModSources.Identity("probe_" + i, "1", "-");
            if (startup.offer(new AccessNotices.Notice(mod, false), i) != (i < 64)) {
                throw new AssertionError("startup queue bound");
            }
        }
        if (startup.offer(allow, 61_000_000_000L)) throw new AssertionError("pending queue bound");
    }
}
