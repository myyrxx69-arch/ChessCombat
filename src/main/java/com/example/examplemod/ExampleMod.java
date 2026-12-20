package com.example.examplemod;

import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.LivingIncomingDamageEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Vector3f;

import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

@Mod("examplemod")
public class ChessCombatMod {

    private static final TagKey<EntityType<?>> BOSSES =
            TagKey.create(Registries.ENTITY_TYPE, ResourceLocation.fromNamespaceAndPath("c", "bosses"));

    private final Map<UUID, Float> savedCharge = new WeakHashMap<>();
    private final Map<UUID, Boolean> missedLastSwing = new WeakHashMap<>();
    private final Map<UUID, Integer> hitStreak = new WeakHashMap<>();

    public ChessCombatMod() {
        MinecraftForge.EVENT_BUS.register(this);
    }

    @SubscribeEvent
    public void onMissAir(PlayerInteractEvent.LeftClickEmpty event) {
        UUID id = event.getEntity().getUUID();
        missedLastSwing.put(id, true);
        hitStreak.put(id, 0);
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onPreAttack(AttackEntityEvent event) {
        Player player = event.getEntity();
        if (!player.level().isClientSide) {
            savedCharge.put(player.getUUID(), player.getAttackStrengthScale(0.5F));
        }
    }

    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onDamage(LivingIncomingDamageEvent event) {
        if (!(event.getSource().getEntity() instanceof ServerPlayer player)) return;
        if (!event.getSource().isDirect()) return;

        LivingEntity target = event.getEntity();
        UUID id = player.getUUID();

        float charge = savedCharge.getOrDefault(id, player.getAttackStrengthScale(0.5F));
        savedCharge.remove(id);

        boolean missedPrev = missedLastSwing.getOrDefault(id, false);
        int streak = hitStreak.getOrDefault(id, 0);
        float accuracy = getAimAccuracy(player, target);
        boolean isCrit = player.fallDistance > 0.0F && !player.onGround() && !player.onClimbable() && !player.isInWater();

        Grade grade;
        if (missedPrev || charge < 0.25F) {
            grade = Grade.BLUNDER;
        } else if (charge < 0.50F || accuracy < 0.30F) {
            grade = Grade.MISTAKE;
        } else if (charge < 0.85F || accuracy < 0.55F) {
            grade = Grade.INACCURACY;
        } else if (target.getHealth() >= target.getMaxHealth()) {
            grade = Grade.BOOK;
        } else if (isCrit && charge >= 0.95F && accuracy >= 0.90F && streak >= 2) {
            grade = Grade.BRILLIANT;
        } else if (isCrit && charge >= 0.90F && accuracy >= 0.75F) {
            grade = Grade.GREAT;
        } else if (charge >= 0.95F && accuracy >= 0.88F) {
            grade = Grade.BEST;
        } else if (charge >= 0.90F && accuracy >= 0.70F) {
            grade = Grade.EXCELLENT;
        } else {
            grade = Grade.GOOD;
        }

        if (grade == Grade.BLUNDER) {
            missedLastSwing.put(id, false);
            hitStreak.put(id, 0);
            event.setAmount(0.0F);
            event.setCanceled(true);
        } else {
            if (grade == Grade.MISTAKE || grade == Grade.INACCURACY) {
                hitStreak.put(id, 0);
            } else {
                hitStreak.put(id, streak + 1);
            }

            if (grade == Grade.BRILLIANT) {
                event.setAmount(target.getType().is(BOSSES) ? target.getMaxHealth() * 0.40F : 9999.0F);
            } else {
                event.setAmount(grade.damage);
            }
        }

        ServerLevel level = player.serverLevel();
        level.playSound(null, target.getX(), target.getY(), target.getZ(), grade.sound, SoundSource.PLAYERS, 1.0F, grade.pitch);
        player.displayClientMessage(Component.literal(grade.label), true);

        DustParticleOptions dust = new DustParticleOptions(new Vector3f(grade.r, grade.g, grade.b), 1.8F);
        level.sendParticles(dust, target.getX(), target.getY() + target.getBbHeight() + 0.4D, target.getZ(), 18, 0.25D, 0.25D, 0.25D, 0.05D);
    }

    private float getAimAccuracy(Player player, LivingEntity target) {
        Vec3 eyes = player.getEyePosition();
        Vec3 look = player.getLookAngle().normalize();
        AABB box = target.getBoundingBox();
        Vec3 center = box.getCenter();
        Vec3 toCenter = center.subtract(eyes);

        double proj = Math.max(0.0D, toCenter.dot(look));
        double offset = center.distanceTo(eyes.add(look.scale(proj)));
        double halfW = (box.getXsize() + box.getZsize()) * 0.25D;
        double halfH = box.getYsize() * 0.5D;
        double radius = Math.max(0.25D, Math.sqrt(halfW * halfW + halfH * halfH));

        return (float) Mth.clamp(1.0D - (offset / radius), 0.0D, 1.0D);
    }

    private enum Grade {
        BLUNDER("§c§l[ ?? Зевок — 0 урона ]", 0.0F, SoundEvents.NOTE_BLOCK_BASS.get(), 0.5F, 0.79F, 0.20F, 0.19F),
        MISTAKE("§6§l[ ? Ошибка — 1 урон ]", 1.0F, SoundEvents.NOTE_BLOCK_BASS.get(), 0.75F, 0.90F, 0.56F, 0.16F),
        INACCURACY("§e§l[ ?! Неточность — 2.5 урона ]", 2.5F, SoundEvents.VILLAGER_NO, 1.1F, 0.94F, 0.76F, 0.36F),
        BOOK("§7§l[ 📖 Книжный ход — 5 урона ]", 5.0F, SoundEvents.WOODEN_BUTTON_CLICK_ON, 1.2F, 0.66F, 0.53F, 0.40F),
        GOOD("§a[ ✓ Хороший ход — 6 урона ]", 6.0F, SoundEvents.WOODEN_BUTTON_CLICK_ON, 1.5F, 0.58F, 0.73F, 0.29F),
        EXCELLENT("§a§l[ 👍 Превосходный ход — 8 урона ]", 8.0F, SoundEvents.EXPERIENCE_ORB_PICKUP, 1.05F, 0.59F, 0.74F, 0.29F),
        BEST("§2§l[ ★ Лучший ход — 11 урона ]", 11.0F, SoundEvents.EXPERIENCE_ORB_PICKUP, 1.3F, 0.51F, 0.71F, 0.30F),
        GREAT("§9§l[ ! Отличный ход — 18 урона ]", 18.0F, SoundEvents.PLAYER_ATTACK_CRIT, 1.15F, 0.36F, 0.55F, 0.69F),
        BRILLIANT("§b§l[ !! БРИЛЛИАНТОВЫЙ ХОД — ВАНШОТ ]", 9999.0F, SoundEvents.UI_TOAST_CHALLENGE_COMPLETE, 1.35F, 0.11F, 0.68F, 0.65F);

        final String label;
        final float damage;
        final SoundEvent sound;
        final float pitch;
        final float r, g, b;

        Grade(String label, float damage, SoundEvent sound, float pitch, float r, float g, float b) {
            this.label = label;
            this.damage = damage;
            this.sound = sound;
            this.pitch = pitch;
            this.r = r;
            this.g = g;
            this.b = b;
        }
    }
}
