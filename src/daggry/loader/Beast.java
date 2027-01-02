package daggry.loader;

import daggry.api.Mob;
import daggry.api.Place;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;

final class Beast extends Being implements Mob {
    Beast(LoadedMod mod, Entity real) {
        super(mod, real);
    }

    @Override
    public String id() {
        return Bits.type(real());
    }

    @Override
    public boolean is(String id) {
        return id.startsWith("#") ? Groups.in(BuiltInRegistries.ENTITY_TYPE, real().getType(), id, "mobs") : Mob.super.is(id);
    }

    @Override
    public void name(String name) {
        real().setCustomName(name == null || name.isEmpty() ? null : Component.literal(name));
    }

    @Override
    public boolean walkTo(Place place, double speed) {
        return !gone() && real() instanceof net.minecraft.world.entity.Mob walker && Walk.start(walker, place, speed);
    }

    @Override
    public void remove() {
        real().discard();
    }
}
