package daggry.loader;

import daggry.api.Place;

import com.mojang.authlib.GameProfile;

import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.world.entity.ai.goal.GoalSelector;
import net.minecraft.world.item.BoatItem;
import net.minecraft.world.item.BottleItem;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.PlaceOnFluidBlockItem;
import net.minecraft.world.item.SpawnEggItem;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.AABB;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.Connection;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.server.players.NameAndId;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.tags.TagKey;
import net.minecraft.util.Prediction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.clock.WorldClocks;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntitySpawnRequest;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.portal.TeleportTransition;
import net.minecraft.world.phys.Vec3;

import java.util.EnumSet;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class Bits {
    private static final Field LAST_HURT = open(LivingEntity.class, "lastHurt");
    private static final Field BY_ID = open(MappedRegistry.class, "byId");
    private static final Field GOALS = open(Mob.class, "goalSelector");
    private static final Field TO_ID = open(MappedRegistry.class, "toId");

    private static Field open(Class<?> owner, String name) {
        try {
            Field field = owner.getDeclaredField(name);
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

    static HolderLookup<Block> blocks() {
        return BuiltInRegistries.BLOCK;
    }

    static boolean in(BlockState state, String tag) {
        Identifier key = key(tag);
        return key != null && state.is(TagKey.create(Registries.BLOCK, key));
    }

    static boolean settled(ServerLevel level, LevelChunk chunk) {
        return level.areEntitiesLoaded(chunk.getPos().pack());
    }

    static void unsaved(LevelChunk chunk) {
        chunk.markUnsaved();
    }

    static void keep(Entity entity) {
        entity.setPermanentlyInvulnerable(true);
    }

    static boolean frozen(ServerLevel level) {
        return !level.tickRateManager().runsNormally();
    }

    static boolean empty(ServerLevel level) {
        return false;
    }

    static int bottom(Level level) {
        return level.getMinY();
    }

    static Holder<SoundEvent> sound(String id) {
        return Holder.direct(find(BuiltInRegistries.SOUND_EVENT, "sound", id));
    }

    static SoundEvent noise(String id) {
        return SoundEvent.createVariableRangeEvent(key(id));
    }

    static float pitch(ModBlock block) {
        Block real = BuiltInRegistries.BLOCK.getOptional(key(block.id())).orElse(null);
        return real != null && real.defaultBlockState().getSounds().filter(set -> set == net.minecraft.world.level.block.sounds.BlockSoundSets.METAL).isPresent() ? 1.5F : 1;
    }

    static ParticleOptions particle(String id) {
        if (find(BuiltInRegistries.PARTICLE_TYPE, "particle", id) instanceof SimpleParticleType simple) return simple;
        throw new IllegalArgumentException("the particle " + id + " needs extra settings, pick another one");
    }

    static List<Row<?>> rows() {
        return List.of();
    }

    static boolean exists(String kind, String id) {
        var key = key(id);
        return key != null && (kind.equals("block") ? BuiltInRegistries.BLOCK.containsKey(key) : BuiltInRegistries.ITEM.containsKey(key));
    }

    static boolean op(ServerPlayer player) {
        return player.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }

    static boolean host(ServerPlayer player) {
        MinecraftServer server = Live.current();
        return server != null && server.isSingleplayerOwner(player.nameAndId());
    }

    static boolean own(CommandSourceStack from, ServerPlayer player) {
        boolean typed = from.withSource(player.commandSource()) == from && from.withSuppressedOutput() != from;
        return typed || from.withSource(from.getServer()) == from && net.minecraft.commands.Commands.hasPermission(CommandPermissionLevels.LEVEL_OWNERS).test(from);
    }

    static String id(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    @SuppressWarnings("unchecked")
    static <T> void number(Registry<T> all, T value, Holder.Reference<T> holder, int id) {
        try {
            ((List<Object>) BY_ID.get(all)).set(id, holder);
            ((Map<Object, Integer>) TO_ID.get(all)).put(value, id);
        } catch (IllegalAccessException error) {
            throw new IllegalStateException(error);
        }
    }

    static boolean refused(Connection connection, GameProfile profile) {
        MinecraftServer server = Live.current();
        return server != null && server.getPlayerList().canPlayerLogin(connection.getRemoteAddress(), new NameAndId(profile)) != null;
    }

    static String id(Item item) {
        return BuiltInRegistries.ITEM.getKey(item).toString();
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

    static void safe(LivingEntity entity, int ticks, float damage) {
        try {
            entity.damageCooldownTime = ticks;
            LAST_HURT.setFloat(entity, damage);
        } catch (IllegalAccessException error) {
            throw new IllegalStateException(error);
        }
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

    private static final Field ENTRIES = entries();

    private static Field entries() {
        for (Field field : ClientboundPlayerInfoUpdatePacket.class.getDeclaredFields()) {
            if (field.getType() != List.class) continue;
            field.setAccessible(true);
            return field;
        }
        throw new IllegalStateException("couldn't find the player list");
    }

    static Packet<?> listed(ServerPlayer player, boolean listed) {
        var packet = new ClientboundPlayerInfoUpdatePacket(EnumSet.of(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LISTED), List.of(player));
        if (listed) return packet;
        var e = packet.entries().get(0);
        try {
            ENTRIES.set(packet, List.of(new ClientboundPlayerInfoUpdatePacket.Entry(e.profileId(), e.profile(), false, e.latency(), e.gameMode(), e.displayName(), e.showHat(), e.listOrder(), e.chatSession())));
        } catch (IllegalAccessException error) {
            throw new IllegalStateException(error);
        }
        return packet;
    }

    static int latency(ServerPlayer player) {
        return player.connection.latency();
    }

    static boolean reaches(ServerPlayer player, AABB box) {
        return player.isWithinEntityInteractionRange(box, 3);
    }

    static double reach(ServerPlayer player) {
        return player.entityInteractionRange();
    }

    static GoalSelector goals(Mob mob) {
        try {
            return (GoalSelector) GOALS.get(mob);
        } catch (IllegalAccessException error) {
            throw new IllegalStateException(error);
        }
    }

    static void notFlying(ServerPlayer player) {
        player.connection.resetFlyingTicks();
    }

    static double blockReach(ServerPlayer player) {
        return player.blockInteractionRange();
    }

    static Item weapon(DamageSource from) {
        ItemStack stack = from.is(DamageTypes.THORNS) ? null : from.getWeaponItem();
        return stack == null ? null : stack.getItem();
    }

    static void wear(ItemStack stack, int uses, Player by, InteractionHand hand) {
        stack.hurtAndBreak(uses, by, hand);
    }

    static void consume(ItemStack stack, int count, Player by) {
        stack.consume(count, by);
    }

    static void cool(Player player, Item item, int ticks) {
        player.getCooldowns().addCooldown(new ItemStack(item), ticks);
    }

    static boolean cooling(Player player, Item item) {
        return player.getCooldowns().isOnCooldown(new ItemStack(item));
    }

    static ClipContext.Fluid aims(ItemStack stack) {
        Item item = stack.getItem();
        if (item instanceof BucketItem bucket) return bucket.getFluidContext();
        if (item instanceof BoatItem) return ClipContext.Fluid.ANY;
        return item instanceof BottleItem || item instanceof SpawnEggItem || item instanceof PlaceOnFluidBlockItem ? ClipContext.Fluid.SOURCE_ONLY : null;
    }
}
