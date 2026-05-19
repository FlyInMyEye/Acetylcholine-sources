package net.fly.acetylcholine.sources;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import org.jetbrains.java.decompiler.main.decompiler.ConsoleDecompiler;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

public final class AcetylcholineSourcesMain {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private AcetylcholineSourcesMain() {
    }

    public static void main(String[] args) throws Exception {
        CliOptions options = CliOptions.parse(args);
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(30)).build();
        ManifestClient.VersionManifest manifest = ManifestClient.VersionManifest.load(client);
        List<String> versions = expandRanges(options.versions(), manifest);
        for (String version : versions) {
            processVersion(client, manifest, options, version);
        }
    }

    private static List<String> expandRanges(List<String> raw, ManifestClient.VersionManifest manifest) {
        List<String> result = new ArrayList<>();
        for (String entry : raw) {
            int hash = entry.indexOf('#');
            if (hash < 0) {
                result.add(entry);
                continue;
            }
            String from = entry.substring(0, hash);
            String to = entry.substring(hash + 1);
            int fromNum = parseVersionNumber(from);
            int toNum = parseVersionNumber(to);
            List<String> range = new ArrayList<>();
            for (String candidate : manifest.releaseVersions()) {
                int c = parseVersionNumber(candidate);
                if (c >= fromNum && c <= toNum) {
                    range.add(candidate);
                }
            }
            range.sort((a, b) -> Integer.compare(parseVersionNumber(a), parseVersionNumber(b)));
            result.addAll(range);
        }
        return result;
    }

    private static int parseVersionNumber(String v) {
        String[] parts = v.split("\\.");
        int major = parts.length > 0 ? Integer.parseInt(parts[0]) : 0;
        int minor = parts.length > 1 ? Integer.parseInt(parts[1]) : 0;
        int patch = parts.length > 2 ? Integer.parseInt(parts[2]) : 0;
        return major * 10000 + minor * 100 + patch;
    }

    private static void processVersion(HttpClient client, ManifestClient.VersionManifest manifest, CliOptions options, String version) throws Exception {
        System.out.println("Processing " + version + " (" + options.side() + ")");
        ManifestClient.VersionMetadata metadata = manifest.resolve(client, version);
        ManifestClient.DownloadInfo gameDownload = metadata.download(options.side());
        ManifestClient.DownloadInfo mappingsDownload = metadata.mappings(options.side());
        boolean gitMode = options.gitCommit();
        Path versionDir = gitMode ? options.gitWorkTree() : options.outputRoot().resolve(version);
        Path downloadsDir = gitMode ? options.gitWorkTree().resolve("downloads") : versionDir.resolve("downloads");
        Path remappedDir = gitMode ? options.gitWorkTree().resolve("remapped") : versionDir.resolve("remapped");
        Path sourceDir = gitMode ? options.gitWorkTree().resolve("src") : versionDir.resolve("src");
        Files.createDirectories(downloadsDir);
        Files.createDirectories(remappedDir);
        Files.createDirectories(sourceDir);
        Path gameJar = downloadsDir.resolve(version + "-" + options.side() + ".jar");
        Path mappingsFile = downloadsDir.resolve(version + "-" + options.side() + "-mappings.txt");
        download(client, gameDownload.url(), gameJar);
        download(client, mappingsDownload.url(), mappingsFile);
        MojangMappings mappings = MojangMappings.parse(mappingsFile);
        Path remappedJar = remappedDir.resolve(version + "-" + options.side() + "-official.jar");
        JarRemapper.remap(gameJar, remappedJar, mappings);
        if (options.clean() || gitMode) {
            deleteRecursively(sourceDir);
            Files.createDirectories(sourceDir);
        }
        if (options.methods()) {
            SignatureGenerator.generate(remappedJar, sourceDir);
        } else {
            decompile(remappedJar, sourceDir);
            stripNonJava(sourceDir);
        }
        Files.writeString(versionDir.resolve("version.json"), GSON.toJson(info(version, options.side(), gameJar, mappingsFile, remappedJar, metadata.url())), StandardCharsets.UTF_8);
        if (gitMode) {
            gitCommit(options.gitWorkTree(), version);
        }
    }
    private static JsonObject info(String version, String side, Path gameJar, Path mappingsFile, Path remappedJar, String manifestUrl) {
        JsonObject info = new JsonObject();
        info.addProperty("version", version);
        info.addProperty("side", side);
        info.addProperty("gameJar", gameJar.toString());
        info.addProperty("mappings", mappingsFile.toString());
        info.addProperty("remappedJar", remappedJar.toString());
        info.addProperty("manifestUrl", manifestUrl);
        return info;
    }
    private static void download(HttpClient client, String url, Path target) throws IOException, InterruptedException {
        if (Files.exists(target) && Files.size(target) > 0L) {
            return;
        }
        Files.createDirectories(target.getParent());
        HttpRequest request = HttpRequest.newBuilder(URI.create(url)).GET().build();
        HttpResponse<Path> response = client.send(request, HttpResponse.BodyHandlers.ofFile(target));
        if (response.statusCode() / 100 != 2) {
            throw new IOException("Download failed for " + url + " with status " + response.statusCode());
        }
    }
    private static void decompile(Path inputJar, Path outputDir) {
        PrintStream originalOut = System.out;
        try {
            System.setOut(new PrintStream(OutputStream.nullOutputStream()));
            ConsoleDecompiler.main(new String[]{"-din=1", "-rbr=1", "-dgs=1", inputJar.toString(), outputDir.toString()});
        } finally {
            System.setOut(originalOut);
        }
    }
    private static void stripNonJava(Path dir) throws IOException {
        try (var stream = Files.walk(dir)) {
            stream.filter(p -> !p.equals(dir) && !Files.isDirectory(p) && !p.toString().endsWith(".java"))
                    .forEach(p -> { try { Files.deleteIfExists(p); } catch (IOException ignored) {} });
        }
    }
    private static void gitCommit(Path gitWorkTree, String version) throws IOException, InterruptedException {
        if (gitWorkTree == null) {
            throw new IllegalArgumentException("--git-commit requires --git-work-tree");
        }
        runGit(gitWorkTree, true, "add", "--", "src/", "version.json");
        runGit(gitWorkTree, false, "commit", "--quiet", "-m", "version " + version);
    }
    private static void runGit(Path gitWorkTree, boolean quiet, String... args) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>();
        command.add("git");
        command.add("-C");
        command.add(gitWorkTree.toString());
        command.addAll(List.of(args));
        ProcessBuilder pb = new ProcessBuilder(command);
        if (quiet) {
            pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        } else {
            pb.inheritIO();
        }
        Process process = pb.start();
        int exit = process.waitFor();
        if (exit != 0) {
            throw new IOException("Git command failed: " + String.join(" ", command));
        }
    }
    private static void deleteRecursively(Path path) throws IOException {
        if (!Files.exists(path)) {
            return;
        }
        try (var stream = Files.walk(path)) {
            stream.sorted((left, right) -> right.getNameCount() - left.getNameCount())
                    .forEach(current -> {
                        try {
                            Files.deleteIfExists(current);
                        } catch (IOException e) {
                            throw new RuntimeException(e);
                        }
                    });
        } catch (RuntimeException e) {
            if (e.getCause() instanceof IOException ioException) {
                throw ioException;
            }
            throw e;
        }
    }
}
