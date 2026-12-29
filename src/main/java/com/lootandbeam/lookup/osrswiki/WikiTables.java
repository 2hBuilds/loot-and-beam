package com.lootandbeam.lookup.osrswiki;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.lootandbeam.lookup.utils.Constants;
import com.lootandbeam.store.BeamStore;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.annotation.Nullable;
import lombok.extern.slf4j.Slf4j;
import net.runelite.client.util.Filepath;
import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * The wiki look-ups: the web requests, the data service asked when a page has no tables, and a saved copy
 * of every non-empty answer. A look-up's future fails only when the wiki could not be reached.
 */
@Slf4j
public class WikiTables {
    /** A saved answer and when it was saved. */
    public static final class Copy<T> {
        public final T table;
        public final long savedAt;

        public Copy(T table, long savedAt) {
            this.table = table;
            this.savedAt = savedAt;
        }
    }

    private static final class Page {
        private final String body;
        private final HttpUrl url;

        private Page(String body, HttpUrl url) {
            this.body = body;
            this.url = url;
        }
    }

    private static final String API = "https://oldschool.runescape.wiki/api.php";
    private static final int FORMAT = 1;
    static final int MAX_FILES = 300;

    private final OkHttpClient okHttpClient;
    @Nullable private final Gson gson;
    @Nullable private final BeamStore.Directory directory;

    /** With no directory nothing is saved; with no Gson the data service is not asked either. */
    public WikiTables(OkHttpClient okHttpClient, @Nullable Gson gson, @Nullable BeamStore.Directory directory) {
        this.okHttpClient = okHttpClient;
        this.gson = gson;
        this.directory = directory;
    }

    public CompletableFuture<DropTableSection[]> drops(String monsterName, int monsterId) {
        String url = WikiScraper.getWikiUrlWithId(monsterName, monsterId);
        log.debug("Looking up drops for monster: '{}' (ID: {}) at URL: {}", monsterName, monsterId, url);
        return get(HttpUrl.get(url)).thenComposeAsync(page -> {
            DropTableSection[] found = WikiScraper.parseDropTables(page.body, monsterName, monsterId);
            List<String> path = page.url.pathSegments();
            if (found.length > 0 || page.body.isEmpty() || path.size() < 2 || !path.get(0).equals("w")
                    || path.get(1).startsWith("Special:")) {
                return CompletableFuture.completedFuture(found);
            }
            String title = String.join("/", path.subList(1, path.size())).replace('_', ' ');
            return backup("'page_name','drop_json').where('page_name'," + quote(title), this::sections, found);
        }).thenApplyAsync(found -> save(file("m", monsterName, monsterId), found));
    }

    public CompletableFuture<DropSource.Table> sources(String itemName) {
        return get(HttpUrl.get(WikiScraper.getItemWikiUrl(itemName))).thenComposeAsync(page -> {
            DropSource.Table found = WikiScraper.parseItemSources(page.body, itemName);
            if (found.getSources().length > 0 || page.body.isEmpty()) {
                return CompletableFuture.completedFuture(found);
            }
            return backup("'page_name','page_name_sub','drop_json').where('item_name'," + quote(itemName.trim()),
                    rows -> new DropSource.Table(sourcesOf(rows), null, found.getImageUrl()), found);
        }).thenApplyAsync(found -> save(file("i", itemName, -1), found));
    }

    public CompletableFuture<Copy<DropTableSection[]>> savedDrops(String monsterName, int monsterId) {
        return saved(file("m", monsterName, monsterId), DropTableSection[].class);
    }

    public CompletableFuture<Copy<DropSource.Table>> savedSources(String itemName) {
        return saved(file("i", itemName, -1), DropSource.Table.class);
    }

    /** Whether two answers read the same, so that nothing on screen needs to change. */
    public boolean same(Object shown, Object answer) {
        return gson != null && gson.toJson(shown).equals(gson.toJson(answer));
    }

    public static boolean isEmpty(@Nullable Object table) {
        if (table instanceof DropTableSection[]) {
            return ((DropTableSection[]) table).length == 0;
        }
        return table == null || ((DropSource.Table) table).getSources().length == 0;
    }

    // ---------------------------------------------------------------- the web

    private CompletableFuture<Page> get(HttpUrl url) {
        CompletableFuture<Page> future = new CompletableFuture<>();
        Request request = new Request.Builder().url(url).header("User-Agent", Constants.USER_AGENT).build();
        okHttpClient.newCall(request).enqueue(new Callback() {
            @Override public void onFailure(Call call, IOException ex) {
                log.warn("HTTP call failed for URL '{}': {}", url, ex.getMessage());
                future.completeExceptionally(ex);
            }

            @Override public void onResponse(Call call, Response response) {
                try (ResponseBody body = response.body()) {
                    int code = response.code();
                    if (code == 429 || code >= 500) {
                        future.completeExceptionally(new IOException("HTTP " + code));
                        return;
                    }
                    // Any other refusal is a page with nothing on it.
                    future.complete(new Page(response.isSuccessful() ? body.string() : "",
                            response.request().url()));
                } catch (Throwable t) {
                    log.warn("Failed to read the response for URL '{}'", url, t);
                    future.completeExceptionally(t);
                }
            }
        });
        return future;
    }

    // ---------------------------------------------------------------- the data service

