package daggry.loader;

import java.lang.classfile.ClassFile;
import java.lang.classfile.ClassHierarchyResolver;
import java.lang.classfile.ClassTransform;
import java.lang.classfile.CodeBuilder;
import java.lang.classfile.CodeElement;
import java.lang.classfile.CodeTransform;
import java.lang.classfile.Opcode;
import java.lang.classfile.TypeKind;
import java.lang.classfile.instruction.FieldInstruction;
import java.lang.classfile.instruction.InvokeInstruction;
import java.lang.classfile.instruction.ReturnInstruction;
import java.lang.classfile.instruction.TypeCheckInstruction;
import java.lang.constant.ClassDesc;
import java.lang.constant.ConstantDescs;
import java.lang.constant.MethodTypeDesc;
import java.lang.instrument.ClassFileTransformer;
import java.security.ProtectionDomain;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

final class Patcher implements ClassFileTransformer {
    private static final ClassDesc HOOKS = ClassDesc.of("daggry.loader.Hooks");
    private static final ClassDesc CLIENT = ClassDesc.of("daggry.loader.ClientHooks");

    private record Patch(String owner, String method, String desc, Function<AtomicBoolean, CodeTransform> code) {}

    private static final Map<String, List<Patch>> PATCHES = List.of(
        atStart("net/minecraft/client/Minecraft", "onGameLoadFinished", "(Lnet/minecraft/client/GameLoadCookie;)V", "started"),
        breaks("net/minecraft/server/level/ServerPlayerGameMode", "destroyBlock", "(Lnet/minecraft/core/BlockPos;)Z",
            "net/minecraft/world/level/block/Block", "playerWillDestroy", "blockBreak"),
        answerIf("net/minecraft/server/level/ServerPlayerGameMode", "useItemOn",
            "(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/world/level/Level;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/InteractionHand;Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;", "clicked"),
        answerIf("net/minecraft/server/level/ServerPlayerGameMode", "useItem",
            "(Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/world/level/Level;Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/world/InteractionResult;", "used"),
        answerIf("net/minecraft/world/entity/player/Player", "interactOn",
            "(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/InteractionHand;Lnet/minecraft/world/phys/Vec3;)Lnet/minecraft/world/InteractionResult;", "touched"),
        swapCall("net/minecraft/world/item/BlockItem", "place", "(Lnet/minecraft/world/item/context/BlockPlaceContext;)Lnet/minecraft/world/InteractionResult;",
            "net/minecraft/world/level/block/Block", "setPlacedBy", "placed"),
        tell("net/minecraft/world/entity/LivingEntity", "die", "(Lnet/minecraft/world/damagesource/DamageSource;)V", "net/minecraft/world/entity/LivingEntity", "died"),
        tell("net/minecraft/server/level/ServerPlayer", "die", "(Lnet/minecraft/world/damagesource/DamageSource;)V", "net/minecraft/world/entity/LivingEntity", "died"),
        damage("net/minecraft/world/entity/LivingEntity", "hurtServer", "(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/damagesource/DamageSource;F)Z", "hurt"),
        swapCall("net/minecraft/world/entity/LivingEntity", "trapdoorUsableAsLadder", "(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Z",
            "net/minecraft/world/level/block/state/BlockState", "is", "ladder"),
        tellAfter("net/minecraft/server/players/PlayerList", "placeNewPlayer",
            "(Lnet/minecraft/network/Connection;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/server/network/CommonListenerCookie;)V", "joined"),
        tell("net/minecraft/server/players/PlayerList", "remove", "(Lnet/minecraft/server/level/ServerPlayer;)V", "net/minecraft/server/players/PlayerList", "left"),
        tellReturn("net/minecraft/server/players/PlayerList", "respawn",
            "(Lnet/minecraft/server/level/ServerPlayer;ZLnet/minecraft/world/entity/Entity$RemovalReason;)Lnet/minecraft/server/level/ServerPlayer;", "respawned"),
        swapCall("net/minecraft/server/network/ServerGamePacketListenerImpl", "broadcastChatMessage", "(Lnet/minecraft/network/chat/PlayerChatMessage;)V",
            "net/minecraft/server/players/PlayerList", "broadcastChatMessage", "said"),
        answerIf("net/minecraft/world/level/block/state/BlockBehaviour$BlockStateBase", "getSounds", "(Lnet/minecraft/world/level/LevelReader;)Lnet/minecraft/world/level/block/sounds/BlockSoundSet;", "sounds"),
        atStart("net/minecraft/server/MinecraftServer", "tickChildren", "(Ljava/util/function/BooleanSupplier;)V", "tick"),
        swapCall("net/minecraft/world/level/block/Blocks", "<clinit>", "()V",
            "net/minecraft/world/level/block/state/SolidDebugger", "runAndDump", "blocks"),
        atEnd("net/minecraft/world/item/Items", "<clinit>", "()V", "items", null),
        swapArg("net/minecraft/server/packs/resources/MultiPackResourceManager", "<init>",
            "(Lnet/minecraft/server/packs/PackType;Ljava/util/List;)V", "Lnet/minecraft/server/packs/PackType;", 2, "Ljava/util/List;", "packs"),
        atEnd("net/minecraft/world/item/CreativeModeTab", "buildContents", "(Lnet/minecraft/world/item/CreativeModeTab$ItemDisplayParameters;)V", "fillTab", "net/minecraft/world/item/CreativeModeTab"),
        atEnd("net/minecraft/client/gui/screens/TitleScreen", "init", "()V", "titleScreen", "net/minecraft/client/gui/screens/TitleScreen"),
        stopIf("net/minecraft/client/Minecraft", "emergencySaveAndCrash", "(Lnet/minecraft/CrashReport;)V", "crashed"),
        atStart("net/minecraft/client/Minecraft", "handleKeybinds", "()V", "checkKeys"),
        swapStore("net/minecraft/client/Options", "<init>", "(Lnet/minecraft/client/Minecraft;Ljava/io/File;)V", "keyMappings", "addKeys"),
        stopIf("net/minecraft/client/gui/screens/worldselection/WorldOpenFlows", "openWorldLoadLevelData",
            "(Lnet/minecraft/world/level/storage/LevelStorageSource$LevelStorageAccess;Ljava/lang/Runnable;)V", "openWorld"),
        atEnd("net/minecraft/server/MinecraftServer", "loadLevel", "()V", "worldLoaded", "net/minecraft/server/MinecraftServer"),
        atStart("net/minecraft/server/MinecraftServer", "saveAllChunks", "(ZZZ)Z", "worldSaving"),
        tell("net/minecraft/server/MinecraftServer", "stopServer", "()V", "net/minecraft/server/MinecraftServer", "stopping"),
        atEnd("net/minecraft/server/MinecraftServer", "stopServer", "()V", "worldClosed", null),
        withUs("net/minecraft/bundler/Main", "run", "([Ljava/lang/String;)V"),
        stopIfWith("net/minecraft/server/network/ServerLoginPacketListenerImpl", "verifyLoginAndFinishConnectionSetup", "(Lcom/mojang/authlib/GameProfile;)V", "hold"),
        stopIfWith("net/minecraft/server/network/ServerLoginPacketListenerImpl", "handleCustomQueryPacket", "(Lnet/minecraft/network/protocol/login/ServerboundCustomQueryAnswerPacket;)V", "answered"),
        stopIfWith("net/minecraft/client/multiplayer/ClientHandshakePacketListenerImpl", "handleCustomQuery", "(Lnet/minecraft/network/protocol/login/ClientboundCustomQueryPacket;)V", "asked"),
        readIf("net/minecraft/network/protocol/login/ClientboundCustomQueryPacket", "readPayload",
            "(Lnet/minecraft/resources/Identifier;Lnet/minecraft/network/FriendlyByteBuf;)Lnet/minecraft/network/protocol/login/custom/CustomQueryPayload;", "readAsk"),
        readIf("net/minecraft/network/protocol/login/ServerboundCustomQueryAnswerPacket", "readPayload",
            "(ILnet/minecraft/network/FriendlyByteBuf;)Lnet/minecraft/network/protocol/login/custom/CustomQueryAnswerPayload;", "readAnswer"),
        stopIf("net/minecraft/server/network/ServerGamePacketListenerImpl", "handleCustomPayload", "(Lnet/minecraft/network/protocol/common/ServerboundCustomPayloadPacket;)V", "arrived"),
        atStart("net/minecraft/client/Minecraft", "tick", "()V", "tick"),
        atEnd("net/minecraft/server/level/ServerLevel", "tick", "(Ljava/util/function/BooleanSupplier;)V", "levelTicked", "net/minecraft/server/level/ServerLevel"),
        afterCall("net/minecraft/world/level/chunk/LevelChunk", "setBlockState", "(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Lnet/minecraft/world/level/block/state/BlockState;",
            "net/minecraft/world/level/chunk/LevelChunkSection", "setBlockState", "changed"),
        beforeCall("net/minecraft/world/level/block/piston/PistonBaseBlock", "moveBlocks", "(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/core/Direction;Z)Z",
            "net/minecraft/world/level/Level", "setBlockEntity", "pushed"),
        tell("net/minecraft/server/level/ServerLevel", "startTickingChunk", "(Lnet/minecraft/world/level/chunk/LevelChunk;)V", "net/minecraft/server/level/ServerLevel", "started"),
        beforeReturn("net/minecraft/world/level/chunk/storage/SerializableChunkData", "copyOf", "(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/level/chunk/ChunkAccess;)Lnet/minecraft/world/level/chunk/storage/SerializableChunkData;",
            "chunkSaved", 1, "net/minecraft/world/level/chunk/ChunkAccess"),
        beforeReturn("net/minecraft/world/level/chunk/storage/SerializableChunkData", "read",
            "(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/ai/village/poi/PoiManager;Lnet/minecraft/world/level/chunk/storage/RegionStorageInfo;Lnet/minecraft/world/level/ChunkPos;)Lnet/minecraft/world/level/chunk/ProtoChunk;",
            "chunkLoaded", 0, "net/minecraft/world/level/chunk/storage/SerializableChunkData"),
        stopIf("net/minecraft/server/network/ServerCommonPacketListenerImpl", "handlePong", "(Lnet/minecraft/network/protocol/common/ServerboundPongPacket;)V", "pong"),
        hide("net/minecraft/world/entity/Entity"),
        hide("net/minecraft/server/level/ServerPlayer"),
        first("net/minecraft/world/waypoints/WaypointTransmitter", "doesSourceIgnoreReceiver", "(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/server/level/ServerPlayer;)Z",
            code -> code.aload(0).aload(1).invokestatic(HOOKS, "offTheMap", MethodTypeDesc.ofDescriptor("(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/server/level/ServerPlayer;)Z")).ifThen(yes -> yes.iconst_1().ireturn())),
        stopIf("net/minecraft/server/players/PlayerList", "broadcast",
            "(Lnet/minecraft/world/entity/player/Player;DDDDLnet/minecraft/resources/ResourceKey;Lnet/minecraft/network/protocol/Packet;)V", "quiet"),
        reach("handleAttack", "(Lnet/minecraft/network/protocol/game/ServerboundAttackPacket;)V"),
        reach("handleInteract", "(Lnet/minecraft/network/protocol/game/ServerboundInteractPacket;)V"),
        stopIf("net/minecraft/server/network/ServerCommonPacketListenerImpl", "handleCustomClickAction", "(Lnet/minecraft/network/protocol/common/ServerboundCustomClickActionPacket;)V", "pressed"),
        tell("net/minecraft/client/gui/Hud", "extractScoreboardSidebar", "(Lnet/minecraft/client/gui/GuiGraphicsExtractor;)V", "net/minecraft/client/gui/Hud", "draw"),
        stopIf("net/minecraft/client/multiplayer/ClientCommonPacketListenerImpl", "handleCustomPayload", "(Lnet/minecraft/network/protocol/common/ClientboundCustomPayloadPacket;)V", "arrived"),
        first("net/minecraft/network/Connection", "genericsFtw", "(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;)V",
            code -> code.aload(0).aload(1).invokestatic(HOOKS, "packetIn", MethodTypeDesc.ofDescriptor("(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;)V"))),
        swapCall("net/minecraft/network/PacketProcessor$ListenerAndPacket", "handle", "()V", "net/minecraft/network/protocol/Packet", "handle", "packetNow"),
        stopIf("net/minecraft/server/network/ServerCommonPacketListenerImpl", "send", "(Lnet/minecraft/network/protocol/Packet;Lio/netty/channel/ChannelFutureListener;)V", "packetOut"),
        first("net/minecraft/server/Main", "main", "([Ljava/lang/String;)V", code -> code.aload(0).invokestatic(HOOKS, "serverStart", MethodTypeDesc.ofDescriptor("([Ljava/lang/String;)V"))),
        look("net/minecraft/server/Main", "main", "([Ljava/lang/String;)V", "validateAndCreateAccess", "worldCheck"),
        swapCall("net/minecraft/world/level/storage/loot/predicates/MatchTool", "test", "(Lnet/minecraft/world/level/storage/loot/LootContext;)Z",
            "net/minecraft/advancements/predicates/ItemPredicate", "test", "matches"),
        swapCall("net/minecraft/world/item/crafting/SmithingTransformRecipe", "assemble", "(Lnet/minecraft/world/item/crafting/SmithingRecipeInput;)Lnet/minecraft/world/item/ItemStack;",
            "net/minecraft/world/item/crafting/TransmuteRecipe", "createWithOriginalComponents", "upgraded"),
        atEnd("net/minecraft/core/component/DataComponentInitializers$1", "apply", "()V", "bound", "net/minecraft/core/component/DataComponentInitializers$PendingComponents"),
        alike("net/minecraft/world/entity/Entity"),
        alike("net/minecraft/world/entity/LivingEntity"),
        alike("net/minecraft/world/entity/projectile/ProjectileUtil"),
        alike("net/minecraft/world/entity/player/Player"),
        alike("net/minecraft/world/entity/animal/wolf/Wolf"),
        alike("net/minecraft/world/entity/monster/piglin/Piglin"),
        alike("net/minecraft/world/entity/monster/piglin/PiglinAi"),
        alike("net/minecraft/world/entity/animal/sheep/Sheep"),
        alike("net/minecraft/world/entity/animal/cow/MushroomCow"),
        alike("net/minecraft/world/entity/animal/golem/SnowGolem"),
        alike("net/minecraft/world/entity/animal/golem/CopperGolem"),
        alike("net/minecraft/world/entity/animal/equine/AbstractHorse"),
        alike("net/minecraft/world/entity/animal/equine/Llama"),
        alike("net/minecraft/world/entity/decoration/LeashFenceKnotEntity"),
        alike("net/minecraft/world/entity/monster/cubemob/SulfurCube"),
        alike("net/minecraft/world/entity/monster/skeleton/AbstractSkeleton"),
        alike("net/minecraft/world/entity/monster/skeleton/Bogged"),
        alike("net/minecraft/world/entity/monster/zombie/ZombieVillager"),
        alike("net/minecraft/world/level/block/BeehiveBlock"),
        alike("net/minecraft/world/level/block/PowderSnowBlock"),
        alike("net/minecraft/world/level/block/PumpkinBlock"),
        alike("net/minecraft/world/level/block/TripWireBlock"),
        alike("net/minecraft/client/player/AbstractClientPlayer"),
        alike("net/minecraft/client/player/FirstPersonHandsAndItems"),
        alike("net/minecraft/client/renderer/entity/AbstractSkeletonRenderer"),
        growing(),
        atEnd("net/minecraft/commands/Commands", "registerVanillaCommands",
            "(Lcom/mojang/brigadier/CommandDispatcher;Lnet/minecraft/commands/Commands$CommandSelection;Lnet/minecraft/commands/CommandBuildContext;)V",
            "commands", "com/mojang/brigadier/CommandDispatcher")
    ).stream().collect(Collectors.groupingBy(Patch::owner));

