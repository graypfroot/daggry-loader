package daggry.loader;

import net.minecraft.network.protocol.game.ClientboundContainerSetSlotPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

abstract class Clicks extends AbstractContainerMenu {
    static class Hole extends Slot {
        Hole(Container in, int at) {
            super(in, at, 0, 0, Section.CONTAINER);
        }
    }

    Clicks(MenuType<?> type, int id) {
        super(type, id);
    }

    abstract boolean click(int at, int button, String kind, Player by);

    @Override
    public void clicked(int at, int button, ContainerInput kind, Player by) {
        if (!click(at, button, kind.name(), by)) super.clicked(at, button, kind, by);
        if (button == Inventory.SLOT_OFFHAND && kind == ContainerInput.SWAP && by instanceof ServerPlayer player) {
            ItemStack now = player.getInventory().getItem(button);
            player.inventoryMenu.setRemoteSlot(InventoryMenu.SHIELD_SLOT, now);
            player.connection.send(new ClientboundContainerSetSlotPacket(0, player.inventoryMenu.getStateId(), InventoryMenu.SHIELD_SLOT, now));
        }
    }
}