    /** Answers {@code none} for any failure and for no rows. */
    private <T> CompletableFuture<T> backup(String query, Function<List<JsonObject>, T> read, T none) {
        if (gson == null) {
            return CompletableFuture.completedFuture(none);
        }
        HttpUrl url = HttpUrl.get(API).newBuilder()
                .addQueryParameter("action", "bucket")
                .addQueryParameter("format", "json")
                .addQueryParameter("query", "bucket('dropsline').select(" + query + ").limit(1000).run()")
                .build();
        return get(url).thenApplyAsync(page -> {
            List<JsonObject> rows = new ArrayList<>();
            for (JsonElement row : gson.fromJson(page.body, JsonObject.class).getAsJsonArray("bucket")) {
                rows.add(gson.fromJson(row.getAsJsonObject().get("drop_json").getAsString(), JsonObject.class));
            }
            return rows.isEmpty() ? none : read.apply(rows);
        }).exceptionally(ex -> {
            log.debug("The wiki data service gave no drops", ex);
            return none;
        });
    }

    private static String quote(String name) {
        return "'" + name.replace("\\", "\\\\").replace("'", "\\'") + "'";
    }

    /** One field as plain text; no angle brackets, so Swing never reads it as markup. */
    private static String text(JsonObject row, String field) {
        JsonElement value = row.get(field);
        return value == null ? "" : value.getAsString().replace("<", "").replace(">", "").trim();
    }

    private DropTableSection[] sections(List<JsonObject> rows) {
        List<WikiItem> items = new ArrayList<>();
        for (JsonObject row : rows) {
            String name = text(row, "Dropped item").split("#", 2)[0];
            if (!name.isEmpty()) {
                items.add(WikiScraper.parseRow(new String[]{WikiScraper.getItemImageUrl(name), name,
                        text(row, "Drop Quantity"), text(row, "Rarity"), null, null}));
            }
        }
        LinkedHashMap<String, WikiItem[]> table = new LinkedHashMap<>();
        table.put("Drops", items.toArray(new WikiItem[0]));
        return items.isEmpty() ? new DropTableSection[0]
                : new DropTableSection[]{new DropTableSection("Drops", table)};
    }

    private static DropSource[] sourcesOf(List<JsonObject> rows) {
        List<DropSource> sources = new ArrayList<>();
        for (JsonObject row : rows) {
            String[] from = text(row, "Dropped from").split("#", 2);
            if (!from[0].isEmpty()) {
                WikiItem parsed = WikiScraper.parseRow(new String[]{"", from[0], text(row, "Drop Quantity"),
                        text(row, "Rarity"), null, null});
                DropSource source = new DropSource(from[0], from.length > 1 ? from[1] : "", text(row, "Drop level"),
                        parsed.getQuantityStr(), parsed.getRarityStr(), parsed.getRarity());
                source.setNote(parsed.getNote());
                sources.add(source);
            }
        }
        return sources.toArray(new DropSource[0]);
    }

    // ---------------------------------------------------------------- the saved copies

    static String file(String kind, String name, int id) {
        String key = name.trim().toLowerCase(Locale.ROOT);
        String slug = key.replaceAll("[^a-z0-9]+", "-");
        // The hash keeps "Antidote+(4)" and "Antidote++(4)" apart.
        return kind + "-" + slug.substring(0, Math.min(slug.length(), 60)) + "-" + Integer.toHexString(key.hashCode())
                + (id < 0 ? "" : "-" + id) + ".json";
    }

    private <T> CompletableFuture<Copy<T>> saved(String name, Class<T> type) {
        if (gson == null || directory == null) {
            return CompletableFuture.completedFuture(null);
        }
        return CompletableFuture.supplyAsync(() -> {
            try {
                Filepath file = directory.get().joinSegment("wiki").joinSegment(name);
                if (!file.exists()) {
                    return null;
                }
                try (Reader in = file.openBufferedReader()) {
                    JsonObject json = gson.fromJson(in, JsonObject.class);
                    T table = gson.fromJson(json.get("table"), type);
                    return json.get("format").getAsInt() != FORMAT || isEmpty(table) ? null
                            : new Copy<>(table, json.get("saved").getAsLong());
                }
            } catch (IOException | RuntimeException e) {
                log.debug("Ignoring the saved copy {}", name, e);
                return null;
            }
        });
    }

    private <T> T save(String name, T table) {
        if (gson == null || directory == null || isEmpty(table)) {
            return table;
        }
        try {
            Filepath folder = directory.get().joinSegment("wiki");
            folder.createDirectories();
            JsonObject json = new JsonObject();
            json.addProperty("format", FORMAT);
            json.addProperty("saved", System.currentTimeMillis());
            json.add("table", gson.toJsonTree(table));
            Filepath tmp = folder.joinSegment(name + "." + System.nanoTime() + ".tmp");
            try (Writer out = tmp.openWriter()) {
                gson.toJson(json, out);
            }
            tmp.moveTo(folder.joinSegment(name), StandardCopyOption.REPLACE_EXISTING);
            prune(folder);
        } catch (IOException | RuntimeException e) {
            log.debug("Could not save a copy as {}", name, e);
        }
        return table;
    }

    private static void prune(Filepath folder) throws IOException {
        List<Filepath> files;
        try (Stream<Filepath> walk = folder.walk(1)) {
            files = walk.filter(Filepath::isFile).collect(Collectors.toList());
        }
        if (files.size() <= MAX_FILES) {
            return;
        }
        files.sort(Comparator.comparingLong(WikiTables::modified));
        for (Filepath old : files.subList(0, files.size() - MAX_FILES)) {
            old.deleteIfExists();
        }
    }

    private static long modified(Filepath file) {
        try {
            return file.getLastModifiedTime().toMillis();
        } catch (IOException e) {
            return 0;
        }
    }
}