    private static ClassDesc hooks(String owner) {
        return owner.startsWith("net/minecraft/client/") ? CLIENT : HOOKS;
    }

    private static Patch alike(String owner) {
        return new Patch(owner, null, null, hit -> (code, element) -> {
            if (element instanceof InvokeInstruction i && i.name().equalsString("is") && i.type().equalsString("(Ljava/lang/Object;)Z") && i.owner().asInternalName().equals("net/minecraft/world/item/ItemStack")) {
                code.invokestatic(HOOKS, "is", MethodTypeDesc.ofDescriptor("(Lnet/minecraft/world/item/ItemStack;Ljava/lang/Object;)Z"));
                hit.set(true);
            } else {
                code.with(element);
            }
        });
    }

    private static Patch growing() {
        String owner = "net/minecraft/world/level/chunk/ChunkGenerator", level = "Lnet/minecraft/world/level/WorldGenLevel;", chunk = "Lnet/minecraft/world/level/chunk/ChunkAccess;";
        return new Patch(owner, "applyBiomeDecoration", "(" + level + chunk + "Lnet/minecraft/world/level/StructureManager;)V", hit -> new CodeTransform() {
            private int step;

            @Override
            public void atStart(CodeBuilder code) {
                step = code.allocateLocal(TypeKind.INT);
                code.iconst_0().istore(step);
            }

            @Override
            public void accept(CodeBuilder code, CodeElement element) {
                if (element instanceof InvokeInstruction i && i.name().equalsString("shouldGenerateStructures")) {
                    code.aload(0).aload(1).aload(2).iload(step).invokestatic(HOOKS, "growing", MethodTypeDesc.ofDescriptor("(L" + owner + ";" + level + chunk + "I)V")).iinc(step, 1);
                    hit.set(true);
                }
                code.with(element);
            }
        });
    }

