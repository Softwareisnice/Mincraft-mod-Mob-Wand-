package dev.astralwand.common;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Server-side scan and morph controller.
 *
 * The player's own body is hidden for the duration of a form. A display-only
 * copy of the scanned creature supplies the actual Minecraft mob model and
 * texture. It is synchronised to the player's position and made non-physical on
 * both logical sides so it cannot push or carry the player.
 */
public final class ScanManager {
    private static final int SCAN_TICKS = 60;
    private static final double MAX_SCAN_DISTANCE = 32.0D;
    private static final int MAX_STORED_FORMS = 36;
    private static final String DISPLAY_MARKER = "astralwand:display:";
    private static final List<EquipmentSlot> HIDDEN_EQUIPMENT_SLOTS = List.of(
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS,
            EquipmentSlot.FEET, EquipmentSlot.OFFHAND);

    private static final Map<UUID, ScanSession> SCANS = new HashMap<>();
    private static final Map<UUID, LinkedHashSet<String>> SCANNED_FORMS = new HashMap<>();
    private static final Map<UUID, String> SELECTED_FORMS = new HashMap<>();
    private static final Map<UUID, String> ACTIVE_FORMS = new HashMap<>();
    private static final Map<UUID, FormState> FORM_STATES = new HashMap<>();
    private static final Map<UUID, FlightState> FLIGHT_STATES = new HashMap<>();
    private static final Map<UUID, Long> ACTION_COOLDOWNS = new HashMap<>();
    private static final Map<UUID, Long> SHELL_GUARD_END = new HashMap<>();
    private static final Map<UUID, Boolean> SHELL_GUARD_PREVIOUS = new HashMap<>();

    private static long serverTick;
    private static final Method CREEPER_SET_SWELL_DIR = findCreeperSwellSetter();

    private ScanManager() {
    }

    // ---------------------------------------------------------------------
    // Scanning
    // ---------------------------------------------------------------------

    public static void begin(ServerPlayer player, Mob target) {
        UUID playerId = player.getUUID();
        if (SCANS.containsKey(playerId)) {
            player.sendSystemMessage(Component.literal("A scan is already in progress."), true);
            return;
        }
        if (target == null || !target.isAlive() || target.isRemoved()
                || target.level() != player.level()
                || player.distanceTo(target) > MAX_SCAN_DISTANCE) {
            player.sendSystemMessage(Component.literal("The creature is not a valid scan target."), true);
            return;
        }

        deactivateForm(player, false);

        ScanSession session = new ScanSession(
                target,
                0,
                target.isNoAi(),
                target.isNoGravity(),
                target.isPermanentlyInvulnerable(),
                target.getDeltaMovement(),
                target.getTarget()
        );
        freezeScannedMob(target);
        SCANS.put(playerId, session);
        player.sendSystemMessage(
                Component.literal("Scanning " + target.getName().getString() + "... 0%"), true);
    }

    public static void tick(MinecraftServer server) {
        serverTick++;
        tickScans(server);
        tickForms(server);
        ACTION_COOLDOWNS.entrySet().removeIf(entry -> entry.getValue() <= serverTick);
    }

