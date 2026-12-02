package dev.astralwand.mixin;

import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.EntityHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Stops the client from ever sending an attack/interact packet for a morph display body. */
@Mixin(MultiPlayerGameMode.class)
public abstract class MultiPlayerGameModeMixin {
    private static final String ASTRAL_DISPLAY_PREFIX = "astralwand:display:";

    private static boolean astralwand$isDisplayBody(Entity entity) {
        return entity.getCustomName() != null
                && entity.getCustomName().getString().startsWith(ASTRAL_DISPLAY_PREFIX);
    }

    @Inject(method = "attack", at = @At("HEAD"), cancellable = true)
    private void astralwand$cancelDisplayAttack(Player player, Entity entity, CallbackInfo callback) {
        if (astralwand$isDisplayBody(entity)) callback.cancel();
    }

    @Inject(method = "interact", at = @At("HEAD"), cancellable = true)
    private void astralwand$cancelDisplayInteract(Player player, Entity entity, EntityHitResult hitResult,
                                                   InteractionHand hand,
                                                   CallbackInfoReturnable<InteractionResult> callback) {
        if (astralwand$isDisplayBody(entity)) callback.setReturnValue(InteractionResult.PASS);
    }
}
