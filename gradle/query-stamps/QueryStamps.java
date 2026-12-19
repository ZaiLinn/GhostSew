package io.github.nexalloy.build;

import org.objectweb.asm.*;
import org.objectweb.asm.tree.*;

import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.jar.JarFile;

/** Build-only analysis of Kotlin query definitions, including lambda bodies and helper calls. */
public final class QueryStamps {
    private static final String ROOT = "io/github/nexalloy/";
    private static final String FP = ROOT + "morphe/Fingerprint";
    private static final String FUNCTION = "Lkotlin/jvm/functions/Function1;";
    private final Map<String, ClassNode> classes = new HashMap<>();
    private final Map<String, byte[]> hashes = new HashMap<>();
    private final Map<String, Set<String>> edges = new HashMap<>();
    private final Map<String, String> queries = new TreeMap<>();

    private static boolean included(String name) {
        if (!name.startsWith(ROOT)) return false;
        String path = name.substring(ROOT.length());
        // Shared resolver code is covered by the engine stamp.
        return path.startsWith("revanced/") || path.startsWith("common/") ||
                (path.startsWith("morphe/") && path.indexOf('/', 7) >= 0);
    }

    private void read(byte[] data) {
        ClassReader reader = new ClassReader(data);
        if (!included(reader.getClassName())) return;
        ClassNode node = new ClassNode();
        reader.accept(node, ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);
        classes.put(node.name, node);
    }

    private void load(Path input) throws IOException {
        if (Files.isDirectory(input)) {
            Path root = input.resolve(ROOT);
            if (!Files.isDirectory(root)) return;
            try (var paths = Files.walk(root)) {
                for (Path path : paths.filter(p -> p.toString().endsWith(".class")).toList())
                    read(Files.readAllBytes(path));
            }
        } else try (JarFile jar = new JarFile(input.toFile())) {
            for (var entry : Collections.list(jar.entries())) {
                if (entry.getName().startsWith(ROOT) && entry.getName().endsWith(".class"))
                    try (var stream = jar.getInputStream(entry)) { read(stream.readAllBytes()); }
            }
        }
    }

    private boolean fingerprint(ClassNode node) {
        for (; node != null; node = classes.get(node.superName))
            if (FP.equals(node.superName)) return true;
        return false;
    }

    // Kotlin file facades hold many independent queries. Follow just the accessed member.
    private static String member(String owner, String name, String desc) {
        return owner.endsWith("Kt") ? owner + "#" + name + desc : owner;
    }

    private void link(String from, String to) {
        if (included(to) && !from.equals(to))
            edges.computeIfAbsent(from, ignored -> new HashSet<>()).add(to);
    }

    private void references(String from, AbstractInsnNode insn) {
        if (insn instanceof MethodInsnNode m) link(from, member(m.owner, m.name, m.desc));
        if (insn instanceof FieldInsnNode f) link(from, member(f.owner, f.name, f.desc));
        if (insn instanceof TypeInsnNode t) link(from, t.desc);
        if (insn instanceof LdcInsnNode l && l.cst instanceof Type t && t.getSort() == Type.OBJECT)
            link(from, t.getInternalName());
        if (insn instanceof InvokeDynamicInsnNode indy)
            for (Object arg : indy.bsmArgs)
                if (arg instanceof Handle h) link(from, member(h.getOwner(), h.getName(), h.getDesc()));
    }

    private void index(ClassNode node) throws Exception {
        String owner = node.name;
        if (fingerprint(node)) queries.put(owner, owner);
        if (!owner.endsWith("Kt")) {
            ClassWriter writer = new ClassWriter(0);
            node.accept(writer);
            hashes.put(owner, digest(writer.toByteArray()));
            link(owner, node.superName);
            for (String iface : node.interfaces) link(owner, iface);
            for (MethodNode method : node.methods)
                for (var instruction : method.instructions) references(owner, instruction);
            return;
        }
        for (MethodNode method : node.methods) {
            String key = member(owner, method.name, method.desc);
            ClassWriter writer = new ClassWriter(0);
            writer.visit(Opcodes.V17, Opcodes.ACC_PUBLIC, owner, null, "java/lang/Object", null);
            method.accept(writer);
            hashes.put(key, digest(writer.toByteArray()));
            for (var instruction : method.instructions) {
                if (instruction instanceof FieldInsnNode field && field.getOpcode() == Opcodes.PUTSTATIC &&
                        owner.equals(field.owner) && method.name.equals("<clinit>")) {
                    String target = member(owner, field.name, field.desc);
                    var call = field.getPrevious();
                    // A direct finder is a non-capturing lambda passed to an identity wrapper.
                    // Unrecognized initializers depend conservatively on the whole initializer.
                    if (FUNCTION.equals(field.desc) && call instanceof MethodInsnNode factory &&
                            factory.owner.equals(FP + "CompatKt") && factory.name.startsWith("find") &&
                            factory.name.endsWith("Direct") &&
                            call.getPrevious() instanceof InvokeDynamicInsnNode indy &&
                            indy.desc.equals("()" + FUNCTION)) {
                        hashes.put(target, digest(factory.name.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
                        references(target, indy);
                        continue;
                    }
                    link(target, key);
                }
                references(key, instruction);
            }
        }
        for (FieldNode f : node.fields) {
            if (FUNCTION.equals(f.desc) && f.signature != null && f.signature.contains("org/luckypray/dexkit/"))
                queries.put(owner + "#" + f.name, member(owner, f.name, f.desc));
        }
    }

    private static byte[] digest(byte[] input) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(input);
    }

    private String stamp(String root) throws Exception {
        // Include the entire reachable set once, even for mutually recursive helpers.
        var pending = new ArrayDeque<String>();
        var seen = new TreeSet<String>();
        pending.add(root);
        while (!pending.isEmpty()) {
            String next = pending.removeFirst();
            if (seen.add(next)) pending.addAll(edges.getOrDefault(next, Set.of()));
        }
        var hash = MessageDigest.getInstance("SHA-256");
        for (String key : seen) {
            hash.update(key.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            hash.update((byte) 0);
            hash.update(hashes.getOrDefault(key, new byte[0]));
        }
        return HexFormat.of().formatHex(hash.digest(), 0, 16);
    }

    public static void main(String[] args) throws Exception {
        var graph = new QueryStamps();
        for (int i = 1; i < args.length; i++) graph.load(Path.of(args[i]));
        for (ClassNode node : graph.classes.values()) graph.index(node);
        if (graph.queries.isEmpty()) throw new IllegalStateException("No compiled query definitions");
        Path file = Path.of(args[0], "nexalloy-query-stamps.txt");
        Files.createDirectories(file.getParent());
        try (var out = Files.newBufferedWriter(file)) {
            for (var entry : graph.queries.entrySet()) {
                // Unrecognized field layouts cannot authorize reuse across builds.
                if (!graph.hashes.containsKey(entry.getValue()) && !graph.edges.containsKey(entry.getValue()))
                    continue;
                out.write(entry.getKey().replace('/', '.') + "\t" + graph.stamp(entry.getValue()));
                out.newLine();
            }
        }
    }
}
