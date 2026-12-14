package me.cookie.kwrg.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import me.cookie.kwrg.irc.manager.NickManager;
import me.cookie.kwrg.mixin.accessor.FontManagerAccessor;
import me.cookie.kwrg.mixin.accessor.MinecraftAccessor;
import me.cookie.kwrg.util.ServerPackManager;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.font.FontSet;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.client.gui.font.glyphs.SpecialGlyphs;
import net.minecraft.client.Minecraft;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;

@Mixin(Font.class)
public abstract class FontMixin {

    @Unique private static final Identifier KWRG_SKYBLOCK_ICONS = Identifier.fromNamespaceAndPath("kwrg", "skyblock_icons");

    // Keep the width calculator and renderer on the same glyph. The map font reuses
    // the stats code points, so never redirect its glyphs to the default icon sheet.
    @ModifyExpressionValue(method = {"getGlyph", "lambda$new$0"}, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GlyphSource;getGlyph(I)Lnet/minecraft/client/gui/font/glyphs/BakedGlyph;"))
    private BakedGlyph kwrg$skyblockSymbols(BakedGlyph original, int codePoint, Style style) {
        if ((codePoint < 0xE000 || codePoint > 0xF8FF)
                && codePoint != 0x2714 && codePoint != 0x2716 && codePoint != 0x12DE) return original;
        if (original.info() != SpecialGlyphs.MISSING || !ServerPackManager.useLocalModels()) return original;
        if (!(style.getFont() instanceof FontDescription.Resource font)
                || "hypixel_skyblock".equals(font.id().getNamespace())) return original;
        var manager = ((MinecraftAccessor) Minecraft.getInstance()).kwrg$getFontManager();
        var sets = ((FontManagerAccessor) manager).kwrg$getFontSets();
        FontSet defaults = sets.get(Minecraft.DEFAULT_FONT);
        if (defaults != null) {
            BakedGlyph glyph = defaults.source(false).getGlyph(codePoint);
            if (glyph.info() != SpecialGlyphs.MISSING) return glyph;
        }
        FontSet icons = sets.get(KWRG_SKYBLOCK_ICONS);
        return icons == null ? original : icons.source(false).getGlyph(codePoint);
    }

    @Shadow public abstract int width(FormattedCharSequence text);

    @ModifyVariable(
            method = "prepareText(Lnet/minecraft/util/FormattedCharSequence;FFIZZI)Lnet/minecraft/client/gui/Font$PreparedText;",
            at = @At("HEAD"),
            ordinal = 0,
            argsOnly = true
    )
    private FormattedCharSequence kwrg$wrapFormattedCharSequence(FormattedCharSequence text) {
        return NickManager.wrap(text);
    }

    @ModifyVariable(
            method = "prepareText(Ljava/lang/String;FFIZI)Lnet/minecraft/client/gui/Font$PreparedText;",
            at = @At("HEAD"),
            ordinal = 0,
            argsOnly = true
    )
    private String kwrg$wrapPlainText(String text) {
        return NickManager.replaceNick(text);
    }

    @ModifyVariable(
            method = "prepare8xTextOutline",
            at = @At("HEAD"),
            ordinal = 0,
            argsOnly = true
    )
    private FormattedCharSequence kwrg$wrapOutlineText(FormattedCharSequence str) {
        return NickManager.wrap(str);
    }

    @ModifyVariable(
            method = "width(Lnet/minecraft/util/FormattedCharSequence;)I",
            at = @At("HEAD"),
            ordinal = 0,
            argsOnly = true
    )
    private FormattedCharSequence kwrg$wrapWidthCharSeq(FormattedCharSequence text) {
        return NickManager.wrap(text);
    }

    @ModifyVariable(
            method = "width(Ljava/lang/String;)I",
            at = @At("HEAD"),
            ordinal = 0,
            argsOnly = true
    )
    private String kwrg$wrapWidthString(String str) {
        return NickManager.replaceNick(str);
    }

    @Inject(
            method = "width(Lnet/minecraft/network/chat/FormattedText;)I",
            at = @At("HEAD"),
            cancellable = true
    )
    private void kwrg$wrapWidthFormattedText(FormattedText text, CallbackInfoReturnable<Integer> cir) {
        if (NickManager.isEnabled() && text != null) {
            cir.setReturnValue(this.width(NickManager.wrap(Language.getInstance().getVisualOrder(text))));
        }
    }
}
