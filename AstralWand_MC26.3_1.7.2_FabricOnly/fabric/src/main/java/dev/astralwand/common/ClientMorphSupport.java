package dev.astralwand.common;

import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * Keeps the visual mob body attached to the real player without ever replacing
 * the camera entity. Movement, mining, attacking blocks and packet ownership
 * therefore remain attached to the actual local player.
 */
public final class ClientMorphSupport {
    private static final String DISPLAY_MARKER = "astralwand:display:";
    private static CameraType cameraTypeToRestore;
    private static double cameraDistanceToRestore = Double.NaN;

    private ClientMorphSupport() { }

    public static void tickBeforeWorld(Minecraft minecraft) {
        tick(minecraft);
    }

    public static void tickAfterWorld(Minecraft minecraft) {
        tick(minecraft);
    }

    private static void tick(Minecraft minecraft) {
        if (minecraft.level == null || minecraft.player == null) {
            restoreView(minecraft);
            return;
        }

        Mob displayMob = findDisplayMob(minecraft);
        if (displayMob == null) {
            restoreView(minecraft);
            return;
        }

        // The player remains the camera and the controlled entity. Only the
        // non-physical visual copy follows the player's coordinates.
        displayMob.noPhysics = true;
        displayMob.setNoAi(true);
        displayMob.setNoGravity(true);
        displayMob.setDeltaMovement(Vec3.ZERO);
        displayMob.setPos(minecraft.player.getX(), minecraft.player.getY(), minecraft.player.getZ());
        displayMob.setYRot(minecraft.player.getYRot());
        displayMob.setXRot(minecraft.player.getXRot());
        displayMob.setYBodyRot(minecraft.player.getYRot());
        displayMob.setYHeadRot(minecraft.player.getYHeadRot());

        // Show the actual creature model in third person without moving control
        // to the display entity. Keep the saved camera setting for form exit.
        if (cameraTypeToRestore == null) {
            cameraTypeToRestore = minecraft.options.getCameraType();
        }
        if (minecraft.options.getCameraType() != CameraType.THIRD_PERSON_BACK) {
            minecraft.options.setCameraType(CameraType.THIRD_PERSON_BACK);
        }
        AttributeInstance cameraDistance = minecraft.player.getAttribute(Attributes.CAMERA_DISTANCE);
        if (cameraDistance != null) {
            if (Double.isNaN(cameraDistanceToRestore)) {
                cameraDistanceToRestore = cameraDistance.getBaseValue();
            }
            double height = displayMob.getBbHeight();
            double width = displayMob.getBbWidth();
            // Low mobs stay close to the camera; very large mobs (dragon, ravager)
            // get extra room so the complete body remains visible.
            double desiredDistance = Math.max(3.0D,
                    Math.min(16.0D, 2.8D + height * 0.70D + width * 0.35D));
            cameraDistance.setBaseValue(desiredDistance);
        }
    }

    private static Mob findDisplayMob(Minecraft minecraft) {
        var player = minecraft.player;
        String expectedName = DISPLAY_MARKER + player.getUUID();
        AABB searchBox = player.getBoundingBox().inflate(20.0D);
        return minecraft.level.getEntitiesOfClass(Mob.class, searchBox,
                        mob -> mob.getCustomName() != null
                                && expectedName.equals(mob.getCustomName().getString()))
                .stream().findFirst().orElse(null);
    }

    private static void restoreView(Minecraft minecraft) {
        if (minecraft.player != null && !Double.isNaN(cameraDistanceToRestore)) {
            AttributeInstance cameraDistance = minecraft.player.getAttribute(Attributes.CAMERA_DISTANCE);
            if (cameraDistance != null) {
                cameraDistance.setBaseValue(cameraDistanceToRestore);
            }
        }
        cameraDistanceToRestore = Double.NaN;
        if (cameraTypeToRestore != null) {
            minecraft.options.setCameraType(cameraTypeToRestore);
            cameraTypeToRestore = null;
        }
    }
}
