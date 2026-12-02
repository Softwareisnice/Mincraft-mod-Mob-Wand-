package dev.astralwand.fabric;

import dev.astralwand.common.AstralWandItem;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.Item;
import net.minecraft.core.Registry;

public final class ModItems {
    public static final String MOD_ID = "astralwand";
    public static final Identifier ASTRAL_WAND_ID = Identifier.fromNamespaceAndPath(MOD_ID, "astral_wand");
    public static final Item ASTRAL_WAND = Registry.register(
            BuiltInRegistries.ITEM,
            ASTRAL_WAND_ID,
            new AstralWandItem(new Item.Properties()
                    .setId(ResourceKey.create(Registries.ITEM, ASTRAL_WAND_ID))
                    .stacksTo(1))
    );

    /** Ensures the static item registration runs during mod initialization. */
    public static void bootstrap() {
    }

    private ModItems() {
    }
}
