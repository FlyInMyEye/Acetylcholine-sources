package net.fly.acetylcholine.sources;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class MojangMappings {

    private final Map<String, String> obfuscatedToOfficialClasses;
    private final Map<String, String> officialToObfuscatedClasses;
    private final Map<String, Map<String, String>> fieldMappings;
    private final Map<String, Map<String, String>> methodMappings;

    private MojangMappings(Map<String, String> obfuscatedToOfficialClasses,
                           Map<String, String> officialToObfuscatedClasses,
                           Map<String, Map<String, String>> fieldMappings,
                           Map<String, Map<String, String>> methodMappings) {
        this.obfuscatedToOfficialClasses = obfuscatedToOfficialClasses;
        this.officialToObfuscatedClasses = officialToObfuscatedClasses;
        this.fieldMappings = fieldMappings;
        this.methodMappings = methodMappings;
    }

    public static MojangMappings parse(Path path) throws IOException {
        Map<String, String> obfuscatedToOfficialClasses = new HashMap<>();
        Map<String, String> officialToObfuscatedClasses = new HashMap<>();
        Map<String, Map<String, String>> fieldMappings = new HashMap<>();
        Map<String, Map<String, String>> methodMappings = new HashMap<>();
        String currentOfficial = null;
        String currentObfuscated = null;
        for (String rawLine : Files.readAllLines(path, StandardCharsets.UTF_8)) {
            if (rawLine.isBlank() || rawLine.startsWith("#")) {
                continue;
            }
            if (!Character.isWhitespace(rawLine.charAt(0))) {
                int arrow = rawLine.indexOf(" -> ");
                if (arrow < 0 || !rawLine.endsWith(":")) {
                    continue;
                }
                currentOfficial = rawLine.substring(0, arrow).trim().replace('.', '/');
                currentObfuscated = rawLine.substring(arrow + 4, rawLine.length() - 1).trim().replace('.', '/');
                obfuscatedToOfficialClasses.put(currentObfuscated, currentOfficial);
                officialToObfuscatedClasses.put(currentOfficial, currentObfuscated);
                continue;
            }
            if (currentOfficial == null || currentObfuscated == null) {
                continue;
            }
            String line = stripLineNumbers(rawLine.trim());
            int arrow = line.indexOf(" -> ");
            if (arrow < 0) {
                continue;
            }
            String left = line.substring(0, arrow).trim();
            String obfuscatedName = line.substring(arrow + 4).trim();
            if (left.contains("(")) {
                MethodSignature signature = MethodSignature.parse(left);
                String descriptor = signature.descriptor(officialToObfuscatedClasses);
                methodMappings
                        .computeIfAbsent(currentObfuscated, ignored -> new HashMap<>())
                        .put(obfuscatedName + descriptor, signature.name());
            } else {
                int nameStart = left.lastIndexOf(' ');
                if (nameStart < 0) {
                    continue;
                }
                String officialName = left.substring(nameStart + 1);
                fieldMappings
                        .computeIfAbsent(currentObfuscated, ignored -> new HashMap<>())
                        .put(obfuscatedName, officialName);
            }
        }
        return new MojangMappings(obfuscatedToOfficialClasses, officialToObfuscatedClasses, fieldMappings, methodMappings);
    }

    public String mapClass(String internalName) {
        return obfuscatedToOfficialClasses.getOrDefault(internalName, internalName);
    }

    public String mapField(String owner, String name) {
        Map<String, String> byOwner = fieldMappings.get(owner);
        if (byOwner == null) {
            return name;
        }
        return byOwner.getOrDefault(name, name);
    }

    public String mapMethod(String owner, String name, String descriptor) {
        Map<String, String> byOwner = methodMappings.get(owner);
        if (byOwner == null) {
            return name;
        }
        return byOwner.getOrDefault(name + descriptor, name);
    }

    private static String stripLineNumbers(String line) {
        int firstColon = line.indexOf(':');
        if (firstColon < 0) {
            return line;
        }
        int secondColon = line.indexOf(':', firstColon + 1);
        if (firstColon == 0 || secondColon < 0) {
            return line;
        }
        for (int i = 0; i < secondColon; i++) {
            char ch = line.charAt(i);
            if (ch != ':' && !Character.isDigit(ch)) {
                return line;
            }
        }
        return line.substring(secondColon + 1).trim();
    }

    record MethodSignature(String returnType, String name, List<String> parameterTypes) {

        public static MethodSignature parse(String line) {
            int openParen = line.indexOf('(');
            int closeParen = line.lastIndexOf(')');
            int nameStart = line.lastIndexOf(' ', openParen);
            if (openParen < 0 || closeParen < 0 || nameStart < 0) {
                throw new IllegalArgumentException("Invalid method mapping line: " + line);
            }
            String returnType = line.substring(0, nameStart).trim();
            String name = line.substring(nameStart + 1, openParen).trim();
            String params = line.substring(openParen + 1, closeParen).trim();
            List<String> parameterTypes = splitTypes(params);
            return new MethodSignature(returnType, name, parameterTypes);
        }

        public String descriptor(Map<String, String> officialToObfuscatedClasses) {
            StringBuilder builder = new StringBuilder();
            builder.append('(');
            for (String parameterType : parameterTypes) {
                builder.append(toDescriptor(parameterType, officialToObfuscatedClasses));
            }
            builder.append(')');
            builder.append(toDescriptor(returnType, officialToObfuscatedClasses));
            return builder.toString();
        }

        private static List<String> splitTypes(String params) {
            if (params.isEmpty()) {
                return List.of();
            }
            List<String> result = new ArrayList<>();
            StringBuilder current = new StringBuilder();
            int depth = 0;
            for (int i = 0; i < params.length(); i++) {
                char ch = params.charAt(i);
                if (ch == '<') {
                    depth++;
                } else if (ch == '>') {
                    depth--;
                } else if (ch == ',' && depth == 0) {
                    result.add(current.toString().trim());
                    current.setLength(0);
                    continue;
                }
                current.append(ch);
            }
            if (!current.isEmpty()) {
                result.add(current.toString().trim());
            }
            return result;
        }

        private static String toDescriptor(String javaType, Map<String, String> officialToObfuscatedClasses) {
            String normalized = stripGenerics(javaType);
            int dimensions = 0;
            while (normalized.endsWith("[]")) {
                dimensions++;
                normalized = normalized.substring(0, normalized.length() - 2);
            }
            StringBuilder builder = new StringBuilder();
            builder.append("[".repeat(dimensions));
            builder.append(baseDescriptor(normalized, officialToObfuscatedClasses));
            return builder.toString();
        }

        private static String baseDescriptor(String javaType, Map<String, String> officialToObfuscatedClasses) {
            return switch (javaType) {
                case "void" -> "V";
                case "boolean" -> "Z";
                case "byte" -> "B";
                case "char" -> "C";
                case "short" -> "S";
                case "int" -> "I";
                case "long" -> "J";
                case "float" -> "F";
                case "double" -> "D";
                default -> {
                    String officialInternal = javaType.replace('.', '/');
                    String obfuscatedInternal = officialToObfuscatedClasses.getOrDefault(officialInternal, officialInternal);
                    yield "L" + obfuscatedInternal + ";";
                }
            };
        }

        private static String stripGenerics(String value) {
            StringBuilder builder = new StringBuilder(value.length());
            int depth = 0;
            for (int i = 0; i < value.length(); i++) {
                char ch = value.charAt(i);
                if (ch == '<') {
                    depth++;
                    continue;
                }
                if (ch == '>') {
                    depth--;
                    continue;
                }
                if (depth == 0) {
                    builder.append(ch);
                }
            }
            return builder.toString().trim();
        }
    }
}
