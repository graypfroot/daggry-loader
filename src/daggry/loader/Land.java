package daggry.loader;

import daggry.api.Block;
import daggry.api.Look;
import daggry.api.Mob;
import daggry.api.Place;
import daggry.api.Player;
import daggry.api.World;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

record Land(LoadedMod mod, ServerLevel real) implements World {
    @Override
    public String name() {
        return Bits.name(real);
    }

    @Override
    public Block block(Place place) {
        String id = Bits.id(real.getBlockState(Live.spot(place)).getBlock());
        return () -> id.equals("minecraft:cave_air") ? "minecraft:air" : id;
    }

    @Override
    public Look look(Place from, double distance) {
        Live.spot(from);
        return Sight.look(mod, real, null, new Vec3(from.x(), from.y(), from.z()), Vec3.directionFromRotation(from.pitch(), from.yaw()), distance);
    }

    @Override
    public void set(Place place, String block) {
        real.setBlockAndUpdate(Live.spot(place), Bits.block(block).defaultBlockState());
    }

    @Override
    public void mine(Place place) {
        real.destroyBlock(Live.spot(place), true);
    }

    @Override
    public Mob spawn(String mob, Place place) {
        Live.spot(place);
        Entity made = Bits.spawn(mob, real, place);
        if (made == null) throw new IllegalArgumentException("no mob called " + mob);
        return new Beast(mod, made);
    }

    @Override
    public void drop(Place place, String item, int count) {
        Live.spot(place);
        Items.each(item, count, stack -> real.addFreshEntity(new ItemEntity(real, place.x(), place.y(), place.z(), stack)));
    }

    @Override
    public void explode(Place place, double power, boolean breakBlocks) {
        Live.spot(place);
        if (!(power >= 0) || power > 100) throw new IllegalArgumentException("explosion power has to be 0 to 100, not " + power);
        real.explode(null, place.x(), place.y(), place.z(), (float) power, breakBlocks ? Level.ExplosionInteraction.TNT : Level.ExplosionInteraction.NONE);
    }

    @Override
    public void sound(Place place, String sound) {
        Live.spot(place);
        real.playSound(null, place.x(), place.y(), place.z(), Bits.sound(sound).value(), SoundSource.BLOCKS, 1, 1);
    }

    @Override
    public void particles(Place place, String particle, int count) {
        Live.spot(place);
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
        Live.spot(near);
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
