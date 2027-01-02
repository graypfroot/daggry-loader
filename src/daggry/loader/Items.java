package daggry.loader;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.Registry;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.DoubleHighBlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.ItemUseAnimation;
import net.minecraft.world.item.ShearsItem;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.Consumable;
import net.minecraft.world.item.component.Consumables;
import net.minecraft.world.item.component.CookingFuel;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.component.Tool;
import net.minecraft.world.item.component.TooltipDisplay;
import net.minecraft.world.item.component.UseRemainder;
import net.minecraft.world.item.component.Weapon;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.item.enchantment.Enchantable;
import net.minecraft.world.item.enchantment.Repairable;
import net.minecraft.world.item.equipment.EquipmentAssets;
import net.minecraft.world.item.equipment.Equippable;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.loot.providers.number.floats.ContextFloatProviders;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

final class Items {
    static final List<Item> made = new ArrayList<>();
    static final List<Item> blocks = new ArrayList<>();

    private static final Map<String, Gear> byId = new HashMap<>();
    private static final Map<String, Numbers> planted = new HashMap<>();
    private static final Set<DataComponentType<?>> OWN = Set.of(DataComponents.ITEM_NAME, DataComponents.ITEM_MODEL);

    private static final class Gear {
        final Item like;
        final Numbers live = new Numbers();
        volatile ModItem item;
        DataComponentMap plain;

        Gear(ModItem item, Item like) {
            this.item = item;
            this.like = like;
        }
    }

    private interface Made {
        Gear gear();
    }

    private static final class Numbers implements DataComponentMap {
        private volatile DataComponentMap now = EMPTY;

        @Override
        public <T> T get(DataComponentType<? extends T> type) {
            return now.get(type);
        }

        @Override
        public Set<DataComponentType<?>> keySet() {
            return now.keySet();
        }
    }

    static ModItem of(Item item) {
        return item instanceof Made made ? made.gear().item : null;
    }

    static Item behind(Item item) {
        return item instanceof Made made && made.gear().like != null ? made.gear().like : item;
    }

    static boolean is(ItemStack stack, Object item) {
        return stack.is((Item) item) || behind(stack.getItem()) == item;
    }

    static void swap(ModItem item) {
        Gear gear = byId.get(item.id());
        Item real = Bits.item(item.id());
        MinecraftServer server = Live.current();
        List<ServerPlayer> players = server == null ? List.of() : List.copyOf(server.getPlayerList().getPlayers());
        bonuses(real, players, false);
        gear.item = item;
        if (real.builtInRegistryHolder().areComponentsBound()) fill(real, gear);
        bonuses(real, players, true);
    }

    static ItemStack asLiked(ItemStack stack) {
        Item like = behind(stack.getItem());
        return like == stack.getItem() ? stack : stack.transmuteCopy(like);
    }

    static ItemStack worn(ItemStackTemplate into, ItemStack from) {
        int most = into.item().value().getDefaultInstance().getMaxDamage();
        if (!(into.item().value() instanceof Made) || most == 0 || from.getDamageValue() < most) return from;
        ItemStack worn = from.copy();
        worn.setDamageValue(most - 1);
        return worn;
    }

    private static void bonuses(Item item, List<ServerPlayer> players, boolean on) {
        for (ServerPlayer player : players) for (EquipmentSlot slot : EquipmentSlot.values()) {
            ItemStack stack = player.getItemBySlot(slot);
            if (stack.getItem() != item) continue;
            stack.forEachModifier(slot, (attribute, modifier) -> {
                var now = player.getAttributes().getInstance(attribute);
                if (now == null) return;
                now.removeModifier(modifier.id());
                if (on) now.addTransientModifier(modifier);
            });
        }
    }

    static void fill() {
        for (Item item : made) fill(item, ((Made) item).gear());
        for (LoadedMod mod : Mods.all) for (ModBlock block : mod.blocks) {
            var holder = Bits.item(block.id()).builtInRegistryHolder();
            Numbers live = planted.computeIfAbsent(block.id(), id -> new Numbers());
            Integer fuel = block.get("fuel");
            DataComponentMap plain = holder.components() == live ? live.now : holder.components();
            live.now = DataComponentMap.builder().addAll(plain).set(DataComponents.COOKING_FUEL, fuel == null || fuel == 0 ? null : fuel(block.id())).build();
            holder.bindComponents(live);
        }
        for (LoadedMod mod : Mods.all) for (ModRecipe recipe : mod.recipes) {
            int most = recipe.count > 1 && exists(recipe.result) ? Bits.item(recipe.result).getDefaultMaxStackSize() : recipe.count;
            if (recipe.count > most && !recipe.told) Log.bad(mod.id + ": the recipe for " + recipe.result + " does nothing, it makes " + recipe.count + " but only " + most + " fit in a slot", null);
            if (recipe.count > most) recipe.told = true;
        }
    }

