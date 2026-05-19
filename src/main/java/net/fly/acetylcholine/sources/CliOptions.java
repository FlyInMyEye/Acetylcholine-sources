package net.fly.acetylcholine.sources;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public record CliOptions(Path outputRoot, List<String> versions, String side, boolean clean, boolean gitCommit,
                         Path gitWorkTree, boolean methods) {

    public static CliOptions parse(String[] args) {
        Path outputRoot = Path.of("workspace", "versions");
        String side = "client";
        boolean clean = false;
        boolean gitCommit = false;
        boolean methods = false;
        Path gitWorkTree = null;
        List<String> versions = new ArrayList<>();
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--output-root" -> outputRoot = Path.of(requireValue(args, ++i, arg));
                case "--side" -> {
                    side = requireValue(args, ++i, arg).toLowerCase(Locale.ROOT);
                    if (!side.equals("client") && !side.equals("server")) {
                        throw new IllegalArgumentException("--side must be client or server");
                    }
                }
                case "--clean" -> clean = true;
                case "--git-commit" -> gitCommit = true;
                case "--git-work-tree" -> gitWorkTree = Path.of(requireValue(args, ++i, arg));
                case "--methods", "-m" -> methods = true;
                default -> {
                    if (arg.startsWith("--")) {
                        throw new IllegalArgumentException("Unknown option: " + arg);
                    }
                    versions.add(arg);
                }
            }
        }
        if (versions.isEmpty()) {
            throw new IllegalArgumentException("Provide at least one version, for example: 1.20.1 1.20.2");
        }
        return new CliOptions(outputRoot, List.copyOf(versions), side, clean, gitCommit, gitWorkTree, methods);
    }

    private static String requireValue(String[] args, int index, String option) {
        if (index >= args.length) {
            throw new IllegalArgumentException("Missing value for " + option);
        }
        return args[index];
    }
}
