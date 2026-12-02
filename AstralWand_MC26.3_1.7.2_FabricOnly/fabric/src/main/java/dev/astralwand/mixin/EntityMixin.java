package dev.astralwand.mixin;

import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Makes the visual morph body completely non-interactive and non-physical. */
@Mixin(Entity.class)
public abstract class EntityMixin {
    private static final String ASTRAL_DISPLAY_PREFIX = "astralwand:display:";

    private boolean astralwand$isDisplayBody() {
        Entity self = (Entity) (Object) this;
        Component customName = self.getCustomName();
        return customName != null && customName.getString().startsWith(ASTRAL_DISPLAY_PREFIX);
    }

    @Inject(method = "isPickable", at = @At("HEAD"), cancellable = true)
    private void astralwand$disablePicking(CallbackInfoReturnable<Boolean> callback) {
        if (astralwand$isDisplayBody()) callback.setReturnValue(false);
    }

    @Inject(method = "isPushable", at = @At("HEAD"), cancellable = true)
    private void astralwand$disablePushing(CallbackInfoReturnable<Boolean> callback) {
        if (astralwand$isDisplayBody()) callback.setReturnValue(false);
    }

    @Inject(method = "isAttackable", at = @At("HEAD"), cancellable = true)
    private void astralwand$disableAttacking(CallbackInfoReturnable<Boolean> callback) {
        if (astralwand$isDisplayBody()) callback.setReturnValue(false);
    }

    @Inject(method = "canBeHitByProjectile", at = @At("HEAD"), cancellable = true)
    private void astralwand$disableProjectileHits(CallbackInfoReturnable<Boolean> callback) {
        if (astralwand$isDisplayBody()) callback.setReturnValue(false);
    }

    @Inject(method = "canBeCollidedWith", at = @At("HEAD"), cancellable = true)
    private void astralwand$disableCollisionTarget(Entity other, CallbackInfoReturnable<Boolean> callback) {
        if (astralwand$isDisplayBody()) callback.setReturnValue(false);
    }

    @Inject(method = "canCollideWith", at = @At("HEAD"), cancellable = true)
    private void astralwand$disableEntityCollision(Entity other, CallbackInfoReturnable<Boolean> callback) {
        Entity self = (Entity) (Object) this;
        Component otherName = other == null ? null : other.getCustomName();
        boolean otherIsDisplay = otherName != null
                && otherName.getString().startsWith(ASTRAL_DISPLAY_PREFIX);
        if (astralwand$isDisplayBody() || otherIsDisplay) callback.setReturnValue(false);
    }
}