    private static void fill(Item real, Gear gear) {
        var holder = real.builtInRegistryHolder();
        if (holder.components() != gear.live) gear.plain = holder.components();
        try {
            gear.live.now = numbers(gear);
        } catch (RuntimeException error) {
            Log.bad("couldn't set up " + gear.item.id(), error);
            if (gear.live.now.keySet().isEmpty()) gear.live.now = gear.plain;
        }
        holder.bindComponents(gear.live);
    }

    private static DataComponentMap numbers(Gear gear) {
        ModItem item = gear.item;
        DataComponentMap base = gear.like == null ? gear.plain : DataComponentMap.builder().addAll(gear.plain).addAll(gear.like.components().filter(type -> !OWN.contains(type))).build();
        DataComponentMap.Builder all = DataComponentMap.builder().addAll(base);

        Integer size = item.get("stack size"), uses = item.get("durability");
        if (size != null) all.set(DataComponents.MAX_STACK_SIZE, size);
        boolean breaks = uses == null ? base.has(DataComponents.MAX_DAMAGE) : uses > 0;
        if (uses != null) {
            all.set(DataComponents.MAX_DAMAGE, breaks ? uses : null);
            all.set(DataComponents.DAMAGE, breaks ? 0 : null);
        }
        if (breaks) all.set(DataComponents.MAX_STACK_SIZE, 1);
        if (item.has("repair")) all.set(DataComponents.REPAIRABLE, new Repairable(any(item, item.get("repair"))));
        if (item.has("enchanting") && gear.like != null && !item.kind().isEmpty()) all.set(DataComponents.ENCHANTABLE, new Enchantable(item.get("enchanting")));
        if (item.has("fireproof")) all.set(DataComponents.DAMAGE_RESISTANT, net.minecraft.world.item.Items.NETHERITE_INGOT.components().get(DataComponents.DAMAGE_RESISTANT));
        Integer fuel = item.get("fuel");
        if (fuel != null) all.set(DataComponents.COOKING_FUEL, fuel > 0 ? fuel(item.id()) : null);

        eating(item, base, all);
        fighting(item, base, all);
        return all.build();
    }

    private static void eating(ModItem item, DataComponentMap base, DataComponentMap.Builder all) {
        Integer hunger = item.get("food");
        boolean drink = item.has("drink");
        FoodProperties food = base.get(DataComponents.FOOD);
        if (hunger != null) food = new FoodProperties(hunger, item.<Double>get("saturation").floatValue(), hunger == 0 || (food != null ? food.canAlwaysEat() : base.has(DataComponents.CONSUMABLE)));
        if (food != null && item.has("always eat")) food = new FoodProperties(food.nutrition(), food.saturation(), true);
        if (food != null) all.set(DataComponents.FOOD, food);

        Consumable was = base.get(DataComponents.CONSUMABLE);
        if (was == null && food == null && !drink) return;
        if (was == null) was = drink ? Consumables.DEFAULT_DRINK : Consumables.DEFAULT_FOOD;
        Double seconds = item.get("eat time");
        all.set(DataComponents.CONSUMABLE, new Consumable(seconds == null ? was.consumeSeconds() : seconds.floatValue(), drink ? ItemUseAnimation.DRINK : was.animation(),
            drink ? Consumables.DEFAULT_DRINK.sound() : was.sound(), !drink && was.hasConsumeParticles(), was.onConsumeEffects()));
        Item left = item.has("leftover") ? find(item, "leftover", item.get("leftover")) : null;
        if (left != null) all.set(DataComponents.USE_REMAINDER, new UseRemainder(new ItemStackTemplate(left)));
    }

