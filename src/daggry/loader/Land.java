package daggry.loader;

import daggry.api.Look;
import daggry.api.Mob;
import daggry.api.Place;
import daggry.api.PlacedBlock;
import daggry.api.Player;
import daggry.api.World;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PitcherCropBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

record Land(LoadedMod mod, ServerLevel real) implements World {
    private static final int ALONE = 1 | 2 | 32, QUIET = 2 | 16 | 32, GROWN = 3;

    private BlockPos spot(Place place) {
        if (real.getServer() != Live.current()) throw new IllegalStateException("that world is closed, get a new one with game.world(\"" + name() + "\")");
        return Live.spot(place);
    }

    @Override
    public String name() {
        return Bits.name(real);
    }

    @Override
    public PlacedBlock block(Place place) {
        return Spot.at(mod, real, spot(place));
    }

    @Override
    public Look look(Place from, double distance) {
        spot(from);
        return Sight.look(mod, real, null, new Vec3(from.x(), from.y(), from.z()), Vec3.directionFromRotation(from.pitch(), from.yaw()), distance);
    }

    @Override
    public void set(Place place, String block) {
        BlockPos at = spot(place);
        BlockState wanted = block.contains("[") ? Spot.read(block).blockState() : Bits.block(block).defaultBlockState(), there = real.getBlockState(at), air = Blocks.AIR.defaultBlockState();
        boolean lower = wanted.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF) && !Body.upper(wanted), tall = lower && !(wanted.getBlock() instanceof PitcherCropBlock && wanted.getValue(BlockStateProperties.AGE_4) < GROWN);
        if (!Body.upper(wanted) && Body.upper(there) && real.getBlockState(at.below()).getBlock() == there.getBlock()) {
            if (lower) at = at.below();
            else real.setBlock(at.below(), real.getFluidState(at.below()).createLegacyBlock(), ALONE);
        }
        if (tall || lower && Body.upper(real.getBlockState(at.above()))) real.setBlock(at.above(), air, QUIET);
        BlockState fits = Block.updateFromNeighbourShapes(wanted, real, at);
        real.setBlockAndUpdate(at, fits.isAir() ? wanted : fits);
        if (!tall) return;
        real.setBlockAndUpdate(at.above(), wanted.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER));
        if (real.getBlockState(at).getBlock() != wanted.getBlock()) real.setBlockAndUpdate(at.above(), real.getFluidState(at.above()).createLegacyBlock());
    }

    @Override
    public void mine(Place place) {
        real.destroyBlock(spot(place), true);
    }

    @Override
    public Mob spawn(String mob, Place place) {
        spot(place);
        Entity made = Bits.spawn(mob, real, place);
        if (made == null) throw new IllegalArgumentException("no mob called " + mob);
        return new Beast(mod, made);
    }

    @Override
    public void drop(Place place, String item, int count) {
        spot(place);
        Items.each(item, count, stack -> real.addFreshEntity(new ItemEntity(real, place.x(), place.y(), place.z(), stack)));
    }

    @Override
    public void explode(Place place, double power, boolean breakBlocks) {
        spot(place);
        if (!(power >= 0) || power > 100) throw new IllegalArgumentException("explosion power has to be 0 to 100, not " + power);
        real.explode(null, place.x(), place.y(), place.z(), (float) power, breakBlocks ? Level.ExplosionInteraction.TNT : Level.ExplosionInteraction.NONE);
    }

    @Override
    public void sound(Place place, String sound, double volume, double pitch) {
        spot(place);
        Noises.placed(mod, sound);
        real.playSound(null, place.x(), place.y(), place.z(), Noises.of(mod, sound).value(), SoundSource.BLOCKS, Noises.volume(volume), Noises.pitch(pitch));
    }

    @Override
    public void particles(Place place, String particle, int count) {
        spot(place);
        real.sendParticles(Bits.particle(particle), place.x(), place.y(), place.z(), count, 0.3, 0.3, 0.3, 0.02);
    }

    @Override
    public List<Player> players() {
        List<Player> all = new ArrayList<>();
        for (var player : real.players()) if (Events.here(player)) all.add(new Person(mod, player));
        return all;
    }

    @Override
    public List<Mob> mobs() {
        List<Mob> all = new ArrayList<>();
        for (Entity entity : real.getAllEntities())
            if (entity instanceof LivingEntity && !(entity instanceof net.minecraft.world.entity.player.Player)) all.add(new Beast(mod, entity));
        return all;
    }

    @Override
    public List<Mob> mobs(Place near, double distance) {
        spot(near);
        List<Mob> all = mobs();
        all.removeIf(mob -> ((Beast) mob).real().distanceToSqr(near.x(), near.y(), near.z()) > distance * distance);
        return all;
    }

    @Override
    public int time() {
        return (int) Math.floorMod(Bits.time(real), 24000L);
    }

    @Override
    public void time(int time) {
        if (time < 0) throw new IllegalArgumentException("time can't be " + time);
        Bits.time(real, time);
    }

    @Override
    public boolean raining() {
        return Bits.raining(real);
    }

    @Override
    public void rain(boolean rain) {
        Bits.rain(real, rain);
    }
}
