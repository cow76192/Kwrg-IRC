package me.cookie.kwrg.util.svg;

import java.util.ArrayDeque;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Semaphore;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** 解析可以并行，入队、回显和清理只在客户端线程执行。 */
public final class SvgMessageQueue {
    // 与原版聊天历史容量对齐，慢图片不能无限期积压后续的普通消息。
    private static final int MAX_PENDING = 100;
    private final Semaphore decodes = new Semaphore(8);
    private static final System.Logger LOGGER = System.getLogger("kwrg-svg");
    private final ArrayDeque<Pending> pending = new ArrayDeque<>();
    private final Executor worker;
    private final Executor client;

    private record Pending(CompletableFuture<SvgMessage> result, Consumer<SvgMessage> display) {}

    public SvgMessageQueue(Executor worker, Executor client) {
        this.worker = worker;
        this.client = client;
    }

    public void receive(Supplier<SvgMessage> decode, Consumer<SvgMessage> display) {
        if (decode == null || !decodes.tryAcquire()) {
            ready(() -> display.accept(null));
            return;
        }
        CompletableFuture<SvgMessage> result = CompletableFuture.supplyAsync(decode, worker)
                .handle((message, error) -> {
                    decodes.release();
                    return error == null ? message : null;
                });
        enqueue(new Pending(result, display));
        result.thenRunAsync(this::flush, client);
    }

    public void ready(Runnable display) {
        if (pending.isEmpty()) display.run();
        else enqueue(new Pending(CompletableFuture.completedFuture(null), ignored -> display.run()));
    }

    private void enqueue(Pending next) {
        pending.addLast(next);
        if (pending.size() > MAX_PENDING) flush();
    }

    private void flush() {
        while (!pending.isEmpty() && (pending.size() > MAX_PENDING || pending.getFirst().result.isDone())) {
            Pending next = pending.removeFirst();
            try {
                // 超限时只将仍未完成的队首图片降级为正文，晚到的结果不会再次显示。
                next.display.accept(next.result.getNow(null));
            } catch (RuntimeException error) {
                LOGGER.log(System.Logger.Level.WARNING, "显示 IRC 消息失败", error);
            }
        }
    }

    public void clear() {
        pending.clear();
    }
}
