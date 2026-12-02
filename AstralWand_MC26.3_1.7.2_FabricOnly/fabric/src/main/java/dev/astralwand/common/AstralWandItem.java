package dev.astralwand.common;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.ProjectileUtil;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;

/** Server-authoritative entry point for scanning and creature-form controls. */
public final class AstralWandItem extends Item {
    public AstralWandItem(Properties properties) {
        super(properties);
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        return true;
    }

    @Override
    public InteractionResult use(Level level, Player player, InteractionHand hand) {
        if (level.isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        if (!(player instanceof ServerPlayer serverPlayer)) {
            return InteractionResult.PASS;
        }

        // Sneak + right-click always opens the archive, even while transformed.
        if (player.isShiftKeyDown()) {
            ScanManager.openCreatureMenu(serverPlayer);
            return InteractionResult.SUCCESS;
        }

        // A form owns right-click while active; it must never accidentally start a scan.
        if (ScanManager.hasActiveForm(serverPlayer)) {
            ScanManager.performFormAction(serverPlayer);
            return InteractionResult.SUCCESS;
        }

        HitResult hit = ProjectileUtil.getHitResultOnViewVector(
                player,
                entity -> entity instanceof Mob,
                28.0D
        );
        if (hit instanceof EntityHitResult entityHit && entityHit.getEntity() instanceof Mob target) {
            ScanManager.begin(serverPlayer, target);
        } else {
            serverPlayer.sendSystemMessage(Component.literal(
                    "No creature in range. Aim at a creature and right-click to scan."), true);
        }
        return InteractionResult.SUCCESS;
    }
}
