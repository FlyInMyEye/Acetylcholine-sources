package net.fly.acetylcholine.sources;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;

public class JarRemapper {

    private JarRemapper() {
    }

    public static void remap(Path inputJar, Path outputJar, MojangMappings mappings) throws IOException {
        Files.createDirectories(outputJar.getParent());
        Path tempFile = outputJar.resolveSibling(outputJar.getFileName() + ".tmp");
        try (JarFile jarFile = new JarFile(inputJar.toFile(), false);
             OutputStream outputStream = Files.newOutputStream(tempFile);
             JarOutputStream jarOutputStream = new JarOutputStream(outputStream)) {
            var entries = jarFile.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory()) continue;
                if (name.startsWith("META-INF/") && (name.endsWith(".SF") || name.endsWith(".RSA") || name.endsWith(".DSA") || name.endsWith(".EC")))
                    continue;
                try (InputStream inputStream = jarFile.getInputStream(entry)) {
                    byte[] bytes = inputStream.readAllBytes();
                    if (name.endsWith(".class")) {
                        byte[] remappedBytes = remapClass(bytes, mappings);
                        String className = name.substring(0, name.length() - 6);
                        String remappedName = mappings.mapClass(className) + ".class";
                        jarOutputStream.putNextEntry(new JarEntry(remappedName));
                        jarOutputStream.write(remappedBytes);
                    } else {
                        jarOutputStream.putNextEntry(new JarEntry(name));
                        jarOutputStream.write(bytes);
                    }
                    jarOutputStream.closeEntry();
                }
            }
        }
        Files.move(tempFile, outputJar, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static byte[] remapClass(byte[] input, MojangMappings mappings) {
        ClassReader reader = new ClassReader(input);
        ClassWriter writer = new ClassWriter(0);
        ClassRemapper visitor = new ClassRemapper(writer, new MappingRemapper(mappings));
        reader.accept(visitor, 0);
        return writer.toByteArray();
    }

    private static final class MappingRemapper extends Remapper {
        private final MojangMappings mappings;

        private MappingRemapper(MojangMappings mappings) {
            this.mappings = mappings;
        }

        @Override
        public String map(String internalName) {
            return mappings.mapClass(internalName);
        }

        @Override
        public String mapFieldName(String owner, String name, String descriptor) {
            return mappings.mapField(owner, name);
        }

        @Override
        public String mapMethodName(String owner, String name, String descriptor) {
            return mappings.mapMethod(owner, name, descriptor);
        }
    }
}