    private static Patch hide(String owner) {
        return first(owner, "broadcastToPlayer", "(Lnet/minecraft/server/level/ServerPlayer;)Z",
            code -> code.aload(0).aload(1).invokestatic(HOOKS, "unseen", MethodTypeDesc.ofDescriptor("(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/server/level/ServerPlayer;)Z")).ifThen(yes -> yes.iconst_0().ireturn()));
    }

    private static Patch reach(String method, String desc) {
        String owner = "net/minecraft/server/network/ServerGamePacketListenerImpl";
        return new Patch(owner, method, desc, hit -> (code, element) -> {
            if (element instanceof InvokeInstruction i && i.name().equalsString("getBoundingBox")) {
                code.aload(0).invokestatic(HOOKS, "reach", MethodTypeDesc.ofDescriptor("(Lnet/minecraft/world/entity/Entity;L" + owner + ";)Lnet/minecraft/world/phys/AABB;"));
                hit.set(true);
            } else {
                code.with(element);
            }
        });
    }

    private static Patch withUs(String owner, String method, String desc) {
        return new Patch(owner, method, desc, hit -> (code, element) -> {
            code.with(element);
            if (element instanceof TypeCheckInstruction check && check.opcode() == Opcode.CHECKCAST && check.type().asInternalName().equals("[Ljava/net/URL;")) {
                code.invokestatic(ClassDesc.of("daggry.loader.Agent"), "withUs", MethodTypeDesc.ofDescriptor("([Ljava/net/URL;)[Ljava/net/URL;"));
                hit.set(true);
            }
        });
    }

