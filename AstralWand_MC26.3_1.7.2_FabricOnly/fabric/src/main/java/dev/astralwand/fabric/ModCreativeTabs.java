package dev.astralwand.fabric;

import net.fabricmc.fabric.api.creativetab.v1.FabricCreativeModeTab;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.item.ItemStack;

/** Registers the dedicated Astral Wand creative-inventory tab. */
public final class ModCreativeTabs {
    private static final ResourceKey<CreativeModeTab> ASTRAL_WAND_TAB_KEY =
            ResourceKey.create(
                    BuiltInRegistries.CREATIVE_MODE_TAB.key(),
                    Identifier.fromNamespaceAndPath(ModItems.MOD_ID, "main")
            );

    private static final CreativeModeTab ASTRAL_WAND_TAB = FabricCreativeModeTab.builder()
            .title(Component.translatable("itemGroup.astralwand.main"))
            .icon(() -> new ItemStack(ModItems.ASTRAL_WAND))
            .displayItems((parameters, output) -> output.accept(ModItems.ASTRAL_WAND))
            .build();

    private ModCreativeTabs() {
    }

    public static void register() {
        Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, ASTRAL_WAND_TAB_KEY, ASTRAL_WAND_TAB);
    }
}
