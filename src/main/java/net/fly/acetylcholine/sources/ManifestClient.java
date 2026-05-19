package net.fly.acetylcholine.sources;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record ManifestClient() {

    public static final String VERSION_MANIFEST_URL = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";

    public record DownloadInfo(String url) {
    }

    public record VersionMetadata(String id, String url, JsonObject downloads) {

        public static VersionMetadata load(HttpClient client, String url) throws IOException, InterruptedException {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url)).GET().build();
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() / 100 != 2) {
                throw new IOException("Failed to load version metadata: " + url);
            }
            try (Reader reader = new InputStreamReader(response.body(), StandardCharsets.UTF_8)) {
                JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
                return new VersionMetadata(root.get("id").getAsString(), url, root.getAsJsonObject("downloads"));
            }
        }

        public DownloadInfo download(String side) {
            JsonObject object = requireObject(downloads, side);
            return new DownloadInfo(object.get("url").getAsString());
        }

        public DownloadInfo mappings(String side) {
            String key = side + "_mappings";
            JsonObject object = requireObject(downloads, key);
            return new DownloadInfo(object.get("url").getAsString());
        }

        private static JsonObject requireObject(JsonObject root, String key) {
            JsonObject value = root.getAsJsonObject(key);
            if (value == null) {
                throw new IllegalArgumentException("Missing download entry: " + key);
            }
            return value;
        }
    }

    public record VersionManifest(Map<String, String> versionUrls, List<String> releaseVersions) {

        public static VersionManifest load(HttpClient client) throws IOException, InterruptedException {
            HttpRequest request = HttpRequest.newBuilder(URI.create(VERSION_MANIFEST_URL)).GET().build();
            HttpResponse<InputStream> response = client.send(request, HttpResponse.BodyHandlers.ofInputStream());
            if (response.statusCode() / 100 != 2) {
                throw new IOException("Failed to load version manifest");
            }
            try (Reader reader = new InputStreamReader(response.body(), StandardCharsets.UTF_8)) {
                JsonObject root = JsonParser.parseReader(reader).getAsJsonObject();
                JsonArray versions = root.getAsJsonArray("versions");
                Map<String, String> versionUrls = new LinkedHashMap<>();
                List<String> releases = new ArrayList<>();
                for (JsonElement element : versions) {
                    JsonObject object = element.getAsJsonObject();
                    versionUrls.put(object.get("id").getAsString(), object.get("url").getAsString());
                    if ("release".equals(object.get("type").getAsString())) {
                        releases.add(object.get("id").getAsString());
                    }
                }
                return new VersionManifest(versionUrls, List.copyOf(releases));
            }
        }

        public VersionMetadata resolve(HttpClient client, String version) throws IOException, InterruptedException {
            String url = versionUrls.get(version);
            if (url == null) {
                throw new IllegalArgumentException("Unknown version: " + version);
            }
            return VersionMetadata.load(client, url);
        }
    }
}
