package net.ledok.eden_ld.hub.wardrobe;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The wardrobe folder's files: player file format, missing and broken files, whole writes, the layout, rules. */
class WardrobeFilesTest {

    private static final UUID PLAYER = UUID.fromString("0f3c1a2b-0000-4000-8000-000000000001");

    @TempDir
    Path server;

    @Test
    void roundTripKeepsEveryBlock() {
        PlayerWardrobe wardrobe = new PlayerWardrobe();
        wardrobe.setName("Le_Dok");
        assertTrue(wardrobe.themes().setOwned("eden_ld:dark", true));
        assertFalse(wardrobe.themes().setOwned("eden_ld:dark", true));
        assertTrue(wardrobe.themes().select("eden_ld:dark"));
        wardrobe.backgrounds().setOwned("eden_ld:aurora", true);
        wardrobe.backgrounds().setOwned("eden_ld:ember", true);
        wardrobe.backgrounds().select("eden_ld:aurora");
        wardrobe.titles().setOwned("beta_autumn_2026", true);
        wardrobe.titles().setOwned("base_contest_autumn_2026_1", true);
        wardrobe.titles().setActive("base_contest_autumn_2026_1");
        wardrobe.titles().passive().add("beta_autumn_2026");

        PlayerWardrobe read = PlayerWardrobe.parse(wardrobe.toJson());

        assertEquals("Le_Dok", read.name());
        assertEquals(List.of("eden_ld:dark"), List.copyOf(read.themes().owned()));
        assertEquals("eden_ld:dark", read.themes().selected());
        assertEquals(List.of("eden_ld:aurora", "eden_ld:ember"), List.copyOf(read.backgrounds().owned()));
        assertEquals("eden_ld:aurora", read.backgrounds().selected());
        assertEquals(List.of("beta_autumn_2026", "base_contest_autumn_2026_1"), List.copyOf(read.titles().owned()));
        assertEquals("base_contest_autumn_2026_1", read.titles().active());
        assertEquals(List.of("beta_autumn_2026"), List.copyOf(read.titles().passive()));
        assertEquals(wardrobe.toJson(), read.toJson());
    }

    @Test
    void unknownBlocksAndKeysSurviveARewrite() {
        String json = """
                {
                  "name": "Serv",
                  "badges": { "owned": ["eden_ld:founder"], "shown": "eden_ld:founder" },
                  "themes": { "owned": ["eden_ld:dark"], "selected": "", "favorite": "eden_ld:dark" },
                  "note": 7
                }
                """;
        PlayerWardrobe wardrobe = PlayerWardrobe.parse(json);
        wardrobe.themes().setOwned("eden_ld:stone_tablet", true);

        PlayerWardrobe again = PlayerWardrobe.parse(wardrobe.toJson());

        assertEquals(java.util.Set.of("badges", "note"), again.otherBlocks());
        String written = again.toJson();
        assertTrue(written.contains("\"eden_ld:founder\""), written);
        assertTrue(written.contains("\"favorite\": \"eden_ld:dark\""), written);
        assertTrue(written.contains("\"note\": 7"), written);
        assertEquals(List.of("eden_ld:dark", "eden_ld:stone_tablet"), List.copyOf(again.themes().owned()));
    }

    @Test
    void missingFileIsDefaults() {
        WardrobeFiles.Result result = WardrobeFiles.readPlayer(WardrobeFiles.playerFile(server, PLAYER));

        assertEquals(WardrobeFiles.Status.MISSING, result.status());
        assertTrue(result.data().themes().owned().isEmpty());
        assertEquals("", result.data().backgrounds().selected());
        assertEquals("", result.data().titles().active());
    }

    @Test
    void brokenFileIsRenamedAsItIsAndANewWriteLeavesItAlone() throws IOException {
        WardrobeFiles.prepare(server, true);
        Path file = WardrobeFiles.playerFile(server, PLAYER);
        String bad = "{ \"themes\": { \"owned\": [\"eden_ld:dark\" ";
        Files.writeString(file, bad);

        WardrobeFiles.Result result = WardrobeFiles.readPlayer(file);

        assertEquals(WardrobeFiles.Status.BROKEN, result.status());
        assertNotNull(result.error());
        assertTrue(result.data().themes().owned().isEmpty());
        assertFalse(Files.exists(file));
        Path broken = result.brokenCopy();
        assertNotNull(broken);
        assertTrue(broken.getFileName().toString().startsWith(PLAYER + ".json.broken-"));
        assertEquals(bad, Files.readString(broken));

        // Even if something wrote the player's file afterwards, the kept copy is untouched.
        WardrobeFiles.write(file, new PlayerWardrobe().toJson());
        assertEquals(bad, Files.readString(broken));
    }

