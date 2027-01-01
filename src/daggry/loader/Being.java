package daggry.loader;

import daggry.api.Living;
import daggry.api.Look;
import daggry.api.Place;
import daggry.api.Player;
import daggry.api.World;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

abstract class Being implements Living {
    private static final int LONGEST = 100_000_000;
    final LoadedMod mod;
    private Entity real;

    Being(LoadedMod mod, Entity real) {
        this.mod = mod;
        this.real = real;
    }

    Entity real() {
        return real;
    }

    boolean gone() {
        return real.isRemoved();
    }

    @Override
    public String name() {
        return real().getName().getString();
    }

    @Override
    public World world() {
        return new Land(mod, (ServerLevel) real().level());
    }

    static Place place(Entity of) {
        return new Place(Bits.name(of.level()), of.getX(), of.getY(), of.getZ(), of.getYRot(), of.getXRot());
    }

    @Override
    public Place place() {
        return place(real());
    }

    static Being of(LoadedMod mod, Entity entity) {
        return entity instanceof ServerPlayer player ? new Person(mod, player) : new Beast(mod, entity);
    }

    @Override
    public Place eyes() {
        return new Place(Bits.name(real().level()), real().getX(), real().getEyeY(), real().getZ(), real().getYRot(), real().getXRot());
    }

    @Override
    public Look look(double distance) {
        return Sight.look(mod, (ServerLevel) real().level(), real(), real().getEyePosition(), real().getLookAngle(), distance);
    }

    @Override
    public boolean move(double x, double y, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) throw new IllegalArgumentException("can't move by " + x + " " + y + " " + z);
        return !gone() && Moves.move(real(), new Vec3(x, y, z));
    }

    @Override
    public double speed() {
        return Moves.velocity(real()).length() * 20;
    }

    @Override
    public boolean grounded() {
        return Moves.grounded(real());
    }

    @Override
    public boolean fits(Place place) {
        return Moves.fits(real(), place);
    }

    @Override
    public Place predict(double seconds) {
        return Moves.predict(real(), seconds);
    }

    @Override
    public List<Player> seenBy() {
        List<Player> all = new ArrayList<>();
        if (!gone()) for (ServerPlayer player : Track.watching(real())) all.add(new Person(mod, player));
        return all;
    }

    private void hide(Consumer<Track.Hide> change) {
        if (!gone()) Track.hide(mod, real(), change);
    }

    private static UUID id(Player player) {
        return ((Being) player).real().getUUID();
    }

    @Override
    public void hide() {
        hide(hide -> {
            hide.all = true;
            hide.from.clear();
            hide.to.clear();
        });
    }

    @Override
    public void show() {
        hide(hide -> {
            hide.all = false;
            hide.from.clear();
            hide.to.clear();
        });
    }

    @Override
    public boolean hidden() {
        Track.Hide hide = mod.hides.get(real().getUUID());
        return hide != null && hide.all;
    }

    @Override
    public void hideFrom(Player player) {
        hide(hide -> {
            hide.to.remove(id(player));
            hide.from.add(id(player));
        });
    }

    @Override
    public void showTo(Player player) {
        hide(hide -> {
            hide.from.remove(id(player));
            if (hide.all) hide.to.add(id(player));
        });
    }

    @Override
    public void teleport(Place to) {
        ServerLevel world = Live.level(to.world());
        Live.spot(to);
        if (gone()) return;
        Moves.forget(real());
        Entity moved = Bits.teleport(real(), world, to.x(), to.y(), to.z(), Mth.wrapDegrees(to.yaw()), Mth.wrapDegrees(to.pitch()));
        if (moved == null) return;
        real = moved;
        Events.settle(moved);
        moved.resetFallDistance();
    }

    @Override
    public void push(double x, double y, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) throw new IllegalArgumentException("can't push by " + x + " " + y + " " + z);
        if (gone()) return;
        real().push(x, y, z);
        Bits.moved(real());
    }

    @Override
    public double health() {
        return real() instanceof LivingEntity living ? living.getHealth() : 0;
    }

    @Override
    public void health(double health) {
        if (!(health >= 0)) throw new IllegalArgumentException("health can't be " + health);
        if (gone()) return;
        if ((float) health == 0) kill();
        else if (real() instanceof LivingEntity living) living.setHealth((float) health);
    }

    @Override
    public double maxHealth() {
        return real() instanceof LivingEntity living ? living.getMaxHealth() : 0;
    }

    @Override
    public void heal(double health) {
        if (!(health >= 0)) throw new IllegalArgumentException("can't heal by " + health);
        if (gone()) return;
        if (real() instanceof LivingEntity living) living.heal((float) health);
    }

    @Override
    public void hurt(double damage) {
        hurt(damage, real().damageSources().generic());
    }

    @Override
    public void hurt(double damage, Player by) {
        Events.byCode(() -> hurt(damage, real().damageSources().playerAttack((net.minecraft.world.entity.player.Player) ((Being) by).real())));
    }

    private void hurt(double damage, DamageSource from) {
        if (!(damage >= 0)) throw new IllegalArgumentException("damage can't be " + damage);
        if (gone()) return;
        Bits.hurt(real(), from, (float) damage);
    }

    @Override
    public void kill() {
        if (gone()) return;
        Bits.kill(real());
    }

    @Override
    public void burn(int seconds) {
        if (gone()) return;
        if (seconds > 0) Bits.burn(real(), Math.min(seconds, LONGEST));
        else real().clearFire();
    }

    @Override
    public void effect(String effect, int seconds, int level) {
        if (level < 1 || level > 256) throw new IllegalArgumentException("effect level has to be 1 to 256, not " + level);
        if (seconds < 0) throw new IllegalArgumentException("an effect can't last " + seconds + " seconds");
        if (gone()) return;
        if (!Bits.effect(real(), effect, Math.min(seconds, LONGEST) * 20, level - 1)) throw new IllegalArgumentException("no effect called " + effect);
    }

    @Override
    public void clearEffects() {
        if (gone()) return;
        if (real() instanceof LivingEntity living) living.removeAllEffects();
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof Being being && being.real().getUUID().equals(real().getUUID());
    }

    @Override
    public int hashCode() {
        return real().getUUID().hashCode();
    }

    @Override
    public String toString() {
        return name();
    }
}