    private static Patch stopIfWith(String owner, String method, String desc, String hook) {
        MethodTypeDesc type = MethodTypeDesc.ofDescriptor(desc);
        ClassDesc connection = ClassDesc.of("net.minecraft.network.Connection");
        return first(owner, method, desc, code -> {
            code.aload(0).aload(0).getfield(ClassDesc.ofInternalName(owner), "connection", connection);
            for (int i = 0; i < type.parameterCount(); i++) code.loadLocal(TypeKind.from(type.parameterType(i)), code.parameterSlot(i));
            code.invokestatic(hooks(owner), hook, type.insertParameterTypes(0, ClassDesc.ofInternalName(owner), connection).changeReturnType(ConstantDescs.CD_boolean))
                .ifThen(CodeBuilder::return_);
        });
    }

    private static Patch readIf(String owner, String method, String desc, String hook) {
        MethodTypeDesc type = MethodTypeDesc.ofDescriptor(desc);
        return first(owner, method, desc, code -> {
            for (int i = 0; i < type.parameterCount(); i++) code.loadLocal(TypeKind.from(type.parameterType(i)), code.parameterSlot(i));
            code.invokestatic(HOOKS, hook, type).dup().ifThen(Opcode.IFNONNULL, CodeBuilder::areturn).pop();
        });
    }

