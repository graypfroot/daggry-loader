package daggry.loader;

import daggry.api.Place;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.util.Prediction;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntitySpawnRequest;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Field;
import java.util.Set;

final class Bits {
    private static final Field LAST_HURT = lastHurt();

    private static Field lastHurt() {
        try {
            Field field = LivingEntity.class.getDeclaredField("lastHurt");
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException error) {
            throw new IllegalStateException(error);
        }
    }

    static Identifier key(String id) {
        return Identifier.tryParse(ModRecipe.full(id));
    }

    private static <T> T find(Registry<T> all, String kind, String id) {
        Identifier key = key(id);
        T found = key == null ? null : all.getOptional(key).orElse(null);
        if (found == null) throw new IllegalArgumentException("no " + kind + " called " + id);
        return found;
    }

    static Item item(String id) {
        return find(BuiltInRegistries.ITEM, "item", id);
    }

    static Block block(String id) {
        return find(BuiltInRegistries.BLOCK, "block", id);
    }

    static Holder<SoundEvent> sound(String id) {
        return Holder.direct(find(BuiltInRegistries.SOUND_EVENT, "sound", id));
    }

    static ParticleOptions particle(String id) {
        if (find(BuiltInRegistries.PARTICLE_TYPE, "particle", id) instanceof SimpleParticleType simple) return simple;
        throw new IllegalArgumentException("the particle " + id + " needs extra settings, pick another one");
    }

    static String id(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    static String id(Block block) {
        return BuiltInRegistries.BLOCK.getKey(block).toString();
    }

    static String type(Entity entity) {
        return EntityType.getKey(entity.getType()).toString();
    }

    static String name(Level level) {
        return level.dimension().identifier().toString();
    }

    static ServerLevel level(MinecraftServer server, String world) {
        Identifier key = key(world);
        return key == null ? null : server.getLevel(ResourceKey.create(Registries.DIMENSION, key));
    }

    static Entity spawn(String id, ServerLevel level, Place place) {
        Identifier key = key(id);
        EntityType<?> type = key == null ? null : BuiltInRegistries.ENTITY_TYPE.getOptional(key).orElse(null);
        Entity made = type == null ? null : type.create(level, new EntitySpawnRequest(EntitySpawnReason.COMMAND, true));
        if (made == null) return null;
        made.snapTo(place.x(), place.y(), place.z(), place.yaw(), place.pitch());
        if (made instanceof Mob mob) {
            mob.yHeadRot = mob.getYRot();
            mob.yBodyRot = mob.getYRot();
            mob.finalizeSpawn(level, level.getCurrentDifficultyAt(mob.blockPosition()), EntitySpawnReason.COMMAND, null);
        }
        level.addFreshEntityWithPassengers(made);
        return made;
    }

    static Entity teleport(Entity entity, ServerLevel to, double x, double y, double z, float yaw, float pitch) {
        if (entity.level() != to && !(entity instanceof ServerPlayer)) return entity.teleport(new TeleportTransition(to, new Vec3(x, y, z), Vec3.ZERO, yaw, pitch, TeleportTransition.DO_NOTHING));
        entity.teleportTo(to, x, y, z, Set.of(), yaw, pitch, true);
        return entity;
    }

    static void moved(Entity entity) {
        entity.syncVelocity = true;
    }

    static int safe(Entity entity) {
        return entity instanceof LivingEntity living ? living.damageCooldownTime : 0;
    }

    static float lastHurt(LivingEntity entity) {
        try {
            return LAST_HURT.getFloat(entity);
        } catch (IllegalAccessException error) {
            throw new IllegalStateException(error);
        }
    }

    static boolean immune(LivingEntity entity, DamageSource from) {
        return entity.isInvulnerableTo((ServerLevel) entity.level(), from);
    }

    static void hurt(Entity entity, DamageSource from, float damage) {
        if (entity instanceof LivingEntity living) living.damageCooldownTime = 0;
        entity.hurtServer((ServerLevel) entity.level(), from, damage);
    }

    static void kill(Entity entity) {
        entity.kill((ServerLevel) entity.level());
    }

    static void burn(Entity entity, int seconds) {
        entity.igniteForSeconds(seconds);
    }

    static boolean effect(Entity entity, String id, int ticks, int level) {
        Identifier key = key(id);
        MobEffect effect = key == null ? null : BuiltInRegistries.MOB_EFFECT.getOptional(key).orElse(null);
        if (effect == null) return false;
        if (entity instanceof LivingEntity living) living.addEffect(new MobEffectInstance(BuiltInRegistries.MOB_EFFECT.wrapAsHolder(effect), ticks, level));
        return true;
    }

    static long time(ServerLevel level) {
        return level.getOverworldClockTime();
    }

    static void time(ServerLevel level, long time) {
        level.clockManager().setTotalTicks(level.registryAccess().lookupOrThrow(Registries.WORLD_CLOCK).getOrThrow(WorldClocks.OVERWORLD), time);
    }

    static boolean raining(ServerLevel level) {
        return level.getWeatherData().isRaining();
    }

    static void rain(ServerLevel level, boolean rain) {
        level.getServer().setWeatherParameters(rain ? 0 : 12000, rain ? 12000 : 0, rain, false);
    }

    static void drop(ServerPlayer player, ItemStack stack) {
        player.drop(stack, false, Prediction.SERVER_ONLY);
    }
}
