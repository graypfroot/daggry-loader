package daggry.loader;

import daggry.api.CommandUse;
import daggry.api.Player;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.ArgumentType;
import com.mojang.brigadier.builder.ArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;

import net.minecraft.commands.CommandPermissionLevels;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.DoubleArgument;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.IntegerArgument;
import net.minecraft.commands.arguments.StringArgument;
import net.minecraft.commands.arguments.item.ItemArgument;
import net.minecraft.commands.suggestions.SuggestionProviders;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Stream;

final class Commands {
    private static final Set<String> told = ConcurrentHashMap.newKeySet();

    static void register(CommandDispatcher<CommandSourceStack> to) {
        admin(to);
        for (LoadedMod mod : Mods.all) {
            for (ModCommand.Node node : mod.commands.next.values()) {
                String name = node.part.name();
                if (to.getRoot().getChild(name) != null) {
                    if (told.add(mod.id + " " + name)) Log.bad(mod.id + ": skipped /" + name + ", there's already a command called that", null);
                    continue;
                }
                to.getRoot().addChild(build(node, Set.of()).build());
            }
        }
    }

    private static void admin(CommandDispatcher<CommandSourceStack> to) {
        Predicate<CommandSourceStack> cheats = net.minecraft.commands.Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS);
        var all = net.minecraft.commands.Commands.literal("daggry").executes(context -> tell(context, Admin::list));
        all.then(net.minecraft.commands.Commands.literal("errors").executes(context -> tell(context, Admin::errors)));
        all.then(net.minecraft.commands.Commands.literal("reload").executes(context -> tell(context, Admin::reload)));
        all.then(net.minecraft.commands.Commands.literal("on").then(net.minecraft.commands.Commands.argument("mod", StringArgument.word())
            .executes(context -> tell(context, () -> Admin.on(StringArgument.getString(context, "mod"))))));
        all.then(net.minecraft.commands.Commands.literal("settings").executes(context -> tell(context, Admin::settings))
            .then(net.minecraft.commands.Commands.argument("mod", StringArgument.word()).suggests(some(context -> Choices.mods()))
                .executes(context -> tell(context, () -> Admin.settings(context.getSource().getPlayer(), StringArgument.getString(context, "mod"))))
                .then(net.minecraft.commands.Commands.argument("setting", StringArgument.word()).suggests(some(context -> Choices.names(StringArgument.getString(context, "mod"))))
                    .then(net.minecraft.commands.Commands.argument("value", StringArgument.greedyString()).suggests(some(context -> Choices.values(StringArgument.getString(context, "mod"), StringArgument.getString(context, "setting"))))
                        .executes(context -> tell(context, () -> Admin.setting(StringArgument.getString(context, "mod"), StringArgument.getString(context, "setting"), StringArgument.getString(context, "value"))))))));
        if (Mods.server()) all.requires(cheats);
        to.register(all);
    }

    private static int tell(CommandContext<CommandSourceStack> context, Supplier<String> text) {
        if (!Admin.allowed(context.getSource())) return fail(context.getSource(), "only the host can use that");
        String said = text.get();
        if (said != null) context.getSource().sendSystemMessage(Component.literal(said));
        return 1;
    }

    private static SuggestionProvider<CommandSourceStack> some(Function<CommandContext<?>, Stream<String>> all) {
        return SuggestionProviders.serverOnly((server, context, to) -> {
            if (Admin.allowed(context.getSource().entity() instanceof ServerPlayer player ? player : null)) all.apply(context).filter(one -> one.toLowerCase(java.util.Locale.ROOT).startsWith(to.getRemainingLowerCase())).forEach(to::suggest);
            return to.buildFuture();
        });
    }

    private static ArgumentBuilder<CommandSourceStack, ?> build(ModCommand.Node node, Set<String> before) {
        ModCommand.Part part = node.part;
        Set<String> given = new HashSet<>(before);
        ArgumentBuilder<CommandSourceStack, ?> made;
        if (part.kind() == ModCommand.Kind.FIXED) {
            made = net.minecraft.commands.Commands.literal(part.name());
        } else {
            made = net.minecraft.commands.Commands.argument(part.name(), type(part));
            given.add(part.name());
        }
        Predicate<CommandSourceStack> cheats = net.minecraft.commands.Commands.hasPermission(CommandPermissionLevels.LEVEL_GAMEMASTERS);
        if (!node.free()) made.requires(cheats);
        if (node.end != null) made.executes(context -> run(node.end, context, given, cheats));
        for (ModCommand.Node next : node.next.values()) made.then(build(next, given));
        return made;
    }

    private static ArgumentType<?> type(ModCommand.Part part) {
        return switch (part.kind()) {
            case WORD -> StringArgument.word();
            case TEXT -> StringArgument.greedyString();
            case NUMBER -> part.min() == Integer.MIN_VALUE ? IntegerArgument.integer() : IntegerArgument.integer(part.min(), part.max());
            case DECIMAL -> DoubleArgument.doubleArg();
            case PLAYER -> EntityArgument.player();
            case ITEM -> ItemArgument.item();
            default -> throw new IllegalStateException();
        };
    }

    private static int run(ModCommand first, CommandContext<CommandSourceStack> context, Set<String> given, Predicate<CommandSourceStack> cheats) throws CommandSyntaxException {
        CommandSourceStack from = context.getSource();
        LoadedMod mod = Mods.byId(first.mod.id);
        ModCommand command = mod == null ? null : mod.used.get(first.words);
        if (command == null) return fail(from, "that command was removed");
        if (command.cheats && !cheats.test(from)) return fail(from, "you need cheats for that");
        if (mod.off) return fail(from, mod.id + " is turned off, it broke earlier");
        Map<String, Object> values = new HashMap<>();
        for (ModCommand.Part part : command.parts) {
            if (!given.contains(part.name()) || part.kind() == ModCommand.Kind.FIXED) continue;
            values.put(part.name(), switch (part.kind()) {
                case NUMBER -> IntegerArgument.getInteger(context, part.name());
                case DECIMAL -> DoubleArgument.getDouble(context, part.name());
                case PLAYER -> new Person(mod, EntityArgument.getPlayer(context, part.name()));
                case ITEM -> BuiltInRegistries.ITEM.getKey(ItemArgument.getItem(context, part.name()).item().value()).toString();
                default -> StringArgument.getString(context, part.name());
            });
        }
        boolean[] nobody = new boolean[1];
        boolean worked = mod.run("when /" + command.words + " was used", () -> {
            try {
                command.run.accept(new Use(command, from, values));
            } catch (NeedsPlayer error) {
                nobody[0] = true;
            }
        });
        if (nobody[0]) return fail(from, "only a player can use that");
        if (!worked && from.getPlayer() != null && Side.now.shows(from.getPlayer())) return 0;
        if (!worked) return fail(from, mod.off ? mod.id + " broke, so it's turned off now" : mod.id + " has a problem with that");
        return 1;
    }

    private static int fail(CommandSourceStack to, String why) {
        to.sendFailure(Component.literal(why));
        return 0;
    }

    private static final class NeedsPlayer extends RuntimeException {
        NeedsPlayer() {
            super("only a player can use that", null, false, false);
        }
    }

    private record Use(ModCommand command, CommandSourceStack from, Map<String, Object> values) implements CommandUse {
        @Override
        public Player player() {
            var player = from.getPlayer();
            if (player == null) throw new NeedsPlayer();
            return new Person(command.mod, player);
        }

        @Override
        public void tell(String text) {
            from.sendSystemMessage(Component.literal(text));
        }

        @Override
        public boolean has(String name) {
            if (command.parts.stream().noneMatch(p -> p.kind() != ModCommand.Kind.FIXED && p.name().equals(name)))
                throw new IllegalArgumentException("/" + command.words + " has no value called " + name);
            return values.containsKey(name);
        }

        private <T> T get(String name, Class<T> type, String what) {
            if (!has(name)) throw new IllegalArgumentException(name + " wasn't given, check has(\"" + name + "\") first or pass a default");
            Object value = values.get(name);
            if (!type.isInstance(value)) throw new IllegalArgumentException(name + " isn't " + what);
            return type.cast(value);
        }

        @Override
        public String text(String name) {
            return get(name, String.class, "text");
        }

        @Override
        public int number(String name) {
            return get(name, Integer.class, "a number");
        }

        @Override
        public double decimal(String name) {
            return get(name, Number.class, "a number").doubleValue();
        }

        @Override
        public Player player(String name) {
            return get(name, Player.class, "a player");
        }
    }
}