    private static Patch look(String owner, String method, String desc, String call, String hook) {
        return new Patch(owner, method, desc, hit -> (code, element) -> {
            code.with(element);
            if (element instanceof InvokeInstruction i && i.name().equalsString(call)) {
                code.dup().invokestatic(HOOKS, hook, MethodTypeDesc.of(ConstantDescs.CD_void, i.typeSymbol().returnType()));
                hit.set(true);
            }
        });
    }

    private static Patch beforeCall(String owner, String method, String desc, String callOwner, String call, String hook) {
        return new Patch(owner, method, desc, hit -> (code, element) -> {
            if (element instanceof InvokeInstruction i && i.name().equalsString(call) && i.owner().asInternalName().equals(callOwner)) {
                code.dup2().invokestatic(hooks(owner), hook, i.typeSymbol().insertParameterTypes(0, i.owner().asSymbol()));
                hit.set(true);
            }
            code.with(element);
        });
    }

    private static Patch afterCall(String owner, String method, String desc, String callOwner, String call, String hook) {
        MethodTypeDesc type = MethodTypeDesc.ofDescriptor(desc);
        return new Patch(owner, method, desc, hit -> (code, element) -> {
            code.with(element);
            if (element instanceof InvokeInstruction i && i.name().equalsString(call) && i.owner().asInternalName().equals(callOwner)) {
                everything(code.dup(), type).invokestatic(hooks(owner), hook, type.insertParameterTypes(0, i.typeSymbol().returnType(), ClassDesc.ofInternalName(owner)).changeReturnType(ConstantDescs.CD_void));
                hit.set(true);
            }
        });
    }