    private static void fighting(ModItem item, DataComponentMap base, DataComponentMap.Builder all) {
        Double speed = item.get("mining speed");
        Tool tool = base.get(DataComponents.TOOL);
        if (speed != null && tool != null) {
            List<Tool.Rule> rules = new ArrayList<>();
            for (Tool.Rule rule : tool.rules()) {
                boolean mines = rule.speed().isPresent() && rule.correctForDrops().orElse(false) && rule.blocks() instanceof HolderSet.Named<?>;
                rules.add(mines ? new Tool.Rule(rule.blocks(), Optional.of(speed.floatValue()), rule.correctForDrops()) : rule);
            }
            all.set(DataComponents.TOOL, new Tool(rules, tool.defaultMiningSpeed(), tool.damagePerBlock(), tool.canDestroyBlocksInCreative()));
        }

        List<ItemAttributeModifiers.Entry> numbers = new ArrayList<>(base.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY).modifiers());
        Double damage = item.get("damage"), swings = item.get("attack speed");
        if (damage != null) put(numbers, Attributes.ATTACK_DAMAGE, Item.BASE_ATTACK_DAMAGE_ID, damage - 1, EquipmentSlotGroup.MAINHAND);
        if (swings != null) put(numbers, Attributes.ATTACK_SPEED, Item.BASE_ATTACK_SPEED_ID, swings - 4, EquipmentSlotGroup.MAINHAND);
        if (item.hits() && !base.has(DataComponents.WEAPON) && !item.kind().equals("bow") && !ModItem.WORN.contains(item.kind())) all.set(DataComponents.WEAPON, new Weapon(1));

