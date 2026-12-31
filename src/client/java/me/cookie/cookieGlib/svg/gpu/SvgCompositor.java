package me.cookie.cookieGlib.svg.gpu;

import com.mojang.blaze3d.GpuFormat;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import me.cookie.cookieGlib.svg.SvgNode;
import me.cookie.cookieGlib.svg.SvgParser;
import me.cookie.cookieGlib.svg.render.SvgAtlas;
import me.cookie.cookieGlib.svg.render.SvgRenderer;
import me.cookie.cookieGlib.svg.render.SvgScene;
import me.cookie.cookieGlib.svg.render.SvgVectorPlan;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.texture.DynamicTexture;
import org.lwjgl.system.MemoryUtil;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.geom.AffineTransform;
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
    // 每帧纹理上传预算：大场景分帧创建并上传纹理，避免单帧集中建纹理导致掉帧。
    private static final int MAX_UPLOAD_PIXELS_PER_FRAME = 1024 * 1024;
    private static final int MAX_UPLOADS_PER_FRAME = 6;

    private final LinkedHashMap<Key, Entry> cache = new LinkedHashMap<>(16, .75f, true);
    private final Semaphore jobs = new Semaphore(4);
    private final Executor executor;
    private final SvgVectorRasterizer vectorRasterizer = new SvgVectorRasterizer();
    private long frameNumber;

    public SvgCompositor(Executor executor) {
        this.executor = executor;
    }

    /** 当前是否存在缓存条目或待回收的 GPU 中间缓冲，用于驱动每帧上传与清理。 */
    public boolean hasWork() {
        return !cache.isEmpty() || vectorRasterizer.hasScratch();
    }

    /** 在提交四边形前执行分帧纹理上传并淘汰缓存，确保当前 GUI 队列引用的纹理仍然有效。 */
    public void beginFrame() {
        // 优先处理等待最久的可见条目，避免持续重绘的动画占满上传预算。
        List<Entry> ready = new ArrayList<>();
        for (Entry entry : cache.values()) {
            if (entry.retireOnNextFrame) {
                // 上一帧渲染队列已结束，安全释放延迟回退的 GPU 纹理。
                entry.retireOnNextFrame = false;
                entry.close();
                continue;
            }
            if (entry.staging != null) {
                if (entry.lastSeen == frameNumber) {
                    ready.add(entry);
                } else {
                    entry.discardStaging();
                }
                continue;
            }
            if (entry.pending == null || !entry.pending.isDone()) continue;
            if (entry.lastSeen == frameNumber) {
                ready.add(entry);
            } else {
                entry.pending = null;
            }
        }
        ready.sort(Comparator.comparingLong(e -> e.lastUpload));
        int[] budgetPixels = {MAX_UPLOAD_PIXELS_PER_FRAME};
        int[] budgetUploads = {MAX_UPLOADS_PER_FRAME};
        boolean uploadedAny = false;
        List<Key> touched = null;
        for (Entry entry : ready) {
            if (uploadedAny && (budgetPixels[0] <= 0 || budgetUploads[0] <= 0)) break;
            if (entry.advanceUpload(vectorRasterizer, frameNumber, budgetPixels, budgetUploads, !uploadedAny)) {
                uploadedAny = true;
                entry.lastUpload = frameNumber;
                if (touched == null) touched = new ArrayList<>();
                touched.add(entry.key);
            }
        }
        // 静态图烘焙完成后若连续多帧不再使用矢量光栅化，自动释放中间浮点缓冲。
        vectorRasterizer.trimIdle(frameNumber);
        // 将本帧推进上传的条目刷新到 LRU 尾部，避免在同一帧内刚上传就被淘汰。
        if (touched != null) {
            for (Key key : touched) cache.get(key);
        }
        long completedFrame = frameNumber;
        frameNumber++;
        int pixels = 0;
        for (Entry entry : cache.values()) pixels += entry.totalPixels();
        var iterator = cache.values().iterator();
        while ((cache.size() > MAX_IMAGES || pixels > MAX_CACHED_PIXELS) && iterator.hasNext()) {
            Entry entry = iterator.next();
            if (entry.lastUpload == completedFrame) continue;
            pixels -= entry.totalPixels();
            iterator.remove();
            entry.close();
        }
    }

    public void draw(GuiGraphicsExtractor graphics, SvgParser.Document document, int x, int y,
                     int width, int height, int alpha, long elapsed, double displayScale) {
        if (width < 1 || height < 1 || alpha <= 0) return;
        double guiScale = Minecraft.getInstance().getWindow().getGuiScale();
        var size = SvgRenderer.rasterSize(width, height, guiScale, displayScale);
        Key key = new Key(document.root(), size.width(), size.height());
        Entry entry = cache.get(key);
        if ((entry == null || entry.sprites.isEmpty()) && !document.animated()) {
            Entry reusable = findReusableStatic(document.root(), size.width(), size.height(), width, height);
            if (reusable != null) {
                // 复用同文档已烘焙的同比例大图，免去预览或缩略图重复烘焙。
                cache.get(reusable.key);
                entry = reusable;
            }
        }
        if (entry == null) entry = cache.computeIfAbsent(key, Entry::new);
        Key activeKey = entry.key;
        entry.lastSeen = frameNumber;
        if (entry.retireOnNextFrame) return;
        // 仅为可见图像提交任务。同一条目在后台准备或分帧上传完成前不提交下一帧。
        if (!entry.failed && entry.pending == null && entry.staging == null && (entry.sprites.isEmpty()
                || elapsed - entry.lastTime >= entry.intervalMs && (entry.scene != null
                ? entry.scene.needsUpdate(entry.lastTime, elapsed) : document.animated())) && jobs.tryAcquire()) {
            boolean initial = entry.sprites.isEmpty();
            long previous = entry.lastTime;
            boolean software = entry.software;
            SvgScene scene = entry.scene;
            SvgRenderer.Playback playback = entry.playback;
            entry.pending = CompletableFuture.supplyAsync(() -> {
                try {
                    return Frame.prepare(document, activeKey, previous, elapsed, initial, software, scene, playback);
                } finally {
                    jobs.release();
                }
            }, executor);
        }
        // 分帧上传期间 sprites 为空，整幅图全部上传完毕后才原子切换显示，防止残缺图层闪烁。
        if (entry.sprites.isEmpty()) return;
        // 所有离屏绘制都在提交 GUI 图层前完成。若本帧已提交过该条目纹理，则延后至下一帧帧首释放，防止悬空引用。
        try {
            for (Sprite sprite : entry.sprites) sprite.prepareDash(elapsed);
        } catch (RuntimeException ex) {
            entry.discardStaging();
            entry.software = true;
            entry.pending = null;
            if (entry.drawnFrame == frameNumber) {
                entry.retireOnNextFrame = true;
            } else {
                entry.close();
            }
            LOGGER.warn("SVG dash unavailable, switching to software", ex);
            return;
        }
        if (entry.frameCache != null) entry.frameCache.begin(elapsed);
        var pose = graphics.pose();
        graphics.enableScissor(x, y, x + width, y + height);
        pose.pushMatrix();
        try {
            pose.translate(x, y);
            pose.scale((float) width / activeKey.width, (float) height / activeKey.height);
            for (Sprite sprite : entry.sprites) sprite.draw(graphics, entry.frameCache, elapsed, alpha);
            entry.drawnFrame = frameNumber;
        } finally {
            pose.popMatrix();
            graphics.disableScissor();
        }
    }

    private Entry findReusableStatic(SvgNode root, int targetW, int targetH, int logicalW, int logicalH) {
        Entry best = null;
        int bestPixels = Integer.MAX_VALUE;
        for (Entry candidate : cache.values()) {
            if (candidate.key.root != root || candidate.sprites.isEmpty()
                    || candidate.retireOnNextFrame || candidate.scene != null) continue;
            int cw = candidate.key.width, ch = candidate.key.height;
            if (!SvgRenderer.canReuseStaticRaster(targetW, targetH, logicalW, logicalH, cw, ch)) continue;
            int area = cw * ch;
            if (area < bestPixels) {
                bestPixels = area;
                best = candidate;
            }
        }
        return best;
    }

    @Override
    public void close() {
        for (Entry entry : cache.values()) entry.close();
        cache.clear();
        vectorRasterizer.close();
    }

    private record Key(SvgNode root, int width, int height) {}

    private record Pixels(int width, int height, int[] abgr) {
        static Pixels of(BufferedImage image, boolean premultiply) {
            if (image == null) return null;
            // 同一条目在上传完成前不会提交下一帧，可就地转换画布的像素格式。
            return new Pixels(image.getWidth(), image.getHeight(), SvgAtlas.toAbgr(image, premultiply));
        }

        void upload(DynamicTexture texture) {
            MemoryUtil.memIntBuffer(texture.getPixels().getPointer(), abgr.length).put(abgr);
            texture.upload();
        }
    }

    private record AtlasUpload(int pageIndex, Pixels pixels) {}

    private record Update(int index, SvgScene.Layer layer, Pixels paint, Pixels mask) {
        static Update layer(int index, SvgScene.Layer layer, BufferedImage image, boolean initial) {
            return new Update(index, layer, Pixels.of(image, layer.strokeColor() == null),
                    initial ? Pixels.of(layer.mask(), false) : null);
        }
    }

    private record Frame(SvgScene scene, SvgRenderer.Playback playback, List<AtlasUpload> atlases,
                         List<Update> updates, SvgVectorPlan vectorPlan, long time, long costMs) {
        static Frame prepare(SvgParser.Document doc, Key key, long previous, long time, boolean initial, boolean software,
                             SvgScene scene, SvgRenderer.Playback playback) {
            long start = System.nanoTime();
            // 双圆渐变优先交给片元管线。若还包含矢量计划无法合成的效果，仍可复用静态子树。
            SvgVectorPlan vectorPlan = null;
            boolean vectorFirst = initial && !software && doc.animated() && doc.root().index().values().stream()
                    .anyMatch(n -> "radialgradient".equals(n.tag()) && (n.attribute("fr") != null
                            || n.attribute("fx") != null || n.attribute("fy") != null));
            if (vectorFirst) vectorPlan = SvgVectorPlan.compile(doc, key.width, key.height, time);
            if (initial && !software && doc.animated() && vectorPlan == null) scene = SvgScene.compile(doc, key.width, key.height);
            List<AtlasUpload> atlases = List.of();
            List<Update> updates = new ArrayList<>();
            if (scene == null) {
                // 静态纯矢量与未走分层合成的纯矢量动画优先走 GPU 解析面积光栅化，避免 CPU 整图光栅与上传。
                if (!software && !vectorFirst) vectorPlan = SvgVectorPlan.compile(doc, key.width, key.height, time);
                if (vectorPlan == null) {
                    if (playback == null && doc.animated()) playback = new SvgRenderer.Playback(doc, key.width, key.height);
                    BufferedImage image = playback == null ? SvgRenderer.render(doc, key.width, key.height) : playback.frame(time);
                    updates.add(new Update(0, null, Pixels.of(image, true), null));
                }
            } else if (initial && !scene.atlas().pages().isEmpty()) {
                // 首次光栅化在后台直接拼入图集缓冲区并转换 ABGR，减少渲染线程拷贝与纹理数量。
                SvgAtlas atlas = scene.atlas();
                List<SvgAtlas.Page> pages = atlas.pages();
                int[][] buffers = new int[pages.size()][];
                for (int p = 0; p < pages.size(); p++) {
                    SvgAtlas.Page page = pages.get(p);
                    buffers[p] = new int[page.width() * page.height()];
                }
                scene.forEachUpdate(true, previous, time, (index, layer) -> {
                    BufferedImage image = layer.texture(time);
                    SvgAtlas.Slot slot = atlas.slotOf(index);
                    if (slot != null) {
                        SvgAtlas.Page page = pages.get(slot.pageIndex());
                        SvgAtlas.blitAbgr(image, buffers[slot.pageIndex()], page.width(), slot.x(), slot.y(), true);
                    } else {
                        updates.add(Update.layer(index, layer, image, true));
                    }
                });
                List<AtlasUpload> built = new ArrayList<>(pages.size());
                for (int p = 0; p < pages.size(); p++) {
                    SvgAtlas.Page page = pages.get(p);
                    built.add(new AtlasUpload(p, new Pixels(page.width(), page.height(), buffers[p])));
                }
                atlases = List.copyOf(built);
            } else {
                scene.forEachUpdate(initial, previous, time, (index, layer) -> updates.add(
                        Update.layer(index, layer, layer.texture(time), initial)));
            }
            return new Frame(scene, playback, atlases, updates, vectorPlan, time, (System.nanoTime() - start) / 1_000_000L);
        }
    }

    private static final class AtlasPage implements AutoCloseable {
        final DynamicTexture texture;
        final TextureSetup setup;

        AtlasPage(Pixels pixels) {
            texture = new DynamicTexture("SVG atlas", pixels.width, pixels.height, false);
            pixels.upload(texture);
            var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
            setup = TextureSetup.singleTexture(texture.getTextureView(), sampler);
        }

        @Override
        public void close() {
            texture.close();
        }
    }

    private static final class Entry {
        final Key key;
        final List<AtlasPage> atlasPages = new ArrayList<>();
        final List<Sprite> sprites = new ArrayList<>();
        CompletableFuture<Frame> pending;
        // 分帧上传暂存区：所有纹理上传完毕后一次性切入主绘制列表。
        Frame staging;
        final List<AtlasPage> stagingAtlases = new ArrayList<>();
        final List<Sprite> stagingSprites = new ArrayList<>();
        int stagingAtlasIndex;
        int stagingUpdateIndex;
        int stagingPixels;

        SvgScene scene;
        SvgScene.Frame frameCache;
        SvgRenderer.Playback playback;
        int pixels;
        boolean software, failed, retireOnNextFrame;
        long lastTime, intervalMs;
        long lastSeen = -1L, lastUpload = -1L, drawnFrame = -1L;

        Entry(Key key) {
            this.key = key;
        }

        int totalPixels() {
            return pixels + stagingPixels;
        }

        boolean advanceUpload(SvgVectorRasterizer vectorRasterizer, long frameNumber,
                              int[] budgetPixels, int[] budgetUploads, boolean forceOne) {
            try {
                if (staging == null) {
                    if (pending == null || !pending.isDone()) return false;
                    staging = pending.join();
                    pending = null;
                    stagingAtlasIndex = 0;
                    stagingUpdateIndex = 0;
                    stagingPixels = 0;
                    if (sprites.isEmpty()) {
                        validateShaders(staging);
                        prepareStagingSprites(staging);
                    }
                }
                if (sprites.isEmpty()) {
                    return stepInitialUpload(vectorRasterizer, frameNumber, budgetPixels, budgetUploads, forceOne);
                }
                return stepIncrementalUpload(vectorRasterizer, frameNumber, budgetPixels, budgetUploads, forceOne);
            } catch (RuntimeException ex) {
                discardStaging();
                close();
                pending = null;
                if (software) {
                    failed = true;
                    LOGGER.warn("SVG software rendering failed", ex);
                } else {
                    software = true;
                    LOGGER.warn("Falling back to the SVG software renderer", ex);
                }
                return false;
            }
        }

        private static void validateShaders(Frame frame) {
            if (frame.vectorPlan != null && !SvgVectorRasterizer.supported()
                    || frame.updates.stream().anyMatch(u -> u.mask != null) && !SvgQuad.clipSupported()
                    || frame.updates.stream().anyMatch(u -> u.layer != null && u.layer.strokeColor() != null) && !SvgQuad.strokeSupported()
                    || frame.updates.stream().anyMatch(u -> u.layer != null && u.layer.dash() != null) && !SvgGlow.dashSupported()
                    || frame.updates.stream().anyMatch(u -> u.layer != null && u.layer.sigma() > 0) && !SvgGlow.supported()) {
                throw new IllegalStateException("SVG shader unavailable");
            }
        }

        private void prepareStagingSprites(Frame frame) {
            if (frame.scene == null) {
                stagingSprites.add(new Sprite(null));
                return;
            }
            for (SvgScene.Layer layer : frame.scene.layers()) {
                stagingSprites.add(new Sprite(layer));
            }
        }

        private boolean stepInitialUpload(SvgVectorRasterizer vectorRasterizer, long frameNumber,
                                          int[] budgetPixels, int[] budgetUploads, boolean forceOne) {
            if (staging.vectorPlan != null) {
                int area = staging.vectorPlan.width() * staging.vectorPlan.height();
                if (!forceOne && (budgetUploads[0] <= 0 || budgetPixels[0] < area)) return false;
                stagingSprites.getFirst().rasterizeVector(vectorRasterizer, staging.vectorPlan, frameNumber);
                stagingPixels += area;
                budgetPixels[0] -= area;
                budgetUploads[0]--;
                commitInitial(staging);
                return true;
            }
            boolean progressed = false;
            while (stagingAtlasIndex < staging.atlases.size()) {
                AtlasUpload upload = staging.atlases.get(stagingAtlasIndex);
                int area = upload.pixels.width * upload.pixels.height;
                if ((progressed || !forceOne) && (budgetUploads[0] <= 0 || budgetPixels[0] < area)) break;
                stagingAtlasIndex++;
                stagingAtlases.add(new AtlasPage(upload.pixels));
                stagingPixels += area;
                budgetPixels[0] -= area;
                budgetUploads[0]--;
                progressed = true;
            }
            while (stagingAtlasIndex == staging.atlases.size()
                    && stagingUpdateIndex < staging.updates.size()) {
                Update update = staging.updates.get(stagingUpdateIndex);
                int area = update.paint.width * update.paint.height
                        + (update.mask == null ? 0 : update.mask.width * update.mask.height);
                int uploads = update.mask == null ? 1 : 2;
                if ((progressed || !forceOne) && (budgetUploads[0] < uploads || budgetPixels[0] < area)) break;
                stagingUpdateIndex++;
                stagingSprites.get(update.index).upload(update);
                stagingPixels += area;
                budgetPixels[0] -= area;
                budgetUploads[0] -= uploads;
                progressed = true;
            }
            if (stagingAtlasIndex == staging.atlases.size() && stagingUpdateIndex == staging.updates.size()) {
                commitInitial(staging);
            }
            return progressed;
        }

        private void commitInitial(Frame frame) {
            if (frame.scene != null && !stagingAtlases.isEmpty()) {
                SvgAtlas atlas = frame.scene.atlas();
                for (int i = 0; i < stagingSprites.size(); i++) {
                    SvgAtlas.Slot slot = atlas.slotOf(i);
                    if (slot != null) {
                        stagingSprites.get(i).bindAtlas(stagingAtlases.get(slot.pageIndex()).setup, slot);
                    }
                }
            }
            atlasPages.addAll(stagingAtlases);
            sprites.addAll(stagingSprites);
            stagingAtlases.clear();
            stagingSprites.clear();
            scene = frame.scene;
            frameCache = scene == null ? null : scene.newFrame();
            playback = frame.playback;
            boolean vector = frame.vectorPlan != null;
            software = scene == null && !vector;
            pixels = vector ? frame.vectorPlan.width() * frame.vectorPlan.height()
                    : (software ? frame.updates.getFirst().paint.width * frame.updates.getFirst().paint.height : scene.pixels());
            if (playback != null) pixels += playback.cachedPixels();
            lastTime = frame.time;
            intervalMs = 16;
            staging = null;
            stagingAtlasIndex = 0;
            stagingUpdateIndex = 0;
            stagingPixels = 0;
        }

        private boolean stepIncrementalUpload(SvgVectorRasterizer vectorRasterizer, long frameNumber,
                                              int[] budgetPixels, int[] budgetUploads, boolean forceOne) {
            Frame frame = staging;
            if (frame.vectorPlan != null) {
                int area = frame.vectorPlan.width() * frame.vectorPlan.height();
                if (!forceOne && (budgetUploads[0] < 1 || budgetPixels[0] < area)) return false;
                staging = null;
                sprites.getFirst().rasterizeVector(vectorRasterizer, frame.vectorPlan, frameNumber);
                budgetPixels[0] -= area;
                budgetUploads[0]--;
                lastTime = frame.time;
                intervalMs = Math.clamp(frame.costMs * 2, 16, 100);
                return true;
            }
            // 同一时间点的局部重绘一起提交。剩余预算不足时保留旧帧，下一帧优先推进等待最久的整组。
            int area = 0;
            for (Update update : frame.updates) area += update.paint.width * update.paint.height;
            if (!forceOne && (budgetUploads[0] < frame.updates.size() || budgetPixels[0] < area)) return false;
            staging = null;
            for (Update update : frame.updates) {
                sprites.get(update.index).upload(update);
            }
            budgetPixels[0] -= area;
            budgetUploads[0] -= frame.updates.size();
            lastTime = frame.time;
            // 每个 GUI 帧都更新变换和透明度，只有需要重新绘制纹理的任务才限制频率。
            intervalMs = Math.clamp(frame.costMs * 2, 16, 100);
            return !frame.updates.isEmpty();
        }

        void discardStaging() {
            for (AtlasPage page : stagingAtlases) page.close();
            for (Sprite sprite : stagingSprites) sprite.close();
            stagingAtlases.clear();
            stagingSprites.clear();
            staging = null;
            stagingAtlasIndex = 0;
            stagingUpdateIndex = 0;
            stagingPixels = 0;
        }

        void close() {
            discardStaging();
            for (AtlasPage page : atlasPages) page.close();
            for (Sprite sprite : sprites) sprite.close();
            atlasPages.clear();
            sprites.clear();
            scene = null;
            frameCache = null;
            playback = null;
            pixels = 0;
        }
    }

    private static final class Sprite implements AutoCloseable {
        final SvgScene.Layer layer;
        DynamicTexture paint, mask;
        GpuTexture gpuPaint;
        GpuTextureView gpuPaintView;
        int paintWidth, paintHeight;
        SvgGlow glow;
        TextureSetup setup;
        float u0, v0, u1 = 1, v1 = 1;
        SvgScene.Placement dashPlacement;

        Sprite(SvgScene.Layer layer) {
            this.layer = layer;
        }

        void bindAtlas(TextureSetup atlasSetup, SvgAtlas.Slot slot) {
            this.setup = atlasSetup;
            this.u0 = slot.u0();
            this.v0 = slot.v0();
            this.u1 = slot.u1();
            this.v1 = slot.v1();
        }

        void rasterizeVector(SvgVectorRasterizer rasterizer, SvgVectorPlan plan, long frameNumber) {
            if (paint != null) {
                paint.close();
                paint = null;
                setup = null;
            }
            if (gpuPaint == null || paintWidth != plan.width() || paintHeight != plan.height()) {
                if (gpuPaintView != null) { gpuPaintView.close(); gpuPaintView = null; }
                if (gpuPaint != null) { gpuPaint.close(); gpuPaint = null; }
                var device = RenderSystem.getDevice();
                int usage = GpuTexture.USAGE_RENDER_ATTACHMENT | GpuTexture.USAGE_TEXTURE_BINDING;
                gpuPaint = device.createTexture("SVG vector", usage, GpuFormat.RGBA8_UNORM,
                        plan.width(), plan.height(), 1, 1);
                gpuPaintView = device.createTextureView(gpuPaint);
                paintWidth = plan.width();
                paintHeight = plan.height();
                var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
                setup = TextureSetup.singleTexture(gpuPaintView, sampler);
            }
            rasterizer.rasterizeInto(plan, gpuPaint, gpuPaintView, frameNumber);
        }

        void upload(Update update) {
            Pixels source = update.paint;
            if (gpuPaint != null) {
                if (gpuPaintView != null) { gpuPaintView.close(); gpuPaintView = null; }
                gpuPaint.close();
                gpuPaint = null;
                setup = null;
            }
            if (paint == null) {
                paint = new DynamicTexture("SVG paint", source.width, source.height, false);
                paintWidth = source.width;
                paintHeight = source.height;
                if (layer != null && layer.sigma() > 0) {
                    glow = new SvgGlow(source.width, source.height, layer);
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

        void draw(GuiGraphicsExtractor graphics, SvgScene.Frame frameCache, long time, int alpha) {
            if (layer == null) {
                SvgQuad.submit(graphics, setup, 0, 0, paintWidth, paintHeight,
                        0, 0, 1, 1, null, alpha, null, 0xffffff, -1);
                return;
            }
            AffineTransform transform;
            float opacity;
            AffineTransform uv;
            float strokeValue;
            if (dashPlacement != null) {
                transform = dashPlacement.transform();
                opacity = dashPlacement.opacity();
                uv = dashPlacement.uv();
                strokeValue = dashPlacement.strokeValue();
            } else {
                frameCache.evaluate(layer);
                transform = frameCache.transform();
                opacity = frameCache.opacity();
                uv = frameCache.uv();
                strokeValue = frameCache.strokeValue();
            }
            int finalAlpha = Math.round(alpha * opacity);
            if (finalAlpha <= 0) return;
            var tint = layer.strokeColor();
            int rgb = tint == null ? 0xffffff : tint.getRGB();
            float strokeLevel = tint == null ? -1 : strokeValue;
            var clip = layer.clip();
            int w = layer.width(), h = layer.height();

            if (clip == null) {
                SvgQuad.submit(graphics, setup, 0, 0, w, h, u0, v0, u1, v1, transform, finalAlpha, uv, rgb, strokeLevel);
                return;
            }
            // 对未旋转的四边形在光栅像素空间做解析矩形裁剪，避免 GUI 整数 Scissor 取整偏移和打断合批。
            if (uv == null && (transform == null
                    || (transform.getShearX() == 0.0 && transform.getShearY() == 0.0))) {
                drawClippedAxisAligned(graphics, transform, clip, w, h, finalAlpha, rgb, strokeLevel);
                return;
            }
            // 旋转图层先用外包围盒判定：完全在裁剪区外直接跳过，完全在内免切 Scissor，仅跨边界时启用硬件裁剪。
            double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
            double m00 = transform == null ? 1 : transform.getScaleX(), m10 = transform == null ? 0 : transform.getShearY();
            double m01 = transform == null ? 0 : transform.getShearX(), m11 = transform == null ? 1 : transform.getScaleY();
            double tx = transform == null ? 0 : transform.getTranslateX(), ty = transform == null ? 0 : transform.getTranslateY();
            for (int c = 0; c < 4; c++) {
                double lx = (c & 1) == 0 ? 0 : w;
                double ly = (c & 2) == 0 ? 0 : h;
                double px = m00 * lx + m01 * ly + tx;
                double py = m10 * lx + m11 * ly + ty;
                if (px < minX) minX = px;
                if (px > maxX) maxX = px;
                if (py < minY) minY = py;
                if (py > maxY) maxY = py;
            }
            if (maxX <= clip.left() || minX >= clip.right() || maxY <= clip.top() || minY >= clip.bottom()) return;
            boolean inside = minX >= clip.left() && maxX <= clip.right()
                    && minY >= clip.top() && maxY <= clip.bottom();
            if (!inside) graphics.enableScissor(clip.left(), clip.top(), clip.right(), clip.bottom());
            try {
                SvgQuad.submit(graphics, setup, 0, 0, w, h, u0, v0, u1, v1, transform, finalAlpha, uv, rgb, strokeLevel);
            } finally {
                if (!inside) graphics.disableScissor();
            }
        }

        private void drawClippedAxisAligned(GuiGraphicsExtractor graphics, AffineTransform transform,
                                            SvgScene.Clip clip, int w, int h, int finalAlpha, int rgb, float strokeLevel) {
            double ax0, ax1, ay0, ay1;
            float au0 = u0, au1 = u1, av0 = v0, av1 = v1;
            if (transform == null) {
                ax0 = 0;
                ax1 = w;
                ay0 = 0;
                ay1 = h;
            } else {
                ax0 = transform.getTranslateX();
                ax1 = ax0 + transform.getScaleX() * w;
                ay0 = transform.getTranslateY();
                ay1 = ay0 + transform.getScaleY() * h;
                if (ax1 < ax0) {
                    double tmp = ax0; ax0 = ax1; ax1 = tmp;
                    float tu = au0; au0 = au1; au1 = tu;
                }
                if (ay1 < ay0) {
                    double tmp = ay0; ay0 = ay1; ay1 = tmp;
                    float tv = av0; av0 = av1; av1 = tv;
                }
            }
            double spanX = ax1 - ax0, spanY = ay1 - ay0;
            if (!(spanX > 0 && spanY > 0)) return;
            double nx0 = Math.max(ax0, clip.left()), nx1 = Math.min(ax1, clip.right());
            double ny0 = Math.max(ay0, clip.top()), ny1 = Math.min(ay1, clip.bottom());
            if (!(nx1 > nx0 && ny1 > ny0)) return;
            float nu0 = (float) (au0 + (au1 - au0) * ((nx0 - ax0) / spanX));
            float nu1 = (float) (au0 + (au1 - au0) * ((nx1 - ax0) / spanX));
            float nv0 = (float) (av0 + (av1 - av0) * ((ny0 - ay0) / spanY));
            float nv1 = (float) (av0 + (av1 - av0) * ((ny1 - ay0) / spanY));
            SvgQuad.submit(graphics, setup, (float) nx0, (float) ny0, (float) nx1, (float) ny1,
                    nu0, nv0, nu1, nv1, null, finalAlpha, null, rgb, strokeLevel);
        }

        @Override
        public void close() {
            if (glow != null) glow.close();
            if (paint != null) paint.close();
            if (mask != null) mask.close();
            if (gpuPaintView != null) gpuPaintView.close();
            if (gpuPaint != null) gpuPaint.close();
        }
    }
}
