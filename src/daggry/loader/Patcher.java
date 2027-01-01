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

    private record Patch(String owner, String method, String desc, Function<AtomicBoolean, CodeTransform> code) {}

    private static final Map<String, List<Patch>> PATCHES = List.of(
        atStart("net/minecraft/client/Minecraft", "onGameLoadFinished", "(Lnet/minecraft/client/GameLoadCookie;)V", "started"),
        swapCall("net/minecraft/server/level/ServerPlayerGameMode", "destroyBlock", "(Lnet/minecraft/core/BlockPos;)Z",
            "net/minecraft/world/level/block/Block", "playerWillDestroy", "blockBreak"),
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
        atEnd("net/minecraft/server/MinecraftServer", "stopServer", "()V", "worldClosed", null),
        atEnd("net/minecraft/commands/Commands", "registerVanillaCommands",
            "(Lcom/mojang/brigadier/CommandDispatcher;Lnet/minecraft/commands/Commands$CommandSelection;Lnet/minecraft/commands/CommandBuildContext;)V",
            "commands", "com/mojang/brigadier/CommandDispatcher")
    ).stream().collect(Collectors.groupingBy(Patch::owner));

    private static Patch atStart(String owner, String method, String desc, String hook) {
        return first(owner, method, desc, code -> code.invokestatic(HOOKS, hook, MethodTypeDesc.ofDescriptor("()V")));
    }

    private static Patch stopIf(String owner, String method, String desc, String hook) {
        MethodTypeDesc type = MethodTypeDesc.ofDescriptor(desc);
        return first(owner, method, desc, code -> {
            code.aload(0);
            for (int i = 0; i < type.parameterCount(); i++) code.loadLocal(TypeKind.from(type.parameterType(i)), code.parameterSlot(i));
            code.invokestatic(HOOKS, hook, type.insertParameterTypes(0, ClassDesc.ofInternalName(owner)).changeReturnType(ConstantDescs.CD_boolean))
                .ifThen(CodeBuilder::return_);
        });
    }

    private static Patch swapArg(String owner, String method, String desc, String kind, int slot, String type, String hook) {
        return first(owner, method, desc, code -> code.aload(1).aload(slot)
            .invokestatic(HOOKS, hook, MethodTypeDesc.ofDescriptor("(" + kind + type + ")" + type))
            .astore(slot));
    }

    private static Patch atEnd(String owner, String method, String desc, String hook, String first) {
        return new Patch(owner, method, desc, hit -> (code, element) -> {
            if (element instanceof ReturnInstruction) {
                if (first != null) code.aload(0);
                code.invokestatic(HOOKS, hook, MethodTypeDesc.ofDescriptor(first != null ? "(L" + first + ";)V" : "()V"));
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
                code.invokestatic(HOOKS, hook, MethodTypeDesc.of(f.typeSymbol(), f.typeSymbol()));
                hit.set(true);
            }
            code.with(element);
        });
    }

    private static Patch swapCall(String owner, String method, String desc, String callOwner, String call, String hook) {
        return new Patch(owner, method, desc, hit -> (code, element) -> {
            if (element instanceof InvokeInstruction i && i.name().equalsString(call) && i.owner().asInternalName().equals(callOwner)) {
                boolean still = i.opcode() == Opcode.INVOKESTATIC;
                code.invokestatic(HOOKS, hook, still ? i.typeSymbol() : i.typeSymbol().insertParameterTypes(0, i.owner().asSymbol()));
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
                Log.bad("couldn't patch " + name + "." + patch.method, error);
            }
        }
        return bytes;
    }

    private static byte[] apply(ClassLoader loader, Patch patch, byte[] bytes) {
        ClassFile file = ClassFile.of(ClassFile.ClassHierarchyResolverOption.of(
            ClassHierarchyResolver.ofResourceParsing(loader).orElse(ClassHierarchyResolver.defaultResolver()).cached()));
        AtomicBoolean hit = new AtomicBoolean();
        byte[] out = file.transformClass(file.parse(bytes), ClassTransform.transformingMethodBodies(
            m -> m.methodName().equalsString(patch.method) && m.methodType().equalsString(patch.desc),
            patch.code.apply(hit)));
        if (!hit.get()) throw new IllegalStateException("nothing to patch, this minecraft version isn't supported yet");
        return out;
    }
}
