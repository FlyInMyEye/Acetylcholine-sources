package net.fly.acetylcholine.sources;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.FieldVisitor;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

public class SignatureGenerator {

    private SignatureGenerator() {
    }

    public static void generate(Path remappedJar, Path outputDir) throws IOException {
        try (JarFile jar = new JarFile(remappedJar.toFile(), false)) {
            var entries = jar.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                if (!entry.getName().endsWith(".class") || entry.getName().contains("$")) continue;
                try (InputStream in = jar.getInputStream(entry)) {
                    ClassReader reader = new ClassReader(in);
                    StringBuilder sb = new StringBuilder();
                    List<String> methodLines = new ArrayList<>();
                    reader.accept(new ClassVisitor(Opcodes.ASM9) {
                        private String className;

                        @Override
                        public void visit(int version, int access, String name, String signature, String superName, String[] interfaces) {
                            className = name;
                            String pkg = name.contains("/") ? name.substring(0, name.lastIndexOf('/')).replace('/', '.') : "";
                            if (!pkg.isEmpty()) {
                                sb.append("package ").append(pkg).append(";\n\n");
                            }
                            String simpleName = name.substring(name.lastIndexOf('/') + 1);
                            sb.append("public class ").append(simpleName);
                            if (superName != null && !superName.equals("java/lang/Object")) {
                                sb.append(" extends ").append(superName.replace('/', '.'));
                            }
                            sb.append(" {\n");
                        }

                        @Override
                        public FieldVisitor visitField(int access, String name, String descriptor, String signature, Object value) {
                            String javaType = descriptorToJavaType(descriptor);
                            String modifiers = accessString(access);
                            sb.append("    ").append(modifiers).append(javaType).append(" ").append(name).append(";\n");
                            return null;
                        }

                        @Override
                        public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                            if ("<clinit>".equals(name)) return null;
                            if ("<init>".equals(name)) {
                                methodLines.add("    public " + className.substring(className.lastIndexOf('/') + 1) + descriptorToParams(descriptor) + ";");
                                return null;
                            }
                            Type returnType = Type.getReturnType(descriptor);
                            String ret = descriptorToJavaType(returnType.getDescriptor());
                            String modifiers = accessString(access);
                            methodLines.add("    " + modifiers + ret + " " + name + descriptorToParams(descriptor) + ";");
                            return null;
                        }
                    }, 0);
                    String pkgDir = entry.getName().substring(0, entry.getName().lastIndexOf('/'));
                    Path outFile = outputDir.resolve(pkgDir).resolve(entry.getName().substring(entry.getName().lastIndexOf('/') + 1).replace(".class", ".java"));
                    Files.createDirectories(outFile.getParent());
                    for (String line : methodLines) {
                        sb.append(line).append("\n");
                    }
                    sb.append("}\n");
                    Files.writeString(outFile, sb.toString(), StandardCharsets.UTF_8);
                }
            }
        }
    }

    private static String accessString(int access) {
        StringBuilder sb = new StringBuilder();
        if ((access & Opcodes.ACC_PUBLIC) != 0) sb.append("public ");
        else if ((access & Opcodes.ACC_PROTECTED) != 0) sb.append("protected ");
        else if ((access & Opcodes.ACC_PRIVATE) != 0) sb.append("private ");
        if ((access & Opcodes.ACC_STATIC) != 0) sb.append("static ");
        if ((access & Opcodes.ACC_FINAL) != 0) sb.append("final ");
        if ((access & Opcodes.ACC_ABSTRACT) != 0) sb.append("abstract ");
        return sb.toString();
    }

    private static String descriptorToJavaType(String desc) {
        if (desc.isEmpty()) return "void";
        if (desc.startsWith("[")) return descriptorToJavaType(desc.substring(1)) + "[]";
        char ch = desc.charAt(0);
        return switch (ch) {
            case 'V' -> "void";
            case 'Z' -> "boolean";
            case 'B' -> "byte";
            case 'C' -> "char";
            case 'S' -> "short";
            case 'I' -> "int";
            case 'J' -> "long";
            case 'F' -> "float";
            case 'D' -> "double";
            case 'L' -> desc.substring(1, desc.length() - 1).replace('/', '.');
            default -> "Object";
        };
    }

    private static String descriptorToParams(String desc) {
        Type methodType = Type.getMethodType(desc);
        Type[] args = methodType.getArgumentTypes();
        StringBuilder sb = new StringBuilder("(");
        for (int i = 0; i < args.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(descriptorToJavaType(args[i].getDescriptor())).append(" arg").append(i);
        }
        sb.append(")");
        return sb.toString();
    }
}