    @Test
    void wrongShapesCountAsBroken() throws IOException {
        Path file = server.resolve("shape.json");
        for (String bad : List.of("[]", "{\"themes\": 5}", "{\"titles\": {\"owned\": \"x\"}}", "")) {
            Files.writeString(file, bad);
            WardrobeFiles.Result result = WardrobeFiles.readPlayer(file);
            assertEquals(WardrobeFiles.Status.BROKEN, result.status(), bad);
            assertNotNull(result.brokenCopy());
            Files.delete(result.brokenCopy());
        }
    }

    @Test
    void writeReplacesTheFileWholeAndLeavesNoTemps() throws IOException {
        Path file = server.resolve("players").resolve(PLAYER + ".json");
        WardrobeFiles.write(file, "old");
        WardrobeFiles.write(file, "new");

        assertEquals("new", Files.readString(file));
        assertEquals(List.of(file.getFileName().toString()), names(file.getParent()));
    }

    @Test
    void prepareMakesTheLayoutClearsTempsAndKeepsTheReadme() throws IOException {
        Path root = WardrobeFiles.resolveFolder(server, null);
        assertEquals(server.resolve(WardrobeFiles.DEFAULT_FOLDER).toAbsolutePath().normalize(), root);

        assertTrue(WardrobeFiles.prepare(root, true));
        for (String folder : List.of("players", "themes", "backgrounds", "titles", "grants", "grants/done")) {
            assertTrue(Files.isDirectory(root.resolve(folder)), folder);
        }
        assertTrue(Files.readString(root.resolve("README.txt")).contains("Eden_LD wardrobe folder"));

        Files.writeString(root.resolve("README.txt"), "staff notes");
        Path leftover = root.resolve("players").resolve(PLAYER + ".json.3.tmp");
        Files.writeString(leftover, "half");
        Path real = root.resolve("players").resolve(PLAYER + ".json");
        Files.writeString(real, "{}");

        assertFalse(WardrobeFiles.prepare(root, true));
        assertFalse(Files.exists(leftover));
        assertTrue(Files.exists(real));
        assertEquals("staff notes", Files.readString(root.resolve("README.txt")));
    }

    @Test
    void absoluteFolderIsUsedAsItIs() {
        Path elsewhere = server.resolve("shared").resolve("wardrobes").toAbsolutePath();
        assertEquals(elsewhere.normalize(), WardrobeFiles.resolveFolder(server.resolve("srv"), elsewhere.toString()));
        assertEquals(server.resolve("srv").resolve("w").toAbsolutePath().normalize(),
                WardrobeFiles.resolveFolder(server.resolve("srv"), " w "));
    }

    @Test
    void writerWritesTheNewestTextAndFlushes() throws IOException {
        WardrobeWriter writer = new WardrobeWriter();
        Path file = server.resolve("players").resolve(PLAYER + ".json");
        writer.queue(file, "one");
        writer.queue(file, "two");
        writer.flush();

        assertEquals("two", Files.readString(file));
        assertFalse(writer.isPending(file));
        assertEquals(List.of(file.getFileName().toString()), names(file.getParent()));
    }

    @Test
    void rulesRoundTripInOrder() {
        List<SaleRules.Rule> rules = List.of(
                new SaleRules.Rule("eden_ld:aurora", true, List.of("prime"), false, 500),
                new SaleRules.Rule("eden_ld:twilight", false, List.of(), true, 0));

        Map<String, SaleRules.Rule> read = SaleRules.parse(SaleRules.toJson(rules));

        assertEquals(List.of("eden_ld:aurora", "eden_ld:twilight"), List.copyOf(read.keySet()));
        assertEquals(rules, List.copyOf(read.values()));
        // A hand-written rule with only "locked": hidden by default, not for sale.
        SaleRules.Rule minimal = SaleRules.parse("{\"eden_ld:ember\": {\"locked\": true}}").get("eden_ld:ember");
        assertEquals(new SaleRules.Rule("eden_ld:ember", true, List.of(), true, 0), minimal);
        assertNull(SaleRules.parse("{}").get("eden_ld:ember"));
    }

