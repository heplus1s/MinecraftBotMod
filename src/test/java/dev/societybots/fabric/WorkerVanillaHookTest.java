import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AnnotationNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;

/** Offline bytecode contract test for both Fabric namespaces. Does not launch Minecraft or load worlds. */
final class WorkerVanillaHookTest {
    private static final String WORKER = "dev/societybots/militia/LightUnitEntity";
    private static final String MIXINS = "dev/societybots/mixin/";
    private static final String VILLAGER = "net/minecraft/entity/passive/VillagerEntity";
    private static final String MOB = "net/minecraft/entity/mob/MobEntity";

    public static void main(String[] args) throws IOException {
        Path namedGame = Path.of(args[0]);
        Path intermediaryGame = Path.of(args[1]);
        Path hooks = Path.of(args[2]);
        Path namedBot = Path.of(args[3]);
        verifyHooks(namedGame, intermediaryGame, hooks, "LightWorkerVanillaVillager", VILLAGER, "net/minecraft/class_1646", 10);
        verifyHooks(namedGame, intermediaryGame, hooks, "LightWorkerVanillaConversion", MOB, "net/minecraft/class_1308", 1);
        ClassNode worker = clazz(namedBot, WORKER);
        check(worker.superName.equals(VILLAGER), "worker must retain its vanilla VillagerEntity superclass");
        MethodNode bolt = method(worker, "onStruckByLightning");
        check(calls(bolt, "lightningBolt") && calls(bolt, "damage") && !calls(bolt, "onStruckByLightning"),
                "the worker must take real damage without entering the vanilla witch path");
        check(Arrays.stream(bolt.instructions.toArray()).anyMatch(n -> n instanceof LdcInsnNode value && Float.valueOf(5F).equals(value.cst)),
                "retain the worker lightning damage amount");
        check(calls(method(worker, "onDeath"), "queueDeath"), "normal worker death must enqueue remains/bank settlement");
        check(!calls(method(worker, "interactMob"), "interactMob"), "custom worker interaction must not invoke vanilla trading");
        for (String name : List.of("canBreed", "isReadyToBreed")) {
            var ops = Arrays.stream(method(worker, name).instructions.toArray()).mapToInt(n -> n.getOpcode()).filter(n -> n >= 0).toArray();
            check(Arrays.equals(ops, new int[]{Opcodes.ICONST_0, Opcodes.IRETURN}), "worker unexpectedly enables " + name);
        }
        // Zombies must invoke the same guarded convertTo method before creating a replacement.
        var zombie = clazz(namedGame, "net/minecraft/entity/mob/ZombieEntity");
        check(calls(method(zombie, "onKilledOther"), "convertTo"), "vanilla zombie conversion target changed");
        System.out.println("LIGHT_WORKER_VANILLA_HOOKS_PASS (target and callback structure; no runtime transformation test)");
    }

    private static void verifyHooks(Path namedGame, Path intermediaryGame, Path hooks, String simpleName,
                                    String named, String intermediary, int expectedCount) throws IOException {
        ClassNode injected = clazz(hooks, MIXINS + simpleName);
        ClassNode namedTarget = clazz(namedGame, named);
        ClassNode intermediaryTarget = clazz(intermediaryGame, intermediary);
        int count = 0;
        for (MethodNode callback : injected.methods) {
            if (callback.visibleAnnotations == null) continue;
            for (AnnotationNode inject : callback.visibleAnnotations) {
                if (!inject.desc.endsWith("/Inject;")) continue;
                ++count;
                var attrs = attributes(inject);
                var names = (List<?>) attrs.get("method");
                check(names.size() == 2, "expect one alias per namespace: " + callback.name);
                verifyTarget(namedTarget, names.get(0).toString(), callback);
                verifyTarget(intermediaryTarget, names.get(1).toString(), callback);
                check(Boolean.TRUE.equals(attrs.get("cancellable")) && Boolean.FALSE.equals(attrs.get("remap"))
                        && Integer.valueOf(1).equals(attrs.get("require")), "guard must be cancellable and required: " + callback.name);
                var at = ((List<?>) attrs.get("at")).get(0);
                check(at instanceof AnnotationNode a && "HEAD".equals(attributes(a).get("value")), "guard runs too late: " + callback.name);
                long workerChecks = Arrays.stream(callback.instructions.toArray())
                        .filter(insn -> insn instanceof TypeInsnNode test && test.getOpcode() == Opcodes.INSTANCEOF && test.desc.equals(WORKER))
                        .count();
                check(workerChecks == (callback.name.endsWith("noCrossBreeding") ? 2L : 1L),
                        "guard must target workers only: " + callback.name);
                check(calls(callback, "cancel") || calls(callback, "setReturnValue"), "guard never blocks vanilla invocation: " + callback.name);
                if (callback.name.endsWith("noWitchConversion")) {
                    check(calls(callback, "lightningBolt") && calls(callback, "damage"), "fallback must still apply damage");
                }
            }
        }
        check(count == expectedCount, "missing guard: " + simpleName);
    }

    private static Map<String, Object> attributes(AnnotationNode node) {
        var map = new java.util.HashMap<String, Object>();
        for (int i = 0; i < node.values.size(); i += 2) map.put((String) node.values.get(i), node.values.get(i + 1));
        return map;
    }

    private static void verifyTarget(ClassNode target, String alias, MethodNode callback) {
        var candidates = target.methods.stream().filter(m -> alias.contains("(") ? alias.equals(m.name + m.desc) : alias.equals(m.name)).toList();
        check(candidates.size() == 1, "missing or ambiguous injection target " + target.name + "." + alias);
        MethodNode method = candidates.get(0);
        Type[] callbackArgs = Type.getArgumentTypes(callback.desc);
        Type[] targetArgs = Type.getArgumentTypes(method.desc);
        check(callbackArgs.length == targetArgs.length + 1, "wrong callback arity: " + alias);
        for (int i = 0; i < targetArgs.length; ++i)
            check(callbackArgs[i].getSort() == targetArgs[i].getSort(), "wrong callback type: " + alias);
        String callbackInfo = callbackArgs[callbackArgs.length - 1].getInternalName();
        boolean returns = Type.getReturnType(method.desc).getSort() != Type.VOID;
        check(callbackInfo.endsWith(returns ? "/CallbackInfoReturnable" : "/CallbackInfo"), "wrong callback result: " + alias);
    }

    private static ClassNode clazz(Path file, String name) throws IOException {
        ClassReader reader;
        if (Files.isDirectory(file)) {
            reader = new ClassReader(Files.readAllBytes(file.resolve(name + ".class")));
        } else try (var zip = new ZipFile(file.toFile())) {
            var member = zip.getEntry(name + ".class");
            check(member != null, "cannot find class " + name + " in " + file);
            reader = new ClassReader(zip.getInputStream(member));
        }
        var result = new ClassNode();
        reader.accept(result, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        return result;
    }

    private static MethodNode method(ClassNode type, String name) {
        return type.methods.stream().filter(m -> m.name.equals(name)).findFirst().orElseThrow();
    }

    private static boolean calls(MethodNode m, String methodName) {
        return Arrays.stream(m.instructions.toArray()).anyMatch(n -> n instanceof MethodInsnNode x && methodName.equals(x.name));
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
