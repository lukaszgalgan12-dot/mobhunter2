package com.example.mobhunter;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import java.util.HashMap;
import java.util.Map;
import java.util.stream.Collectors;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.phys.Vec3;

public class MobHunter implements ClientModInitializer {
    private static final double SEARCH_RANGE = 64.0;
    private static final double PICKUP_RANGE = 12.0;
    private static final double ATTACK_RANGE = 3.0;
    private static final float MIN_HEALTH = 8.0f; // stop at 4 hearts

    private boolean enabled;
    private boolean moving;
    private int ticks;
    private Map<String, Integer> lastItems = null;
    private final Map<String, Integer> collected = new HashMap<>();

    @Override
    public void onInitializeClient() {
        KeyMapping toggle = KeyMappingHelper.registerKeyMapping(
            new KeyMapping("key.mobhunter.toggle", InputConstants.K, KeyMapping.Category.MISC));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (toggle.consumeClick()) {
                if (mc.player == null) continue;
                enabled = !enabled;
                if (enabled) {
                    collected.clear();
                    lastItems = null;
                    say(mc.player, "Mob Hunter ON");
                } else {
                    mc.player.sendSystemMessage(Component.literal("Mob Hunter OFF. " + summary()));
                }
            }
            tick(mc);
        });
    }

    private void tick(Minecraft mc) {
        LocalPlayer player = mc.player;
        if (!enabled || player == null || mc.level == null) {
            stop(mc);
            return;
        }
        // Singleplayer only: this would be cheating on a public server.
        if (!mc.hasSingleplayerServer()) {
            enabled = false;
            stop(mc);
            say(player, "Mob Hunter only works in singleplayer");
            return;
        }
        count(player);
        boolean show = ++ticks % 20 == 0;
        // Pause rather than quit, and resume once healed or respawned
        if (!player.isAlive() || player.getHealth() <= MIN_HEALTH) {
            stop(mc);
            if (show) say(player, "Paused (low health). " + summary());
            return;
        }
        if (show) say(player, summary());

        LivingEntity target = null;
        double best = SEARCH_RANGE;
        for (Entity e : mc.level.entitiesForRendering()) {
            if (!(e instanceof LivingEntity living) || !(e instanceof Enemy) || !living.isAlive()) continue;
            String id = e.getType().getDescriptionId();
            // Skip creepers (explode) and endermen (neutral until provoked)
            if (id.endsWith(".creeper") || id.endsWith(".enderman")) continue;
            double d = player.distanceTo(e);
            if (d < best && player.hasLineOfSight(e)) {
                best = d;
                target = living;
            }
        }
        Entity goal = target;
        // Between fights, walk over nearby drops
        if (target == null || best > ATTACK_RANGE) {
            double near = Math.min(best, PICKUP_RANGE);
            for (Entity e : mc.level.entitiesForRendering()) {
                if (e instanceof ItemEntity && player.distanceTo(e) < near && player.hasLineOfSight(e)) {
                    near = player.distanceTo(e);
                    goal = e;
                }
            }
        }
        if (goal == null) {
            stop(mc);
            return;
        }

        Vec3 diff = goal.getBoundingBox().getCenter().subtract(player.getEyePosition());
        double flat = Math.sqrt(diff.x * diff.x + diff.z * diff.z);
        player.setYRot((float) Math.toDegrees(Math.atan2(diff.z, diff.x)) - 90.0f);
        player.setXRot((float) -Math.toDegrees(Math.atan2(diff.y, flat)));

        if (goal != target || best > ATTACK_RANGE) {
            moving = true;
            mc.options.keyUp.setDown(true);
            mc.options.keyJump.setDown(player.horizontalCollision || player.isInWater());
        } else {
            stop(mc);
            if (player.getAttackStrengthScale(0.0f) >= 1.0f) {
                mc.gameMode.attack(player, target);
                player.swing(InteractionHand.MAIN_HAND);
            }
        }
    }

    private void count(LocalPlayer player) {
        // Don't count while items are being moved around in a menu
        if (player.containerMenu != player.inventoryMenu || !player.containerMenu.getCarried().isEmpty()) {
            lastItems = null;
            return;
        }
        Map<String, Integer> now = new HashMap<>();
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (!stack.isEmpty()) now.merge(stack.getHoverName().getString(), stack.getCount(), Integer::sum);
        }
        if (lastItems != null) {
            now.forEach((name, n) -> {
                int gained = n - lastItems.getOrDefault(name, 0);
                if (gained > 0) collected.merge(name, gained, Integer::sum);
            });
        }
        lastItems = now;
    }

    private String summary() {
        String items = collected.entrySet().stream()
            .map(e -> e.getKey() + " x" + e.getValue())
            .collect(Collectors.joining(", "));
        return items.isEmpty() ? "No items yet" : items;
    }

    private void stop(Minecraft mc) {
        if (!moving) return;
        mc.options.keyUp.setDown(false);
        mc.options.keyJump.setDown(false);
        moving = false;
    }

    private static void say(LocalPlayer player, String text) {
        player.sendOverlayMessage(Component.literal(text));
    }
}
