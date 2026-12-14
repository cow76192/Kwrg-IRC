package me.cookie.kwrg.util.skyblock;

import com.google.common.collect.ImmutableMultimap;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import me.cookie.kwrg.mixin.accessor.CustomDataAccessor;
import me.cookie.kwrg.module.modules.functions.PackDisablerModule;
import me.cookie.kwrg.util.ServerPackManager;
import net.fabricmc.fabric.api.resource.v1.ResourceLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.item.MissingItemModel;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ResolvableProfile;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class SkyblockItemModels {
    // Model names and texture hashes from Noamm9's PackDisabler 1.1.5 skyblock-items.json.
    // The repo's stack ID is often a carrier (paper), not the intended appearance.
    private record Appearance(Identifier model, String texture) {}
    private static final Map<String, Appearance> ITEMS = load();
    private static final Map<String, ResolvableProfile> PROFILES = new ConcurrentHashMap<>();
    private static final Identifier ARROW = Identifier.withDefaultNamespace("arrow");

    private static final Map<Identifier, Boolean> CUSTOM_MODELS = new ConcurrentHashMap<>();

    public static void init() {
        ResourceLoader.get(PackType.CLIENT_RESOURCES).registerReloadListener(
                Identifier.fromNamespaceAndPath("kwrg", "skyblock_item_overrides"),
                (ResourceManagerReloadListener) manager -> CUSTOM_MODELS.clear());
    }

    // The active resource stack determines the winner, including texture-only packs.
    // Resolve each ID once per reload instead of probing the pack files every frame.
    private static boolean overridden(Identifier model) {
        return CUSTOM_MODELS.computeIfAbsent(model, id -> {
            ResourceManager resources = Minecraft.getInstance().getResourceManager();
            return custom(resources, id.withPath("items/" + id.getPath() + ".json"))
                    || custom(resources, id.withPath("models/" + id.getPath() + ".json"))
                    || custom(resources, id.withPath("textures/" + id.getPath() + ".png"));
        });
    }

    private static boolean custom(ResourceManager resources, Identifier path) {
        return resources.getResource(path).map(resource -> !ServerPackManager.isManaged(resource.sourcePackId()))
                .orElse(false);
    }

    private SkyblockItemModels() {}

    private static Map<String, Appearance> load() {
        Map<String, Appearance> items = new HashMap<>();
        try (var stream = SkyblockItemModels.class.getResourceAsStream("/kwrg-skyblock-models.tsv")) {
            if (stream == null) throw new IOException("Missing SkyBlock model table");
            try (var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                for (String line; (line = reader.readLine()) != null;) {
                    String[] fields = line.split("\t");
                    Identifier model = Identifier.withDefaultNamespace(fields[1]);
                    items.put(fields[0], new Appearance(model, fields.length == 3 ? fields[2] : null));
                }
            }
        } catch (IOException | RuntimeException e) {
            LoggerFactory.getLogger("kwrg").warn("Cannot load SkyBlock item appearances", e);
            return Map.of();
        }
        return Map.copyOf(items);
    }

    private static CompoundTag data(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return data == null ? null : ((CustomDataAccessor) (Object) data).kwrg$getTag();
    }

    private static Appearance lookup(CompoundTag tag, String key) {
        return ITEMS.get(tag.getStringOr(key, "").replace(':', '-'));
    }

    private static String texture(CompoundTag tag, Appearance item) {
        Appearance skin = lookup(tag, "skin");
        return skin != null && skin.texture != null ? skin.texture : item.texture;
    }

    // Check the ID, since actual hoppers share the legacy Tuba model.
    private static boolean preferIcon(Identifier original, CompoundTag tag, Appearance item) {
        boolean enabled = switch (tag.getStringOr("id", "")) {
            case "WEIRD_TUBA", "WEIRDER_TUBA" -> PackDisablerModule.CONFIG.get().packDisablerTubaIcons;
            default -> "player_head".equals(item.model.getPath()) && PackDisablerModule.CONFIG.get().packDisablerHeadIcons;
        };
        return enabled && original.getPath().startsWith("item/")
                && !(Minecraft.getInstance().getModelManager().getItemModel(original) instanceof MissingItemModel);
    }

    public static Identifier model(ItemStack stack, Identifier original) {
        if (overridden(original)) return original;
        CompoundTag tag = data(stack);
        if (tag == null) return original;
        Appearance item = lookup(tag, "id");
        if (item == null) return !tag.contains("id") && tag.contains("quiver_arrow") ? ARROW : original;
        if (preferIcon(original, tag, item)) return original;
        if ("player_head".equals(item.model.getPath())) {
            if (!stack.has(DataComponents.PROFILE) && texture(tag, item) == null) return original;
        }
        return item.model;
    }

    public static ResolvableProfile headProfile(ItemStack stack) {
        Identifier original = stack.get(DataComponents.ITEM_MODEL);
        if (original == null || !"hypixel_skyblock".equals(original.getNamespace()) || overridden(original)) return null;
        CompoundTag tag = data(stack);
        if (tag == null) return null;
        Appearance item = lookup(tag, "id");
        if (item == null || !"player_head".equals(item.model.getPath()) || preferIcon(original, tag, item)) return null;
        String hash = texture(tag, item);
        return hash == null ? null : PROFILES.computeIfAbsent(hash, SkyblockItemModels::createProfile);
    }

    private static ResolvableProfile createProfile(String hash) {
        String json = "{\"textures\":{\"SKIN\":{\"url\":\"https://textures.minecraft.net/texture/" + hash + "\"}}}";
        String value = Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
        PropertyMap properties = new PropertyMap(ImmutableMultimap.of("textures", new Property("textures", value)));
        UUID id = UUID.nameUUIDFromBytes(hash.getBytes(StandardCharsets.UTF_8));
        return ResolvableProfile.createResolved(new GameProfile(id, "SkyBlock", properties));
    }
}