    private static Patch beforeReturn(String owner, String method, String desc, String hook, int slot, String kind) {
        return new Patch(owner, method, desc, hit -> (code, element) -> {
            if (element instanceof ReturnInstruction) {
                code.dup().aload(slot).invokestatic(hooks(owner), hook, MethodTypeDesc.of(ConstantDescs.CD_void, MethodTypeDesc.ofDescriptor(desc).returnType(), ClassDesc.ofInternalName(kind)));
                hit.set(true);
            }
            code.with(element);
        });
    }

    private static Patch atStart(String owner, String method, String desc, String hook) {
        return first(owner, method, desc, code -> code.invokestatic(hooks(owner), hook, MethodTypeDesc.ofDescriptor("()V")));
    }

    private static Patch stopIf(String owner, String method, String desc, String hook) {
        MethodTypeDesc type = MethodTypeDesc.ofDescriptor(desc);
        return first(owner, method, desc, code -> {
            code.aload(0);
            for (int i = 0; i < type.parameterCount(); i++) code.loadLocal(TypeKind.from(type.parameterType(i)), code.parameterSlot(i));
            code.invokestatic(hooks(owner), hook, type.insertParameterTypes(0, ClassDesc.ofInternalName(owner)).changeReturnType(ConstantDescs.CD_boolean))
                .ifThen(CodeBuilder::return_);
        });
    }

    private static CodeBuilder everything(CodeBuilder code, MethodTypeDesc type) {
        code.aload(0);
        for (int i = 0; i < type.parameterCount(); i++) code.loadLocal(TypeKind.from(type.parameterType(i)), code.parameterSlot(i));
        return code;
    }

    private static Patch tell(String owner, String method, String desc, String as, String hook) {
        MethodTypeDesc type = MethodTypeDesc.ofDescriptor(desc);
        return first(owner, method, desc, code -> everything(code, type)
            .invokestatic(hooks(owner), hook, type.insertParameterTypes(0, ClassDesc.ofInternalName(as)).changeReturnType(ConstantDescs.CD_void)));
    }

    private static Patch tellAfter(String owner, String method, String desc, String hook) {
        MethodTypeDesc type = MethodTypeDesc.ofDescriptor(desc);
        return new Patch(owner, method, desc, hit -> (code, element) -> {
            if (element instanceof ReturnInstruction) {
                everything(code, type).invokestatic(hooks(owner), hook, type.insertParameterTypes(0, ClassDesc.ofInternalName(owner)));
                hit.set(true);
            }
            code.with(element);
        });
    }

    private static Patch tellReturn(String owner, String method, String desc, String hook) {
        MethodTypeDesc type = MethodTypeDesc.ofDescriptor(desc);
        return new Patch(owner, method, desc, hit -> (code, element) -> {
            if (element instanceof ReturnInstruction) {
                code.dup().iload(code.parameterSlot(1)).invokestatic(hooks(owner), hook, MethodTypeDesc.of(ConstantDescs.CD_void, type.returnType(), type.parameterType(1)));
                hit.set(true);
            }
            code.with(element);
        });
    }

    private static Patch answerIf(String owner, String method, String desc, String hook) {
        MethodTypeDesc type = MethodTypeDesc.ofDescriptor(desc);
        return first(owner, method, desc, code -> everything(code, type)
            .invokestatic(hooks(owner), hook, type.insertParameterTypes(0, ClassDesc.ofInternalName(owner)))
            .dup().ifThen(Opcode.IFNONNULL, CodeBuilder::areturn).pop());
    }

