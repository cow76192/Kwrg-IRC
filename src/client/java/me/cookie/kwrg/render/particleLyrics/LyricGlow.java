package me.cookie.kwrg.render.particleLyrics;

import com.mojang.renderpearl.api.pipeline.PrimitiveTopology;
import com.mojang.renderpearl.api.pipeline.BlendFunction;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import me.cookie.kwrg.module.modules.style.ParticleLyricsModule;
import me.cookie.kwrg.render.WorldOverlayRender;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BindGroupLayouts;
import net.minecraft.client.renderer.rendertype.RenderSetup;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

/** One atlas per active line. Each cell contains a complete glyph, independent of particle sampling. */
final class LyricGlow implements AutoCloseable {
    // At 200% spread the outer falloff reaches 22 font pixels. Leave a filtering border.
    private static final int PAD = LyricDistanceFields.PAD;
    private static final Identifier SHADER = Identifier.fromNamespaceAndPath("kwrg", "core/world_lyrics");
    private static final RenderPipeline PIPELINE = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("kwrg", "pipeline/lyric_glow"))
            .withVertexShader(SHADER).withFragmentShader(SHADER)
            .withBindGroupLayout(BindGroupLayouts.DYNAMIC_TRANSFORMS)
            .withBindGroupLayout(BindGroupLayouts.PROJECTION)
            .withBindGroupLayout(BindGroupLayouts.SAMPLER0)
            .withVertexBinding(0, DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP)
            .withPrimitiveTopology(PrimitiveTopology.QUADS)
            .withColorTargetState(new ColorTargetState(BlendFunction.TRANSLUCENT_PREMULTIPLIED_ALPHA))
            .withDepthStencilState(Optional.empty()).withCull(false).build();
    private static final ArrayDeque<Atlas> IDLE = new ArrayDeque<>();
    private static int nextId;

    private static final class Atlas {
        final Identifier id = Identifier.fromNamespaceAndPath("kwrg", "lyric_glow/" + nextId++);
        final DynamicTexture texture;
        final RenderType type;
        final int width, height;

        Atlas(int w, int h) {
            width = Math.ceilDiv(w, 64) * 64;
            height = Math.ceilDiv(h, 64) * 64;
            texture = new DynamicTexture(id::toString, width, height, true);
            Minecraft.getInstance().getTextureManager().register(id, texture);
            type = RenderType.create("kwrg_lyric_glow", RenderSetup.builder(PIPELINE)
                    .withTexture("Sampler0", id, () -> RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR))
                    .createRenderSetup());
        }

        static Atlas acquire(int w, int h) {
            for (var it = IDLE.iterator(); it.hasNext();) {
                Atlas atlas = it.next();
                if (atlas.width >= w && atlas.height >= h && atlas.width * atlas.height <= 3L * w * h) {
                    it.remove();
                    return atlas;
                }
            }
            return new Atlas(w, h);
        }

        void release() {
            Minecraft.getInstance().getTextureManager().release(id);
        }
    }

    private record Cell(int x, int y, int width, int height, CompletableFuture<byte[]> pixels) {}
    private final List<Cell> cells = new ArrayList<>();
    private final Cell[] letters;
    private final int width, height;
    private Atlas atlas;

    LyricGlow(ParticleLyricsRenderer.Row row) {
        var glyphs = row.letters();
        letters = new Cell[glyphs.size()];

        int cellWidth = 2 * PAD + glyphs.stream().mapToInt(l -> l.mask().image().getWidth()).max().orElseThrow();
        int cellHeight = 2 * PAD + glyphs.stream().mapToInt(l -> l.mask().image().getHeight()).max().orElseThrow();
        int columns = (int) Math.ceil(Math.sqrt(glyphs.size()));
        var unique = new HashMap<String, Cell>();

        for (int i = 0; i < glyphs.size(); i++) {
            var letter = glyphs.get(i);
            letters[i] = unique.computeIfAbsent(letter.glyph().text(), text -> {
                var glyph = letter.mask().image();
                Cell cell = new Cell(cells.size() % columns * cellWidth, cells.size() / columns * cellHeight,
                        glyph.getWidth() + 2 * PAD, glyph.getHeight() + 2 * PAD, LyricDistanceFields.get(text, glyph));
                cells.add(cell);
                return cell;
            });
        }
        width = Math.min(columns, cells.size()) * cellWidth;
        height = Math.ceilDiv(cells.size(), columns) * cellHeight;
    }

    // Never wait for a worker in the render loop. The particles can already animate.
    private boolean prepare() {
        if (atlas != null) return true;
        for (Cell cell : cells) if (cell.pixels.state() != CompletableFuture.State.SUCCESS) return false;

        atlas = Atlas.acquire(width, height);
        var buffer = atlas.texture.getPixels().getPixelBytes();
        for (Cell cell : cells) {
            byte[] pixels = cell.pixels.resultNow();
            int stride = cell.width * 4;
            for (int y = 0; y < cell.height; y++) {
                buffer.put(((cell.y + y) * atlas.width + cell.x) * 4, pixels, y * stride, stride);
            }
        }
        atlas.texture.upload();
        return true;
    }

    void draw(WorldOverlayRender.Context context, ParticleLyricsRenderer.Animation animation, float scale) {
        if (!prepare()) return;
        int rgb = ParticleLyricsModule.glowRgb();
        // This pass is unlit, so UV2 carries the two percentages without rebuilding the atlas.
        int strength = ParticleLyricsModule.glowStrength();
        int spread = ParticleLyricsModule.glowSpread();
        int margin = Math.max(2, Math.ceilDiv(11 * spread, 100) + 1);
        int inset = PAD - margin;

        float du = 1f / atlas.width;
        float dv = 1f / atlas.height;

        context.submitNodeCollector().submitCustomGeometry(context.poseStack(), atlas.type, (entry, vertices) -> {
            var matrix = entry.pose();
            var letters = animation.row().letters();
            for (int i = 0; i < letters.size(); i++) {
                var letter = letters.get(i);
                float progress = animation.progress(letter);
                if (progress <= 0) continue;

                float intensity = progress * progress * (1 - animation.fade());
                int color = rgb | (Math.round(255 * intensity * intensity) << 24);
                if ((color >>> 24) == 0) continue;

                Cell cell = this.letters[i];
                float x = (letter.offset() + letter.mask().left() - margin - animation.row().width() / 2) * scale;
                float y = (margin - letter.mask().top()) * scale;
                float right = x + (cell.width - 2 * inset) * scale;
                float bottom = y - (cell.height - 2 * inset) * scale;
                float u = (cell.x + inset) * du;
                float v = (cell.y + inset) * dv;
                float u1 = (cell.x + cell.width - inset) * du;
                float v1 = (cell.y + cell.height - inset) * dv;
                vertices.addVertex(matrix, x, y, 0).setColor(color).setUv(u, v).setUv2(strength, spread);
                vertices.addVertex(matrix, x, bottom, 0).setColor(color).setUv(u, v1).setUv2(strength, spread);
                vertices.addVertex(matrix, right, bottom, 0).setColor(color).setUv(u1, v1).setUv2(strength, spread);
                vertices.addVertex(matrix, right, y, 0).setColor(color).setUv(u1, v).setUv2(strength, spread);
            }
        });
    }

    @Override
    public void close() {
        if (atlas == null) return;
        if (IDLE.size() == 2) IDLE.removeFirst().release();
        IDLE.addLast(atlas);
        atlas = null;
    }

    static void clearCache() {
        while (!IDLE.isEmpty()) IDLE.removeFirst().release();
        LyricDistanceFields.clear();
    }
}
