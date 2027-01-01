package daggry.loader;

import daggry.api.Mob;

import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;

final class Beast extends Being implements Mob {
    Beast(LoadedMod mod, Entity real) {
        super(mod, real);
    }

    @Override
    public String id() {
        return Bits.type(real);
    }

    @Override
    public void name(String name) {
        real.setCustomName(name == null || name.isEmpty() ? null : Component.literal(name));
    }

    @Override
    public void remove() {
        real.discard();
    }
}