    @Test
    void aDiskErrorLeavesTheFileWhereItIs() throws IOException {
        // A directory where the file should be: reading it fails with an I/O error, not a parse error.
        Path file = WardrobeFiles.playerFile(server, PLAYER);
        Files.createDirectories(file);

        WardrobeFiles.Result result = WardrobeFiles.readPlayer(file);

        assertEquals(WardrobeFiles.Status.UNREADABLE, result.status());
        assertNull(result.brokenCopy());
        assertNotNull(result.error());
        assertTrue(Files.isDirectory(file));
        assertEquals(List.of(file.getFileName().toString()), names(file.getParent()));
    }

    @Test
    void aByteOrderMarkIsIgnored() throws IOException {
        Path file = server.resolve("bom.json");
        Files.writeString(file, "\uFEFF{\"themes\": {\"owned\": [\"eden_ld:dark\"], \"selected\": \"eden_ld:dark\"}}");

        WardrobeFiles.Result result = WardrobeFiles.readPlayer(file);

        assertEquals(WardrobeFiles.Status.READ, result.status());
        assertEquals("eden_ld:dark", result.data().themes().selected());
        assertEquals(1, SaleRules.parse("\uFEFF{\"eden_ld:ember\": {\"locked\": true}}").size());
    }

    @Test
    void prepareWithoutClearingKeepsTemps() throws IOException {
        Path root = server.resolve("w");
        WardrobeFiles.prepare(root, true);
        Path temp = root.resolve("players").resolve(PLAYER + ".json.9.tmp");
        Files.writeString(temp, "being written");

        WardrobeFiles.prepare(root, false);

        assertTrue(Files.exists(temp));
    }

    @Test
    void aBadRuleIsSkippedAndTheOthersKept() {
        List<String> bad = new java.util.ArrayList<>();
        Map<String, SaleRules.Rule> rules = SaleRules.parse("""
                {
                  "eden_ld:aurora": { "locked": true, "price": 500 },
                  "eden_ld:ember": 5,
                  "eden_ld:forest": { "groups": "prime" },
                  "eden_ld:ocean": { "locked": false }
                }
                """, (id, error) -> bad.add(id));

        assertEquals(List.of("eden_ld:aurora", "eden_ld:ocean"), List.copyOf(rules.keySet()));
        assertEquals(List.of("eden_ld:ember", "eden_ld:forest"), bad);
        assertEquals(500, rules.get("eden_ld:aurora").price());
    }

    @Test
    void aFailedWriteIsKeptPendingAndRetried() throws IOException {
        WardrobeWriter writer = new WardrobeWriter();
        // A plain file where the players folder should be: the write fails.
        Path blocker = server.resolve("players");
        Files.writeString(blocker, "not a folder");
        Path file = blocker.resolve(PLAYER + ".json");

        writer.queue(file, "one");
        writer.flush();

        assertTrue(writer.isPending(file));
        assertFalse(writer.idle());
        assertEquals(java.util.Set.of(file.toAbsolutePath().normalize()), writer.failedFiles());

        Files.delete(blocker);
        assertTrue(writer.retryFailed());
        writer.flush();

        assertEquals("one", Files.readString(file));
        assertFalse(writer.isPending(file));
        assertTrue(writer.idle());
    }

    @Test
    void aNewerTextReplacesAFailedOne() throws IOException {
        WardrobeWriter writer = new WardrobeWriter();
        Path blocker = server.resolve("players");
        Files.writeString(blocker, "not a folder");
        Path file = blocker.resolve(PLAYER + ".json");
        writer.queue(file, "old");
        writer.flush();
        Files.delete(blocker);

        writer.queue(file, "new");
        writer.flush();

        assertEquals("new", Files.readString(file));
        assertFalse(writer.retryFailed());
        assertTrue(writer.idle());
    }

    private static List<String> names(Path folder) throws IOException {
        try (Stream<Path> files = Files.list(folder)) {
            return files.map(path -> path.getFileName().toString()).sorted().toList();
        }
    }
}
