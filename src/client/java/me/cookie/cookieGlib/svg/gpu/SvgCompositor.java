package me.cookie.cookieGlib.svg.gpu;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgParser;
import me.cookie.cookieGlib.svg.render.SvgRenderer;
import me.cookie.cookieGlib.svg.render.SvgScene;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Semaphore;

/** 由渲染线程管理 GPU 资源，后台任务只读取不可变的场景数据。 */
public final class SvgCompositor implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger("cookieglib-svg");
    private static final int MAX_CACHED_PIXELS = 12 * 1024 * 1024;
    private static final int MAX_IMAGES = 32;
    private final LinkedHashMap<Key, Entry> cache = new LinkedHashMap<>(16, .75f, true);
    private final Semaphore jobs = new Semaphore(4);
    private final Executor executor;
    private long frameNumber;

    public SvgCompositor(Executor executor) {
        this.executor = executor;
    }

    /** 在提交四边形前淘汰缓存，确保当前 GUI 队列引用的纹理仍然有效。 */
    public void beginFrame() {
        // 优先上传等待最久的可见图像，避免前几张持续重绘的动画
        // 占满每帧的上传额度，导致后面的动画无法更新。
        List<Entry> ready = new ArrayList<>();
        for (Entry entry : cache.values()) {
            if (entry.pending == null || !entry.pending.isDone()) continue;
            if (entry.lastSeen == frameNumber) ready.add(entry);
            else entry.pending = null;
        }
        ready.sort(Comparator.comparingLong(e -> e.lastUpload));
        for (int i = 0; i < Math.min(3, ready.size()); i++) {
            Entry entry = ready.get(i);
            entry.lastUpload = frameNumber;
            entry.consume();
        }
        frameNumber++;
        int pixels = 0;
        for (Entry entry : cache.values()) pixels += entry.pixels;
        var iterator = cache.values().iterator();
        while ((cache.size() > MAX_IMAGES || pixels > MAX_CACHED_PIXELS) && iterator.hasNext()) {
            Entry entry = iterator.next();
            pixels -= entry.pixels;
            iterator.remove();
            entry.close();
        }
    }

    public void draw(GuiGraphicsExtractor graphics, SvgParser.Document document, int x, int y,
                     int width, int height, int alpha, long elapsed) {
        if (width < 1 || height < 1 || alpha <= 0) return;
        double scale = Math.min(1, 512.0 / Math.max(width, height));
        Key key = new Key(document.root(), Math.max(1, (int) Math.round(width * scale)),
                Math.max(1, (int) Math.round(height * scale)));
        Entry entry = cache.computeIfAbsent(key, ignored -> new Entry());
        entry.lastSeen = frameNumber;
        // 仅为可见图像提交任务。同一图像的每种尺寸最多处理一帧，防止旧帧积压。
        if (!entry.failed && entry.pending == null && (entry.sprites.isEmpty()
                || entry.repaint && elapsed - entry.lastTime >= entry.intervalMs) && jobs.tryAcquire()) {
            boolean initial = entry.sprites.isEmpty();
            boolean software = entry.software || !document.animated();
            SvgScene scene = entry.scene;
            entry.pending = CompletableFuture.supplyAsync(() -> {
                try {
                    return Frame.prepare(document, key, elapsed, initial, software, scene);
                } finally {
                    jobs.release();
                }
            }, executor);
        }
        if (entry.sprites.isEmpty()) return;
        // 所有离屏绘制都在提交 GUI 图层前完成。失败时不会留下引用已释放纹理的指令。
        try {
            for (Sprite sprite : entry.sprites) sprite.prepareDash(elapsed);
        } catch (RuntimeException ex) {
            entry.close();
            entry.software = true;
            entry.pending = null;
            LOGGER.warn("SVG dash unavailable, switching to software", ex);
            return;
        }
        var pose = graphics.pose();
        graphics.enableScissor(x, y, x + width, y + height);
        pose.pushMatrix();
        try {
            pose.translate(x, y);
            pose.scale((float) width / key.width, (float) height / key.height);
            for (Sprite sprite : entry.sprites) sprite.draw(graphics, elapsed, alpha);
        } finally {
            pose.popMatrix();
            graphics.disableScissor();
        }
    }

    @Override
    public void close() {
        for (Entry entry : cache.values()) entry.close();
        cache.clear();
    }

    private record Key(SvgNode root, int width, int height) {}

    private record Pixels(int width, int height, int[] abgr) {
        static Pixels of(BufferedImage image) {
            if (image == null) return null;
            int w = image.getWidth(), h = image.getHeight();
            int[] data = image.getRGB(0, 0, w, h, null, 0, w);
            for (int i = 0; i < data.length; i++) {
                int argb = data[i];
                data[i] = (argb & 0xff00ff00) | ((argb >>> 16) & 255) | ((argb & 255) << 16);
            }
            return new Pixels(w, h, data);
        }

        void upload(DynamicTexture texture) {
            MemoryUtil.memIntBuffer(texture.getPixels().getPointer(), abgr.length).put(abgr);
            texture.upload();
        }
    }

    private record Update(int index, SvgScene.Layer layer, Pixels paint, Pixels mask) {}

    private record Frame(SvgScene scene, List<Update> updates, boolean repaint, long time, long costMs) {
        static Frame prepare(SvgParser.Document doc, Key key, long time, boolean initial, boolean software, SvgScene scene) {
            long start = System.nanoTime();
            if (initial && !software) scene = SvgScene.compile(doc, key.width, key.height);
            List<Update> updates = new ArrayList<>();
            boolean repaint = false;
            if (scene == null) {
                BufferedImage image = SvgRenderer.render(doc, key.width, key.height, time, false, false);
                updates.add(new Update(0, null, Pixels.of(image), null));
                repaint = doc.animated();
            } else {
                int index = 0;
                for (var layer : scene.layers()) {
                    if (initial || layer.repaint()) {
                        updates.add(new Update(index, layer, Pixels.of(layer.texture(time)), initial ? Pixels.of(layer.mask()) : null));
                    }
                    repaint |= layer.repaint();
                    index++;
                }
            }
            return new Frame(scene, updates, repaint, time, (System.nanoTime() - start) / 1_000_000L);
        }
    }

    private static final class Entry {
        final List<Sprite> sprites = new ArrayList<>();
        CompletableFuture<Frame> pending;
        SvgScene scene;
        int pixels;
        boolean software, failed, repaint;
        long lastTime, intervalMs, lastSeen, lastUpload;

        void consume() {
            try {
                accept(pending.join());
            } catch (RuntimeException ex) {
                close();
                if (software) {
                    failed = true;
                    LOGGER.warn("SVG software rendering failed", ex);
                } else {
                    software = true;
                    LOGGER.warn("Falling back to the SVG software renderer", ex);
                }
            } finally {
                pending = null;
            }
        }

        void accept(Frame frame) {
            boolean initial = sprites.isEmpty();
            scene = frame.scene;
            software = scene == null;
            if (initial) {
                if (frame.updates.stream().anyMatch(u -> u.mask != null) && !SvgQuad.clipSupported()
                        || frame.updates.stream().anyMatch(u -> u.layer != null && u.layer.strokeColor() != null) && !SvgQuad.strokeSupported()
                        || frame.updates.stream().anyMatch(u -> u.layer != null && u.layer.dash() != null) && !SvgGlow.dashSupported()
                        || frame.updates.stream().anyMatch(u -> u.layer != null && u.layer.sigma() > 0) && !SvgGlow.supported()) {
                    throw new IllegalStateException("SVG shader unavailable");
                }
                Pixels first = frame.updates.getFirst().paint;
                pixels = software ? first.width * first.height : scene.pixels();
            }
            for (Update update : frame.updates) {
                if (initial) sprites.add(new Sprite(update.layer));
                sprites.get(update.index).upload(update);
            }
            lastTime = frame.time;
            repaint = frame.repaint;
            // 每个 GUI 帧都更新变换和透明度，只有需要重新绘制纹理的任务才限制频率。
            intervalMs = initial ? 16 : Math.clamp(frame.costMs * 2, 16, 100);
        }

        void close() {
            for (Sprite sprite : sprites) sprite.close();
            sprites.clear();
            scene = null;
            pixels = 0;
        }
    }

    private static final class Sprite implements AutoCloseable {
        final SvgScene.Layer layer;
        DynamicTexture paint, mask;
        SvgGlow glow;
        TextureSetup setup;
        SvgScene.Placement dashPlacement;

        Sprite(SvgScene.Layer layer) {
            this.layer = layer;
        }

        void upload(Update update) {
            Pixels source = update.paint;
            if (paint == null) {
                paint = new DynamicTexture("SVG paint", source.width, source.height, false);
                if (layer != null && layer.sigma() > 0) {
                    glow = new SvgGlow(source.width, source.height, layer.sigma(), layer.dash());
                }
                if (update.mask != null) {
                    mask = new DynamicTexture("SVG clip", update.mask.width, update.mask.height, false);
                    update.mask.upload(mask);
                }
            }
            source.upload(paint);
            var view = paint.getTextureView();
            if (glow != null) {
                if (layer.dash() == null) glow.apply(view, 0);
                view = glow.output();
            }
            if (setup == null) {
                var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
                setup = mask == null ? TextureSetup.singleTexture(view, sampler)
                        : TextureSetup.doubleTexture(view, sampler, mask.getTextureView(), sampler);
            }
        }

        void prepareDash(long time) {
            if (layer == null || layer.dash() == null) return;
            dashPlacement = layer.at(time);
            if (dashPlacement.opacity() > 0) glow.apply(paint.getTextureView(), dashPlacement.strokeValue());
        }

        void draw(GuiGraphicsExtractor graphics, long time, int alpha) {
            if (layer == null) {
                var image = paint.getPixels();
                SvgQuad.submit(graphics, setup, image.getWidth(), image.getHeight(), null, alpha, null, 0xffffff, -1);
            } else {
                var placement = dashPlacement == null ? layer.at(time) : dashPlacement;
                var tint = layer.strokeColor();
                SvgQuad.submit(graphics, setup, layer.width(), layer.height(), placement.transform(),
                        Math.round(alpha * placement.opacity()), placement.uv(),
                        tint == null ? 0xffffff : tint.getRGB(), tint == null ? -1 : placement.strokeValue());
            }
        }

        @Override
        public void close() {
            if (glow != null) glow.close();
            if (paint != null) paint.close();
            if (mask != null) mask.close();
        }
    }
}