    private static Patch damage(String owner, String method, String desc, String hook) {
        MethodTypeDesc type = MethodTypeDesc.ofDescriptor(desc);
        return first(owner, method, desc, code -> {
            int slot = code.parameterSlot(type.parameterCount() - 1);
            everything(code, type).invokestatic(hooks(owner), hook, type.insertParameterTypes(0, ClassDesc.ofInternalName(owner)).changeReturnType(ConstantDescs.CD_float))
                .fstore(slot).fload(slot).fconst_0().fcmpg().ifThen(Opcode.IFLT, no -> no.invokestatic(hooks(owner), "landed", MethodTypeDesc.ofDescriptor("()Z")).ireturn());
        });
    }

    private static Patch breaks(String owner, String method, String desc, String callOwner, String call, String hook) {
        return new Patch(owner, method, desc, hit -> (code, element) -> {
            if (element instanceof InvokeInstruction i && i.name().equalsString(call) && i.owner().asInternalName().equals(callOwner)) {
                code.invokestatic(hooks(owner), hook, i.typeSymbol().insertParameterTypes(0, i.owner().asSymbol()))
                    .dup().ifThen(Opcode.IFNULL, no -> no.pop().iconst_0().ireturn());
                hit.set(true);
            } else {
                code.with(element);
            }
        });
    }

    private static Patch swapArg(String owner, String method, String desc, String kind, int slot, String type, String hook) {
        return first(owner, method, desc, code -> code.aload(1).aload(slot)
            .invokestatic(hooks(owner), hook, MethodTypeDesc.ofDescriptor("(" + kind + type + ")" + type))
            .astore(slot));
    }

    private static Patch atEnd(String owner, String method, String desc, String hook, String first) {
        return new Patch(owner, method, desc, hit -> (code, element) -> {
            if (element instanceof ReturnInstruction) {
                if (first != null) code.aload(0);
                code.invokestatic(hooks(owner), hook, MethodTypeDesc.ofDescriptor(first != null ? "(L" + first + ";)V" : "()V"));
                hit.set(true);
            }
            code.with(element);
        });
    }

    private static Patch first(String owner, String method, String desc, Consumer<CodeBuilder> add) {
        return new Patch(owner, method, desc, hit -> new CodeTransform() {
            @Override
            public void atStart(CodeBuilder code) {
                add.accept(code);
                hit.set(true);
            }

            @Override
            public void accept(CodeBuilder code, CodeElement element) {
                code.with(element);
            }
        });
    }

    private static Patch swapStore(String owner, String method, String desc, String field, String hook) {
        return new Patch(owner, method, desc, hit -> (code, element) -> {
            if (element instanceof FieldInstruction f && f.opcode() == Opcode.PUTFIELD && f.name().equalsString(field)) {
                code.invokestatic(hooks(owner), hook, MethodTypeDesc.of(f.typeSymbol(), f.typeSymbol()));
                hit.set(true);
            }
            code.with(element);
        });
    }

    private static Patch swapCall(String owner, String method, String desc, String callOwner, String call, String hook) {
        return new Patch(owner, method, desc, hit -> (code, element) -> {
            if (element instanceof InvokeInstruction i && i.name().equalsString(call) && i.owner().asInternalName().equals(callOwner)) {
                boolean still = i.opcode() == Opcode.INVOKESTATIC;
                code.invokestatic(hooks(owner), hook, still ? i.typeSymbol() : i.typeSymbol().insertParameterTypes(0, i.owner().asSymbol()));
                hit.set(true);
            } else {
                code.with(element);
            }
        });
    }

    @Override
    public byte[] transform(ClassLoader loader, String name, Class<?> old, ProtectionDomain domain, byte[] bytes) {
        List<Patch> patches = name == null ? null : PATCHES.get(name);
        if (patches == null) return null;
        for (Patch patch : patches) {
            try {
                bytes = apply(loader, patch, bytes);
            } catch (Throwable error) {
                Log.bad("couldn't patch " + name + (patch.method == null ? "" : "." + patch.method), error);
            }
        }
        return bytes;
    }

    private static byte[] apply(ClassLoader loader, Patch patch, byte[] bytes) {
        ClassFile file = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(
            ClassHierarchyResolver.ofResourceParsing(loader).orElse(ClassHierarchyResolver.defaultResolver()).cached()));
        AtomicBoolean hit = new AtomicBoolean();
        byte[] out = file.transformClass(file.parse(bytes), ClassTransform.transformingMethodBodies(
            m -> patch.method == null || m.methodName().equalsString(patch.method) && m.methodType().equalsString(patch.desc),
            patch.code.apply(hit)));
        if (!hit.get()) throw new IllegalStateException("nothing to patch, this minecraft version isn't supported yet");
        return out;
    }
}
