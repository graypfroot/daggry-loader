package daggry.loader;

import daggry.api.Living;
import daggry.api.Place;
import daggry.api.Player;
import daggry.api.World;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

abstract class Being implements Living {
    private static final int LONGEST = 100_000_000;
    final LoadedMod mod;
    Entity real;

    Being(LoadedMod mod, Entity real) {
        this.mod = mod;
        this.real = real;
    }

    @Override
    public String name() {
        return real.getName().getString();
    }

    @Override
    public World world() {
        return new Land(mod, (ServerLevel) real.level());
    }

    @Override
    public Place place() {
        return new Place(Bits.name(real.level()), real.getX(), real.getY(), real.getZ(), real.getYRot(), real.getXRot());
    }

    @Override
    public void teleport(Place to) {
        ServerLevel world = Live.level(to.world());
        Live.spot(to);
        if (real.isRemoved()) return;
        Entity moved = Bits.teleport(real, world, to.x(), to.y(), to.z(), Mth.wrapDegrees(to.yaw()), Mth.wrapDegrees(to.pitch()));
        if (moved == null) return;
        real = moved;
        real.resetFallDistance();
    }

    @Override
    public void push(double x, double y, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) throw new IllegalArgumentException("can't push by " + x + " " + y + " " + z);
        real.push(x, y, z);
        Bits.moved(real);
    }

    @Override
    public double health() {
        return real instanceof LivingEntity living ? living.getHealth() : 0;
    }

    @Override
    public void health(double health) {
        if (!(health >= 0)) throw new IllegalArgumentException("health can't be " + health);
        if ((float) health == 0) kill();
        else if (real instanceof LivingEntity living) living.setHealth((float) health);
    }

    @Override
    public double maxHealth() {
        return real instanceof LivingEntity living ? living.getMaxHealth() : 0;
    }

    @Override
    public void heal(double health) {
        if (!(health >= 0)) throw new IllegalArgumentException("can't heal by " + health);
        if (real instanceof LivingEntity living) living.heal((float) health);
    }

    @Override
    public void hurt(double damage) {
        hurt(damage, real.damageSources().generic());
    }

    @Override
    public void hurt(double damage, Player by) {
        hurt(damage, real.damageSources().playerAttack((net.minecraft.world.entity.player.Player) ((Being) by).real));
    }

    private void hurt(double damage, DamageSource from) {
        if (!(damage >= 0)) throw new IllegalArgumentException("damage can't be " + damage);
        Bits.hurt(real, from, (float) damage);
    }

    @Override
    public void kill() {
        Bits.kill(real);
    }

    @Override
    public void burn(int seconds) {
        if (seconds > 0) Bits.burn(real, Math.min(seconds, LONGEST));
        else real.clearFire();
    }

    @Override
    public void effect(String effect, int seconds, int level) {
        if (level < 1 || level > 256) throw new IllegalArgumentException("effect level has to be 1 to 256, not " + level);
        if (seconds < 0) throw new IllegalArgumentException("an effect can't last " + seconds + " seconds");
        if (!Bits.effect(real, effect, Math.min(seconds, LONGEST) * 20, level - 1)) throw new IllegalArgumentException("no effect called " + effect);
    }

    @Override
    public void clearEffects() {
        if (real instanceof LivingEntity living) living.removeAllEffects();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Being being && being.real.getUUID().equals(real.getUUID());
    }

    @Override
    public int hashCode() {
        return real.getUUID().hashCode();
    }

    @Override
    public String toString() {
        return name();
    }
}