        Equippable worn = base.get(DataComponents.EQUIPPABLE);
        if (worn != null && ModItem.WORN.contains(item.kind())) {
            Integer armor = item.get("armor");
            if (armor != null) put(numbers, Attributes.ARMOR, Identifier.withDefaultNamespace("armor." + item.kind()), armor, EquipmentSlotGroup.bySlot(worn.slot()));
            all.set(DataComponents.EQUIPPABLE, new Equippable(worn.slot(), worn.equipSound(), Optional.of(ResourceKey.create(EquipmentAssets.ROOT_ID, Identifier.parse(item.id()))), worn.cameraOverlay(),
                worn.allowedEntities(), worn.dispensable(), worn.swappable(), worn.damageOnHurt(), worn.equipOnInteract(), worn.canBeSheared(), worn.shearingSound()));
        }
        all.set(DataComponents.ATTRIBUTE_MODIFIERS, new ItemAttributeModifiers(List.copyOf(numbers)));
    }

    private static void put(List<ItemAttributeModifiers.Entry> all, Holder<Attribute> what, Identifier id, double amount, EquipmentSlotGroup where) {
        var entry = new ItemAttributeModifiers.Entry(what, new AttributeModifier(id, amount, AttributeModifier.Operation.ADD_VALUE), where);
        for (int i = 0; i < all.size(); i++) if (all.get(i).matches(what, id)) {
            all.set(i, entry);
            return;
        }
        all.add(entry);
    }

    private static CookingFuel fuel(String id) {
        return new CookingFuel(ResourceKey.create(Registries.CONTEXT_INT_PROVIDER, Identifier.parse(id).withPrefix("fuel/")), ContextFloatProviders.COOKING_DEFAULT_SPEED_MULTIPLIER);
    }

    private static HolderSet<Item> any(ModItem item, String with) {
        if (!with.startsWith("#")) {
            Item found = find(item, "repairWith", with);
            return found == null ? HolderSet.empty() : HolderSet.direct(found.builtInRegistryHolder());
        }
        Identifier tag = Identifier.tryParse(with.substring(1));
        Optional<HolderSet.Named<Item>> found = tag == null ? Optional.empty() : BuiltInRegistries.ITEM.get(TagKey.create(Registries.ITEM, tag));
        if (found.isPresent()) return found.get();
        item.tell("can't use " + with + " for repairWith(), no tag called that");
        return HolderSet.empty();
    }

    private static Item find(ModItem item, String what, String id) {
        if (exists(id)) return BuiltInRegistries.ITEM.getValue(Identifier.tryParse(id));
        item.tell("can't use " + id + " for " + what + "(), no item called that");
        return null;
    }

    static void register() {
        for (LoadedMod mod : Mods.all) {
            for (ModItem item : mod.items) {
                ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath(mod.id, item.path));
                Gear gear = new Gear(item, like(item));
                item.fixed = item.fixed();
                byId.put(item.id(), gear);
                Item.Properties properties = new Item.Properties().setId(key);
                made.add(Registry.register(BuiltInRegistries.ITEM, key, gear.like instanceof BowItem ? new Bow(gear, properties) : new Real(gear, properties)));
            }
        }
        for (Block block : Blocks.made) {
            ResourceKey<Item> key = ResourceKey.create(Registries.ITEM, BuiltInRegistries.BLOCK.getKey(block));
            Item.Properties properties = new Item.Properties().setId(key).useBlockDescriptionPrefix();
            BlockItem item = Blocks.tall(block) ? new DoubleHighBlockItem(block, properties) : new BlockItem(block, properties);
            item.registerBlocks(Item.BY_BLOCK, item);
            blocks.add(Registry.register(BuiltInRegistries.ITEM, key, item));
        }
    }

    private static Item like(ModItem item) {
        String id = item.like();
        if (id == null) return null;
        Item like = exists(id) ? BuiltInRegistries.ITEM.getValue(Identifier.tryParse(id)) : null;
        boolean planted = like instanceof BlockItem && !ModItem.EATEN.contains(id);
        if (like != null && !planted) return like;
        item.tell("can't be like " + id + ", " + (planted ? "that's a block. use game.block(\"" + item.path + "\")" : "no item called that"));
        return null;
    }

    static boolean exists(String id) {
        Identifier name = Identifier.tryParse(id);
        return name != null && !id.equals("minecraft:air") && BuiltInRegistries.ITEM.containsKey(name);
    }

    static void each(String id, int count, Consumer<ItemStack> stacks) {
        if (count < 0) throw new IllegalArgumentException("can't make " + count + " of " + id);
        Identifier name = Identifier.tryParse(id);
        Item found = name == null ? null : BuiltInRegistries.ITEM.getOptional(name).orElse(null);
        if (found == null) throw new IllegalArgumentException("no item called " + id);
        int max = new ItemStack(found).getMaxStackSize();
        for (int left = count; left > 0; left -= max) stacks.accept(new ItemStack(found, Math.min(left, max)));
    }

    private static InteractionResult use(Gear gear, Item real, Level level, Player player, InteractionHand hand, Supplier<InteractionResult> normal) {
        ItemStack before = player.getItemInHand(hand);
        boolean ours = Using.used(gear.item, real, level, player, hand);
        InteractionResult result = ours && (before.isEmpty() || player.getItemInHand(hand) != before) ? InteractionResult.PASS : normal.get();
        return ours && result == InteractionResult.PASS ? InteractionResult.SUCCESS.heldItemTransformedTo(player.getItemInHand(hand)) : result;
    }

    private static void lore(Gear gear, Consumer<Component> to) {
        for (String line : gear.item.lore) to.accept(Component.literal(line).withStyle(ChatFormatting.GRAY));
    }

    private static final class Real extends Item implements Made {
        private final Gear gear;

        Real(Gear gear, Properties properties) {
            super(properties);
            this.gear = gear;
        }

        @Override
        public Gear gear() {
            return gear;
        }

        @Override
        public InteractionResult use(Level level, Player player, InteractionHand hand) {
            return Items.use(gear, this, level, player, hand, () -> super.use(level, player, hand));
        }

        @Override
        public InteractionResult useOn(UseOnContext on) {
            return gear.like instanceof ShearsItem ? gear.like.useOn(on) : super.useOn(on);
        }

        @Override
        public boolean mineBlock(ItemStack stack, Level level, BlockState state, BlockPos at, LivingEntity by) {
            return gear.like instanceof ShearsItem ? gear.like.mineBlock(stack, level, state, at, by) : super.mineBlock(stack, level, state, at, by);
        }

        @Override
        public ItemStack finishUsingItem(ItemStack stack, Level level, LivingEntity by) {
            ItemStack left = super.finishUsingItem(stack, level, by);
            Using.eaten(gear.item, this, left, level, by);
            return left;
        }

        @Override
        public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> lines, TooltipFlag flag) {
            lore(gear, lines);
        }

        @Override
        public boolean isFoil(ItemStack stack) {
            return gear.item.glint || super.isFoil(stack);
        }
    }

    private static final class Bow extends BowItem implements Made {
        private final Gear gear;

        Bow(Gear gear, Properties properties) {
            super(properties);
            this.gear = gear;
        }

        @Override
        public Gear gear() {
            return gear;
        }

        @Override
        public InteractionResult use(Level level, Player player, InteractionHand hand) {
            return Items.use(gear, this, level, player, hand, () -> super.use(level, player, hand));
        }

        @Override
        public void appendHoverText(ItemStack stack, TooltipContext context, TooltipDisplay display, Consumer<Component> lines, TooltipFlag flag) {
            lore(gear, lines);
        }

        @Override
        public boolean isFoil(ItemStack stack) {
            return gear.item.glint || super.isFoil(stack);
        }
    }
}