    private static void tickScans(MinecraftServer server) {
        Iterator<Map.Entry<UUID, ScanSession>> iterator = SCANS.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, ScanSession> entry = iterator.next();
            UUID playerId = entry.getKey();
            ScanSession session = entry.getValue();
            ServerPlayer player = server.getPlayerList().getPlayer(playerId);
            Mob target = session.target();

            if (player == null) {
                restoreScannedMob(session);
                iterator.remove();
                continue;
            }

            if (target.isRemoved() || !target.isAlive() || target.level() != player.level()
                    || player.distanceTo(target) > MAX_SCAN_DISTANCE) {
                restoreScannedMob(session);
                iterator.remove();
                player.sendSystemMessage(
                        Component.literal("Scan interrupted. Keep the creature nearby."), true);
                continue;
            }

            // Re-apply every tick so AI, movement and an active Creeper fuse stay stopped.
            freezeScannedMob(target);
            int elapsed = session.elapsedTicks() + 1;
            ServerLevel level = (ServerLevel) target.level();
            emitRotatingScanBeam(level, target, elapsed);
            emitWandBeaconBeam(level, player, elapsed);
            entry.setValue(session.withElapsed(elapsed));

            if (elapsed % 5 == 0 && elapsed < SCAN_TICKS) {
                int percent = Math.min(99, elapsed * 100 / SCAN_TICKS);
                player.sendSystemMessage(Component.literal(
                        "Scanning " + target.getName().getString() + "... " + percent + "%"), true);
            }

            if (elapsed >= SCAN_TICKS) {
                String entityId = BuiltInRegistries.ENTITY_TYPE.getKey(target.getType()).toString();
                LinkedHashSet<String> forms = SCANNED_FORMS.computeIfAbsent(
                        playerId, ignored -> new LinkedHashSet<>());
                forms.remove(entityId);
                forms.add(entityId);
                while (forms.size() > MAX_STORED_FORMS) {
                    forms.remove(forms.iterator().next());
                }

                restoreScannedMob(session.withElapsed(elapsed));
                iterator.remove();
                level.sendParticles(ParticleTypes.HAPPY_VILLAGER,
                        target.getX(), target.getY() + target.getBbHeight() * 0.5D, target.getZ(),
                        18, 0.45D, 0.55D, 0.45D, 0.02D);
                player.sendSystemMessage(Component.literal(
                        "Scan complete: " + entityId + ". Added to your Creature Archive. "
                                + "Sneak + right-click with the wand to open it."), false);
            }
        }
    }

    private static void freezeScannedMob(Mob mob) {
        mob.setNoAi(true);
        mob.setNoGravity(true);
        mob.setPermanentlyInvulnerable(true);
        mob.setTarget(null);
        mob.setDeltaMovement(Vec3.ZERO);
        cancelCreeperFuse(mob);
    }

    private static void restoreScannedMob(ScanSession session) {
        Mob target = session.target();
        if (target.isRemoved()) {
            return;
        }
        target.setNoAi(session.wasNoAi());
        target.setNoGravity(session.wasNoGravity());
        target.setPermanentlyInvulnerable(session.wasInvulnerable());
        LivingEntity previousTarget = session.previousTarget();
        target.setTarget(previousTarget != null && previousTarget.isAlive() ? previousTarget : null);
        target.setDeltaMovement(session.previousVelocity());
    }

    private static void emitRotatingScanBeam(ServerLevel level, LivingEntity target, int elapsed) {
        double progress = Math.min(1.0D, elapsed / (double) SCAN_TICKS);
        double radius = Math.max(0.06D, 0.52D * (1.0D - 0.82D * progress));
        double height = Math.max(0.8D, target.getBbHeight());
        double rotation = elapsed * 0.27D;

        for (int i = 0; i < 14; i++) {
            double fraction = i / 13.0D;
            double angle = rotation + fraction * Math.PI * 4.0D;
            double x = target.getX() + Math.cos(angle) * radius;
            double z = target.getZ() + Math.sin(angle) * radius;
            double y = target.getY() + 0.08D + height * fraction;
            level.sendParticles(ParticleTypes.END_ROD, x, y, z,
                    1, 0.0D, 0.0D, 0.0D, 0.0D);
        }

        if (elapsed % 2 == 0) {
            for (int i = 0; i < 4; i++) {
                double y = target.getY() + 0.12D + height * (i / 3.0D);
                level.sendParticles(ParticleTypes.WAX_ON, target.getX(), y, target.getZ(),
                        1, 0.0D, 0.0D, 0.0D, 0.0D);
            }
        }
    }

    private static void emitWandBeaconBeam(ServerLevel level, ServerPlayer player, int elapsed) {
        if (elapsed % 2 != 0) {
            return;
        }
        double yaw = Math.toRadians(player.getYRot());
        double x = player.getX() - Math.sin(yaw) * 0.35D + Math.cos(yaw) * 0.22D;
        double z = player.getZ() + Math.cos(yaw) * 0.35D + Math.sin(yaw) * 0.22D;
        double baseY = player.getY() + player.getBbHeight() * 0.72D;
        for (int i = 0; i < 12; i++) {
            level.sendParticles(ParticleTypes.END_ROD, x, baseY + i * 0.28D, z,
                    1, 0.005D, 0.0D, 0.005D, 0.0D);
        }
        level.sendParticles(ParticleTypes.WAX_ON, x, baseY + 1.65D, z,
                2, 0.025D, 0.08D, 0.025D, 0.0D);
    }

    // ---------------------------------------------------------------------
    // Creature archive and transformation
    // ---------------------------------------------------------------------

    public static void openCreatureMenu(ServerPlayer player) {
        LinkedHashSet<String> forms = SCANNED_FORMS.get(player.getUUID());
        player.sendSystemMessage(Component.literal("========== CREATURE ARCHIVE ==========")
                .withStyle(ChatFormatting.LIGHT_PURPLE), false);
        if (forms == null || forms.isEmpty()) {
            player.sendSystemMessage(Component.literal(
                    "Your archive is empty. Right-click a creature with the Astral Wand to scan it."), false);
            return;
        }

        player.sendSystemMessage(Component.literal("Choose a scanned form:"), false);
        int slot = 1;
        for (String id : forms) {
            String selected = id.equals(SELECTED_FORMS.get(player.getUUID())) ? "  <selected>" : "";
            Component line = Component.literal(slot + ". " + prettyName(id) + selected + "  ")
                    .append(Component.literal("[BECOME]")
                            .withStyle(Style.EMPTY.withColor(ChatFormatting.AQUA)
                                    .withClickEvent(new ClickEvent.RunCommand("/astralwand select " + slot))));
            player.sendSystemMessage(line, false);
            slot++;
        }
        player.sendSystemMessage(Component.literal(" ").append(
                Component.literal("[END FORM]").withStyle(Style.EMPTY.withColor(ChatFormatting.RED)
                        .withClickEvent(new ClickEvent.RunCommand("/astralwand deactivate")))), false);
        player.sendSystemMessage(Component.literal(
                "Right-click with the wand to use your form ability. Press Shift + right-click to reopen this archive."), false);
    }

    public static int selectForm(ServerPlayer player, int slot) {
        LinkedHashSet<String> forms = SCANNED_FORMS.get(player.getUUID());
        if (forms == null || slot < 1 || slot > forms.size()) {
            player.sendSystemMessage(Component.literal("That archive slot does not exist."), true);
            return 0;
        }
        String formId = forms.stream().skip(slot - 1L).findFirst().orElse(null);
        if (formId == null) {
            return 0;
        }

        deactivateForm(player, false);
        if (!activateForm(player, formId)) {
            return 0;
        }
        SELECTED_FORMS.put(player.getUUID(), formId);
        player.sendSystemMessage(Component.literal("You became: " + prettyName(formId) + "."), false);
        player.sendSystemMessage(Component.literal("FORM GUIDE: " + instructionFor(formId))
                .withStyle(ChatFormatting.YELLOW), false);
        return 1;
    }

    public static int deactivateSelectedForm(ServerPlayer player) {
        if (!ACTIVE_FORMS.containsKey(player.getUUID())) {
            player.sendSystemMessage(Component.literal("No creature form is currently active."), true);
            return 0;
        }
        deactivateForm(player, true);
        return 1;
    }

    public static boolean hasActiveForm(ServerPlayer player) {
        return ACTIVE_FORMS.containsKey(player.getUUID());
    }

    private static boolean activateForm(ServerPlayer player, String formId) {
        Mob displayMob = createDisguise(player, formId);
        if (displayMob == null) {
            player.sendSystemMessage(Component.literal(
                    "This creature type cannot be used as a visual form on this server."), true);
            return false;
        }

        Map<EquipmentSlot, ItemStack> hiddenEquipment = new EnumMap<>(EquipmentSlot.class);
        for (EquipmentSlot slot : HIDDEN_EQUIPMENT_SLOTS) {
            ItemStack equipped = player.getItemBySlot(slot);
            if (!equipped.isEmpty()) {
                hiddenEquipment.put(slot, equipped.copy());
                player.setItemSlot(slot, ItemStack.EMPTY);
            }
        }

        boolean wasInvisible = player.isInvisible();
        // Hide only the player renderer. The player entity remains the controlled entity.
        player.setInvisible(true);

        FORM_STATES.put(player.getUUID(), new FormState(displayMob, hiddenEquipment, wasInvisible));
        ACTIVE_FORMS.put(player.getUUID(), formId);
        applyPassiveForm(player, formId);
        return true;
    }

    private static Mob createDisguise(ServerPlayer player, String formId) {
        Identifier id = Identifier.tryParse(formId);
        if (id == null) {
            return null;
        }
        EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.get(id)
                .map(Holder.Reference::value)
                .orElse(null);
        if (type == null) {
            return null;
        }

        Entity entity = type.create(player.level(), EntitySpawnReason.COMMAND);
        if (!(entity instanceof Mob displayMob)) {
            return null;
        }

        displayMob.setPos(player.getX(), player.getY(), player.getZ());
        displayMob.setYRot(player.getYRot());
        displayMob.setXRot(player.getXRot());
        displayMob.setYBodyRot(player.getYRot());
        displayMob.setYHeadRot(player.getYRot());
        displayMob.setNoAi(true);
        displayMob.setNoGravity(true);
        displayMob.noPhysics = true;
        displayMob.setPermanentlyInvulnerable(true);
        displayMob.setSilent(true);
        displayMob.setPersistenceRequired();
        displayMob.setDeltaMovement(Vec3.ZERO);
        // Custom-name entity data is synchronised to clients; scoreboard tags are not.
        // The client uses this marker to disable local collision on the visual copy.
        displayMob.setCustomName(Component.literal(DISPLAY_MARKER + player.getUUID()));
        displayMob.setCustomNameVisible(false);
        displayMob.addTag("astralwand_disguise");
        displayMob.addTag("astralwand_owner_" + player.getUUID());

        if (!((ServerLevel) player.level()).addFreshEntity(displayMob)) {
            displayMob.discard();
            return null;
        }
        return displayMob;
    }

    private static void tickForms(MinecraftServer server) {
        // Iterate over a snapshot because ending a form removes its state.
        for (Map.Entry<UUID, String> entry : new ArrayList<>(ACTIVE_FORMS.entrySet())) {
            UUID playerId = entry.getKey();
            String formId = entry.getValue();
            ServerPlayer player = server.getPlayerList().getPlayer(playerId);

            if (player == null) {
                FormState state = FORM_STATES.remove(playerId);
                if (state != null && !state.displayMob().isRemoved()) {
                    state.displayMob().discard();
                }
                ACTIVE_FORMS.remove(playerId);
                FLIGHT_STATES.remove(playerId);
                ACTION_COOLDOWNS.remove(playerId);
                SHELL_GUARD_END.remove(playerId);
                SHELL_GUARD_PREVIOUS.remove(playerId);
                continue;
            }
            if (!player.isAlive()) {
                deactivateForm(player, false);
                continue;
            }

            FormState state = FORM_STATES.get(playerId);
            if (state == null || state.displayMob().isRemoved()) {
                deactivateForm(player, false);
                player.sendSystemMessage(Component.literal(
                        "Your creature form ended because its visual body could not be maintained."), true);
                continue;
            }

            syncDisplayMob(player, state.displayMob());
            emitFormAura((ServerLevel) player.level(), player, formId);
            applyPassiveForm(player, formId);
            applyMovementTrait(player, formId);

            Long guardEnd = SHELL_GUARD_END.get(playerId);
            if (guardEnd != null && serverTick >= guardEnd) {
                setAbilityInvulnerable(player, SHELL_GUARD_PREVIOUS.getOrDefault(playerId, false));
                SHELL_GUARD_END.remove(playerId);
                SHELL_GUARD_PREVIOUS.remove(playerId);
                player.sendSystemMessage(Component.literal("Shell Guard ended."), true);
            }
        }
    }

    private static void syncDisplayMob(ServerPlayer player, Mob displayMob) {
        if (displayMob.level() != player.level()) {
            displayMob.discard();
            return;
        }
        displayMob.noPhysics = true;
        displayMob.setNoAi(true);
        displayMob.setNoGravity(true);
        displayMob.setPermanentlyInvulnerable(true);
        displayMob.setTarget(null);
        displayMob.setDeltaMovement(Vec3.ZERO);
        displayMob.setPos(player.getX(), player.getY(), player.getZ());
        displayMob.setYRot(player.getYRot());
        displayMob.setXRot(player.getXRot());
        displayMob.setYBodyRot(player.getYRot());
        displayMob.setYHeadRot(player.getYRot());
    }


    private static void deactivateForm(ServerPlayer player, boolean announce) {
        UUID playerId = player.getUUID();
        ACTIVE_FORMS.remove(playerId);
        ACTION_COOLDOWNS.remove(playerId);
        Long guardEnd = SHELL_GUARD_END.remove(playerId);
        Boolean wasInvulnerable = SHELL_GUARD_PREVIOUS.remove(playerId);
        if (guardEnd != null) {
            setAbilityInvulnerable(player, wasInvulnerable != null && wasInvulnerable);
        }
        restoreFlight(player);

        FormState state = FORM_STATES.remove(playerId);
        if (state != null) {
            if (!state.displayMob().isRemoved()) {
                state.displayMob().discard();
            }
            state.hiddenEquipment().forEach((slot, stack) -> player.setItemSlot(slot, stack.copy()));
            player.setInvisible(state.wasInvisible());
        }
        if (announce) {
            player.sendSystemMessage(Component.literal(
                    "Creature form deactivated. Your normal appearance and movement are restored."), true);
        }
    }

    // ---------------------------------------------------------------------
    // Form abilities. These are movement, exploration and utility abilities.
    // ---------------------------------------------------------------------

    public static boolean performFormAction(ServerPlayer player) {
        String formId = ACTIVE_FORMS.get(player.getUUID());
        if (formId == null) {
            return false;
        }

        long readyAt = ACTION_COOLDOWNS.getOrDefault(player.getUUID(), 0L);
        if (serverTick < readyAt) {
            player.sendSystemMessage(Component.literal("Your creature skill is recharging."), true);
            return true;
        }

        String path = pathOf(formId);
        if (path.contains("enderman")) {
            performEnderStep(player);
        } else if (path.contains("warden")) {
            performWardenSurvey(player);
        } else if (path.contains("bee")) {
            performPollination(player);
        } else if (path.contains("allay")) {
            performAllayGather(player);
        } else if (path.contains("spider")) {
            performSilkLaunch(player);
        } else if (path.contains("creeper")) {
            performBlastJump(player);
        } else if (path.contains("slime")) {
            performLeap(player, 1.35D, 0.30D, 24L, "Gelatin Bounce");
        } else if (path.contains("frog")) {
            performLeap(player, 1.05D, 0.85D, 28L, "Tongue Vault");
        } else if (path.contains("rabbit")) {
            performLeap(player, 0.82D, 1.15D, 24L, "Long Hop");
        } else if (path.contains("horse") || path.contains("donkey") || path.contains("mule")) {
            performForwardBurst(player, 1.45D, 0.16D, 30L, "Gallop Burst");
        } else if (path.contains("zombie") || path.contains("husk") || path.contains("drowned")) {
            performForwardBurst(player, 1.18D, 0.42D, 35L, "Grave Rush");
        } else if (path.contains("blaze")) {
            performForwardBurst(player, 0.95D, 0.78D, 24L, "Flare Jet");
        } else if (path.contains("dragon")) {
            performForwardBurst(player, 1.8D, 0.65D, 45L, "Wing Surge");
        } else if (path.contains("ghast")) {
            performLeap(player, 1.25D, 0.15D, 30L, "Cloud Lift");
        } else if (path.contains("phantom")) {
            performDiveGlide(player);
        } else if (path.contains("bat")) {
            performEchoTrack(player, "Bat Echo");
        } else if (path.contains("fox")) {
            performBerryForage(player);
        } else if (path.contains("wolf")) {
            performPackCall(player);
        } else if (path.contains("cat") || path.contains("ocelot")) {
            performForwardBurst(player, 1.20D, 0.36D, 22L, "Predator Pounce");
        } else if (path.contains("turtle")) {
            performShellGuard(player);
        } else if (path.contains("guardian") || path.contains("dolphin") || path.contains("squid")
                || path.contains("fish") || path.contains("axolotl")) {
            performTidalSurge(player);
        } else if (path.contains("skeleton")) {
            performEchoTrack(player, "Bone Compass");
        } else if (path.contains("iron_golem")) {
            performLeap(player, 1.1D, 0.15D, 45L, "Colossus Vault");
        } else if (path.equals("pig")) {
            performSnoutSurvey(player);
        } else if (path.contains("chicken") || path.contains("parrot")) {
            performLeap(player, 0.75D, 0.75D, 20L, "Wing Flap");
        } else {
            performEchoTrack(player, "Creature Sense");
        }
        return true;
    }

    private static void performEnderStep(ServerPlayer player) {
        Vec3 look = player.getLookAngle();
        double x = player.getX() + look.x * 8.0D;
        double y = player.getY() + look.y * 3.0D;
        double z = player.getZ() + look.z * 8.0D;
        boolean teleported = player.randomTeleport(x, y, z, true, state -> false);
        if (teleported) {
            ACTION_COOLDOWNS.put(player.getUUID(), serverTick + 60L);
            player.sendSystemMessage(Component.literal("Ender Step: teleported."), true);
        } else {
            player.sendSystemMessage(Component.literal(
                    "No safe teleport position in that direction."), true);
        }
    }


    private static void performWardenSurvey(ServerPlayer player) {
        ServerLevel level = (ServerLevel) player.level();
        BlockPos origin = player.blockPosition();
        List<String> clues = new ArrayList<>();
        int scanned = 0;

        // A Warden-style vibration survey searches nearby blocks for resources and points of interest.
        for (int dx = -8; dx <= 8; dx++) {
            for (int dy = -6; dy <= 6; dy++) {
                for (int dz = -8; dz <= 8; dz++) {
                    BlockPos pos = origin.offset(dx, dy, dz);
                    BlockState state = level.getBlockState(pos);
                    String blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
                    boolean pointOfInterest = blockId.endsWith("_ore") || blockId.equals("ancient_debris")
                            || blockId.contains("chest") || blockId.contains("spawner")
                            || blockId.equals("amethyst_block") || blockId.equals("budding_amethyst");
                    if (pointOfInterest) {
                        scanned++;
                        if (clues.size() < 5) {
                            clues.add(blockId.replace('_', ' ') + " at " + pos.getX() + ", "
                                    + pos.getY() + ", " + pos.getZ());
                            level.sendParticles(ParticleTypes.SCULK_SOUL,
                                    pos.getX() + 0.5D, pos.getY() + 0.8D, pos.getZ() + 0.5D,
                                    5, 0.18D, 0.18D, 0.18D, 0.015D);
                        }
                    }
                }
            }
        }
        ACTION_COOLDOWNS.put(player.getUUID(), serverTick + 160L);
        player.sendSystemMessage(Component.literal("ECHO SURVEY — " + scanned + " signal(s) detected.")
                .withStyle(ChatFormatting.AQUA), false);
        if (clues.isEmpty()) {
            player.sendSystemMessage(Component.literal("No ore, chests or ancient signals within 8 blocks."), false);
        } else {
            for (String clue : clues) {
                player.sendSystemMessage(Component.literal("• " + clue), false);
            }
        }
    }

    private static void performPollination(ServerPlayer player) {
        ServerLevel level = (ServerLevel) player.level();
        BlockPos center = player.blockPosition();
        int grown = 0;
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                for (int dy = -2; dy <= 2; dy++) {
                    BlockPos pos = center.offset(dx, dy, dz);
                    BlockState state = level.getBlockState(pos);
                    if (state.getBlock() instanceof CropBlock crop && !crop.isMaxAge(state)) {
                        level.setBlock(pos, crop.getStateForAge(crop.getAge(state) + 1), 3);
                        level.sendParticles(ParticleTypes.HAPPY_VILLAGER,
                                pos.getX() + 0.5D, pos.getY() + 0.7D, pos.getZ() + 0.5D,
                                3, 0.18D, 0.22D, 0.18D, 0.01D);
                        grown++;
                    }
                }
            }
        }
        ACTION_COOLDOWNS.put(player.getUUID(), serverTick + 120L);
        player.sendSystemMessage(Component.literal("POLLINATE — helped " + grown + " crop(s) grow."), true);
    }

    private static void performAllayGather(ServerPlayer player) {
        int collected = 0;
        for (ItemEntity itemEntity : player.level().getEntitiesOfClass(
                ItemEntity.class, player.getBoundingBox().inflate(12.0D))) {
            if (itemEntity.isAlive() && !itemEntity.getItem().isEmpty()) {
                ItemStack stack = itemEntity.getItem().copy();
                if (player.addItem(stack)) {
                    itemEntity.discard();
                    collected++;
                    player.level().addParticle(ParticleTypes.HAPPY_VILLAGER,
                            itemEntity.getX(), itemEntity.getY() + 0.25D, itemEntity.getZ(),
                            0.0D, 0.08D, 0.0D);
                }
            }
        }
        ACTION_COOLDOWNS.put(player.getUUID(), serverTick + 80L);
        player.sendSystemMessage(Component.literal("ALLAY RETRIEVAL — collected " + collected + " item stack(s)."), true);
    }

    private static void performBerryForage(ServerPlayer player) {
        ServerLevel level = (ServerLevel) player.level();
        BlockPos origin = player.blockPosition();
        int gathered = 0;
        for (int dx = -6; dx <= 6; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                for (int dz = -6; dz <= 6; dz++) {
                    BlockPos pos = origin.offset(dx, dy, dz);
                    BlockState state = level.getBlockState(pos);
                    String blockId = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
                    if (blockId.equals("sweet_berry_bush") && state.hasProperty(net.minecraft.world.level.block.state.properties.BlockStateProperties.AGE_3)) {
                        int age = state.getValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.AGE_3);
                        if (age >= 2) {
                            int count = age == 3 ? 2 : 1;
                            ItemStack berries = new ItemStack(net.minecraft.world.item.Items.SWEET_BERRIES, count);
                            if (player.addItem(berries)) {
                                level.setBlock(pos, state.setValue(net.minecraft.world.level.block.state.properties.BlockStateProperties.AGE_3, 1), 2);
                                level.sendParticles(ParticleTypes.HAPPY_VILLAGER, pos.getX() + 0.5D,
                                        pos.getY() + 0.7D, pos.getZ() + 0.5D, 4, 0.2D, 0.2D, 0.2D, 0.01D);
                                gathered += count;
                            }
                        }
                    }
                }
            }
        }
        ACTION_COOLDOWNS.put(player.getUUID(), serverTick + 100L);
        player.sendSystemMessage(Component.literal("FOX FORAGE — gathered " + gathered + " sweet berry item(s)."), true);
    }

    private static void performPackCall(ServerPlayer player) {
        int called = 0;
        for (Mob mob : player.level().getEntitiesOfClass(Mob.class, player.getBoundingBox().inflate(24.0D))) {
            if (mob instanceof net.minecraft.world.entity.animal.wolf.Wolf wolf
                    && wolf.isTame() && wolf.isOwnedBy(player)) {
                wolf.setOrderedToSit(false);
                wolf.getNavigation().moveTo(player, 1.25D);
                called++;
            }
        }
        ACTION_COOLDOWNS.put(player.getUUID(), serverTick + 100L);
        player.sendSystemMessage(Component.literal("PACK CALL — " + called + " loyal wolf/wolves are following you."), true);
    }

    private static void performSnoutSurvey(ServerPlayer player) {
        ServerLevel level = (ServerLevel) player.level();
        BlockPos origin = player.blockPosition();
        List<String> clues = new ArrayList<>();
        for (int dx = -8; dx <= 8 && clues.size() < 5; dx++) {
            for (int dy = -5; dy <= 5 && clues.size() < 5; dy++) {
                for (int dz = -8; dz <= 8 && clues.size() < 5; dz++) {
                    BlockPos pos = origin.offset(dx, dy, dz);
                    String blockId = BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock()).getPath();
                    if (blockId.equals("gold_ore") || blockId.equals("deepslate_gold_ore")
                            || blockId.equals("raw_gold_block") || blockId.equals("gold_block")) {
                        clues.add(blockId.replace('_', ' ') + " at " + pos.getX() + ", "
                                + pos.getY() + ", " + pos.getZ());
                        level.sendParticles(ParticleTypes.HAPPY_VILLAGER, pos.getX() + 0.5D,
                                pos.getY() + 0.6D, pos.getZ() + 0.5D, 6, 0.18D, 0.18D, 0.18D, 0.01D);
                    }
                }
            }
        }
        ACTION_COOLDOWNS.put(player.getUUID(), serverTick + 140L);
        player.sendSystemMessage(Component.literal("SNUFFLE SENSE — " + clues.size() + " gold signal(s).")
                .withStyle(ChatFormatting.GOLD), false);
        if (clues.isEmpty()) {
            player.sendSystemMessage(Component.literal("No gold signals detected nearby."), false);
        } else {
            for (String clue : clues) player.sendSystemMessage(Component.literal("• " + clue), false);
        }
    }

    private static void performSilkLaunch(ServerPlayer player) {
        Vec3 look = player.getLookAngle().normalize();
        Vec3 current = player.getDeltaMovement();
        double lift = player.horizontalCollision ? 0.9D : 0.55D;
        player.setDeltaMovement(current.x * 0.35D + look.x * 1.15D,
                Math.max(current.y, lift), current.z * 0.35D + look.z * 1.15D);
        ACTION_COOLDOWNS.put(player.getUUID(), serverTick + 24L);
        player.sendSystemMessage(Component.literal("SILK LAUNCH — cling to a wall to keep climbing."), true);
    }

    private static void performBlastJump(ServerPlayer player) {
        Vec3 look = player.getLookAngle();
        Vec3 horizontal = new Vec3(look.x, 0.0D, look.z);
        if (horizontal.lengthSqr() < 1.0E-5D) horizontal = new Vec3(0.0D, 0.0D, 1.0D);
        horizontal = horizontal.normalize();
        Vec3 current = player.getDeltaMovement();
        player.setDeltaMovement(current.x * 0.25D + horizontal.x * 0.78D,
                Math.max(current.y, 1.15D), current.z * 0.25D + horizontal.z * 0.78D);
        player.level().playSound(null, player.blockPosition(),
                net.minecraft.sounds.SoundEvents.CREEPER_PRIMED,
                net.minecraft.sounds.SoundSource.PLAYERS, 0.5F, 1.6F);
        ((ServerLevel) player.level()).sendParticles(ParticleTypes.CLOUD,
                player.getX(), player.getY() + 0.15D, player.getZ(),
                16, 0.42D, 0.16D, 0.42D, 0.04D);
        ACTION_COOLDOWNS.put(player.getUUID(), serverTick + 55L);
        player.sendSystemMessage(Component.literal("BLAST JUMP — launched without damaging the world."), true);
    }

    private static void performLeap(ServerPlayer player, double lift, double forward, long cooldown, String label) {
        Vec3 look = player.getLookAngle();
        Vec3 horizontal = new Vec3(look.x, 0.0D, look.z);
        if (horizontal.lengthSqr() > 1.0E-5D) horizontal = horizontal.normalize().scale(forward);
        Vec3 current = player.getDeltaMovement();
        player.setDeltaMovement(current.x * 0.35D + horizontal.x,
                Math.max(current.y, lift), current.z * 0.35D + horizontal.z);
        ACTION_COOLDOWNS.put(player.getUUID(), serverTick + cooldown);
        player.sendSystemMessage(Component.literal(label + "!"), true);
    }

    private static void performForwardBurst(ServerPlayer player, double forward, double lift,
                                             long cooldown, String label) {
        Vec3 look = player.getLookAngle();
        Vec3 horizontal = new Vec3(look.x, 0.0D, look.z);
        if (horizontal.lengthSqr() < 1.0E-5D) {
            player.sendSystemMessage(Component.literal("Look in a direction first."), true);
            return;
        }
        horizontal = horizontal.normalize().scale(forward);
        Vec3 current = player.getDeltaMovement();
        player.setDeltaMovement(current.x * 0.25D + horizontal.x,
                Math.max(current.y, lift), current.z * 0.25D + horizontal.z);
        ACTION_COOLDOWNS.put(player.getUUID(), serverTick + cooldown);
        player.sendSystemMessage(Component.literal(label + "!"), true);
    }

    private static void performDiveGlide(ServerPlayer player) {
        Vec3 look = player.getLookAngle();
        Vec3 current = player.getDeltaMovement();
        player.setDeltaMovement(current.x * 0.3D + look.x * 1.0D,
                Math.min(current.y, -0.22D), current.z * 0.3D + look.z * 1.0D);
        ACTION_COOLDOWNS.put(player.getUUID(), serverTick + 30L);
        player.sendSystemMessage(Component.literal("PHANTOM DIVE — pull up to glide back into the sky."), true);
    }

    private static void performTidalSurge(ServerPlayer player) {
        if (!player.isInWater()) {
            player.sendSystemMessage(Component.literal("Tidal Surge only works while you are in water."), true);
            return;
        }
        Vec3 look = player.getLookAngle().normalize();
        Vec3 current = player.getDeltaMovement();
        player.setDeltaMovement(current.x + look.x * 1.35D,
                current.y + look.y * 0.55D, current.z + look.z * 1.35D);
        player.setAirSupply(player.getMaxAirSupply());
        ((ServerLevel) player.level()).sendParticles(ParticleTypes.BUBBLE,
                player.getX(), player.getY() + 0.4D, player.getZ(),
                28, 0.5D, 0.4D, 0.5D, 0.12D);
        ACTION_COOLDOWNS.put(player.getUUID(), serverTick + 35L);
        player.sendSystemMessage(Component.literal("TIDAL SURGE — current burst complete."), true);
    }

    private static void performEchoTrack(ServerPlayer player, String label) {
        Mob nearest = null;
        double nearestDistance = Double.MAX_VALUE;
        for (Mob mob : player.level().getEntitiesOfClass(
                Mob.class, player.getBoundingBox().inflate(20.0D), candidate -> candidate.isAlive()
                        && !candidate.entityTags().contains("astralwand_disguise"))) {
            double distance = player.distanceToSqr(mob);
            if (distance < nearestDistance) {
                nearestDistance = distance;
                nearest = mob;
            }
        }
        ACTION_COOLDOWNS.put(player.getUUID(), serverTick + 80L);
        if (nearest == null) {
            player.sendSystemMessage(Component.literal(label + " — no creature echoes nearby."), true);
            return;
        }
        int distance = (int) Math.round(Math.sqrt(nearestDistance));
        String direction = relativeDirection(player, nearest);
        player.sendSystemMessage(Component.literal(label + " — " + nearest.getName().getString()
                + " detected " + distance + " blocks " + direction + "."), true);
        ((ServerLevel) player.level()).sendParticles(ParticleTypes.SCULK_SOUL,
                nearest.getX(), nearest.getY() + nearest.getBbHeight() * 0.55D, nearest.getZ(),
                12, 0.35D, 0.35D, 0.35D, 0.02D);
    }

    private static String relativeDirection(ServerPlayer player, Entity target) {
        Vec3 delta = target.position().subtract(player.position());
        double yaw = Math.toRadians(player.getYRot());
        double forward = -Math.sin(yaw) * delta.x + Math.cos(yaw) * delta.z;
        double side = Math.cos(yaw) * delta.x + Math.sin(yaw) * delta.z;
        String fore = forward >= 0.0D ? "ahead" : "behind";
        String lateral = Math.abs(side) < 1.5D ? "" : (side > 0.0D ? " to your left" : " to your right");
        return fore + lateral;
    }

    private static void setAbilityInvulnerable(ServerPlayer player, boolean invulnerable) {
        var abilities = player.getAbilities();
        if (abilities.invulnerable != invulnerable) {
            abilities.invulnerable = invulnerable;
            player.onUpdateAbilities();
        }
    }

    private static void performShellGuard(ServerPlayer player) {
        UUID id = player.getUUID();
        SHELL_GUARD_PREVIOUS.putIfAbsent(id, player.getAbilities().invulnerable);
        SHELL_GUARD_END.put(id, serverTick + 60L);
        setAbilityInvulnerable(player, true);
        ACTION_COOLDOWNS.put(id, serverTick + 140L);
        player.sendSystemMessage(Component.literal("SHELL GUARD — protected for 3 seconds."), true);
    }

    private static void applyPassiveForm(ServerPlayer player, String entityId) {
        String path = pathOf(entityId);
        // No potion-effect shortcuts: the form's special movement is implemented directly.
        if (usesFlight(path)) {
            grantFlight(player);
        } else {
            restoreFlight(player);
        }
        if (isAquatic(path) && player.isInWater()) {
            player.setAirSupply(player.getMaxAirSupply());
        }
        if ((path.contains("blaze") || path.contains("strider")) && player.isOnFire()) {
            player.clearFire();
        }
    }

    private static void applyMovementTrait(ServerPlayer player, String entityId) {
        String path = pathOf(entityId);
        if (path.contains("spider") && player.horizontalCollision) {
            Vec3 velocity = player.getDeltaMovement();
            if (velocity.y < 0.24D) {
                player.setDeltaMovement(velocity.x, 0.24D, velocity.z);
            }
        }
        if (isAquatic(path) && player.isInWater()) {
            Vec3 velocity = player.getDeltaMovement();
            double horizontal = Math.sqrt(velocity.x * velocity.x + velocity.z * velocity.z);
            if (horizontal > 0.01D && horizontal < 1.25D) {
                player.setDeltaMovement(velocity.x * 1.035D, velocity.y, velocity.z * 1.035D);
            }
            player.setAirSupply(player.getMaxAirSupply());
        }
        if (path.contains("iron_golem") && player.onGround()) {
            player.resetFallDistance();
        }
    }

    private static void emitFormAura(ServerLevel level, ServerPlayer player, String entityId) {
        String path = pathOf(entityId);
        double x = player.getX();
        double y = player.getY();
        double z = player.getZ();
        double h = player.getBbHeight();

        if (path.contains("blaze")) {
            level.sendParticles(ParticleTypes.FLAME, x, y + 0.25D, z,
                    2, 0.28D, 0.12D, 0.28D, 0.01D);
            level.sendParticles(ParticleTypes.SMOKE, x, y + h * 0.75D, z,
                    1, 0.18D, 0.12D, 0.18D, 0.005D);
        } else if (path.contains("creeper")) {
            level.sendParticles(ParticleTypes.HAPPY_VILLAGER, x, y + 0.65D, z,
                    1, 0.28D, 0.35D, 0.28D, 0.0D);
            level.sendParticles(ParticleTypes.SMOKE, x, y + 0.2D, z,
                    1, 0.20D, 0.04D, 0.20D, 0.005D);
        } else if (path.contains("enderman")) {
            level.sendParticles(ParticleTypes.PORTAL, x, y + h * 0.55D, z,
                    4, 0.32D, 0.45D, 0.32D, 0.02D);
        } else if (path.contains("ghast") || path.contains("phantom") || path.contains("bat")
                || path.contains("allay") || path.contains("bee") || path.contains("dragon")) {
            level.sendParticles(ParticleTypes.CLOUD, x, y + h * 0.55D, z,
                    2, 0.28D, 0.28D, 0.28D, 0.005D);
        } else if (path.contains("spider")) {
            level.sendParticles(ParticleTypes.SPORE_BLOSSOM_AIR, x, y + h * 0.5D, z,
                    1, 0.30D, 0.30D, 0.30D, 0.0D);
        } else if (path.contains("warden")) {
            level.sendParticles(ParticleTypes.SCULK_SOUL, x, y + 0.75D, z,
                    2, 0.38D, 0.30D, 0.38D, 0.01D);
        } else if (isAquatic(path)) {
            level.sendParticles(ParticleTypes.BUBBLE, x, y + 0.4D, z,
                    2, 0.30D, 0.25D, 0.30D, 0.01D);
        } else if (path.contains("slime") || path.contains("frog") || path.contains("rabbit")) {
            level.sendParticles(ParticleTypes.HAPPY_VILLAGER, x, y + 0.25D, z,
                    1, 0.22D, 0.10D, 0.22D, 0.0D);
        } else if (path.contains("skeleton")) {
            level.sendParticles(ParticleTypes.ASH, x, y + h * 0.5D, z,
                    1, 0.22D, 0.35D, 0.22D, 0.0D);
        } else {
            level.sendParticles(ParticleTypes.END_ROD, x, y + h * 0.5D, z,
                    1, 0.22D, 0.35D, 0.22D, 0.0D);
        }
    }

    private static boolean isAquatic(String path) {
        return path.contains("axolotl") || path.contains("dolphin") || path.contains("guardian")
                || path.contains("fish") || path.contains("squid") || path.contains("turtle")
                || path.contains("drowned") || path.contains("pufferfish") || path.contains("frog");
    }

    private static boolean usesFlight(String path) {
        return path.contains("blaze") || path.contains("ghast") || path.contains("dragon")
                || path.contains("phantom") || path.contains("allay") || path.contains("bee")
                || path.contains("bat") || path.contains("parrot") || path.contains("vex");
    }

    private static String instructionFor(String entityId) {
        String path = pathOf(entityId);
        if (path.contains("zombie") || path.contains("husk") || path.contains("drowned"))
            return "GRAVE RUSH: Right-click with the Astral Wand to burst forward and vault over obstacles.";
        if (path.contains("blaze"))
            return "FLARE JET: You can fly. Right-click with the wand for a powerful forward-and-upward air burst. No Slow Falling is added.";
        if (path.contains("dragon"))
            return "WING SURGE: You can fly. Right-click with the wand for a long, powerful aerial dash.";
        if (path.contains("ghast"))
            return "CLOUD LIFT: You can fly. Right-click with the wand for a quick vertical lift.";
        if (path.contains("phantom"))
            return "PHANTOM DIVE: You can fly. Right-click with the wand to dive in the direction you are looking, then pull up to glide.";
        if (path.contains("enderman"))
            return "RIFT STEP: Right-click with the wand to teleport to a safe spot in the direction you look.";
        if (path.contains("spider"))
            return "SILK LAUNCH: You automatically climb walls. Right-click with the wand to launch toward the surface ahead.";
        if (path.contains("creeper"))
            return "BLAST JUMP: Right-click with the wand for a powerful jump burst. It never damages blocks or creatures.";
        if (path.contains("warden"))
            return "ECHO SURVEY: Right-click with the wand to scan nearby ores, chests, spawners and ancient blocks. Coordinates appear in chat.";
        if (path.contains("bee"))
            return "POLLINATE: Right-click with the wand to advance nearby crops by one growth stage. You can fly.";
        if (path.contains("allay"))
            return "ALLAY RETRIEVAL: Right-click with the wand to gather dropped items within 12 blocks directly into your inventory. You can fly.";
        if (path.contains("bat"))
            return "BAT ECHO: You can fly. Right-click with the wand to detect the nearest creature and get its direction and distance.";
        if (path.contains("fox"))
            return "FOX FORAGE: Right-click with the wand to harvest ripe sweet berries nearby directly into your inventory.";
        if (path.contains("wolf"))
            return "PACK CALL: Right-click with the wand to call your tamed wolves to follow you.";
        if (path.contains("cat") || path.contains("ocelot"))
            return "PREDATOR POUNCE: Right-click with the wand for a quick forward leap.";
        if (path.contains("pig"))
            return "SNUFFLE SENSE: Right-click with the wand to sniff out nearby gold and receive its coordinates.";
        if (path.contains("slime"))
            return "GELATIN BOUNCE: Right-click with the wand for a powerful elastic launch.";
        if (path.contains("frog"))
            return "TONGUE VAULT: Right-click with the wand for a long, high forward leap.";
        if (path.contains("rabbit"))
            return "LONG HOP: Right-click with the wand for a powerful horizontal jump.";
        if (path.contains("horse") || path.contains("donkey") || path.contains("mule"))
            return "GALLOP BURST: Right-click with the wand for a fast ground dash.";
        if (path.contains("turtle"))
            return "SHELL GUARD: Right-click with the wand for 3 seconds of protection.";
        if (path.contains("guardian") || path.contains("dolphin") || path.contains("squid")
                || path.contains("fish") || path.contains("axolotl"))
            return "TIDAL SURGE: In water, right-click with the wand to dash through the current and refill your air.";
        if (path.contains("skeleton"))
            return "BONE COMPASS: Right-click with the wand to sense the nearest creature and its direction.";
        if (path.contains("iron_golem"))
            return "COLOSSUS VAULT: Right-click with the wand for a heavy, high leap. Your landing fall is softened.";
        return "CREATURE SENSE: Right-click with the Astral Wand to locate the nearest nearby creature. Your true form remains active until you end it.";
    }

    private static String pathOf(String entityId) {
        int separator = entityId.indexOf(':');
        return (separator >= 0 ? entityId.substring(separator + 1) : entityId)
                .toLowerCase(Locale.ROOT);
    }

    private static String prettyName(String entityId) {
        String path = pathOf(entityId).replace('_', ' ');
        String[] parts = path.split(" ");
        StringBuilder result = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            if (!result.isEmpty()) {
                result.append(' ');
            }
            result.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return result.toString();
    }

    private static void grantFlight(ServerPlayer player) {
        if (player.isCreative() || player.isSpectator()) {
            return;
        }
        UUID playerId = player.getUUID();
        var abilities = player.getAbilities();
        if (!abilities.mayfly) {
            FLIGHT_STATES.putIfAbsent(playerId,
                    new FlightState(abilities.mayfly, abilities.flying));
            abilities.mayfly = true;
            player.onUpdateAbilities();
        }
    }

    private static void restoreFlight(ServerPlayer player) {
        FlightState previous = FLIGHT_STATES.remove(player.getUUID());
        if (previous == null || player.isCreative() || player.isSpectator()) {
            return;
        }
        var abilities = player.getAbilities();
        abilities.mayfly = previous.mayfly();
        abilities.flying = previous.flying();
        player.onUpdateAbilities();
    }


    // ---------------------------------------------------------------------
    // Lifecycle cleanup
    // ---------------------------------------------------------------------

    public static void onPlayerDisconnect(ServerPlayer player) {
        UUID playerId = player.getUUID();
        ScanSession scan = SCANS.remove(playerId);
        if (scan != null) {
            restoreScannedMob(scan);
        }
        deactivateForm(player, false);
        FLIGHT_STATES.remove(playerId);
        ACTION_COOLDOWNS.remove(playerId);
        SHELL_GUARD_END.remove(playerId);
        SHELL_GUARD_PREVIOUS.remove(playerId);
    }

    private static Method findCreeperSwellSetter() {
        try {
            Method method = Creeper.class.getDeclaredMethod("setSwellDir", int.class);
            method.setAccessible(true);
            return method;
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            return null;
        }
    }

    private static void cancelCreeperFuse(Mob mob) {
        if (!(mob instanceof Creeper creeper) || CREEPER_SET_SWELL_DIR == null) {
            return;
        }
        try {
            CREEPER_SET_SWELL_DIR.invoke(creeper, -1);
        } catch (ReflectiveOperationException ignored) {
            // setNoAi + invulnerability still prevent the creature from acting during the scan.
        }
    }

    private record ScanSession(Mob target, int elapsedTicks, boolean wasNoAi,
                               boolean wasNoGravity, boolean wasInvulnerable,
                               Vec3 previousVelocity, LivingEntity previousTarget) {
        private ScanSession withElapsed(int elapsed) {
            return new ScanSession(target, elapsed, wasNoAi, wasNoGravity,
                    wasInvulnerable, previousVelocity, previousTarget);
        }
    }

    private record FlightState(boolean mayfly, boolean flying) { }

    private record FormState(Mob displayMob,
                             Map<EquipmentSlot, ItemStack> hiddenEquipment,
                             boolean wasInvisible) { }
}
