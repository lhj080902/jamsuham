package kr.jamsuham.mod.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TokenFileTest {
    @TempDir
    Path dir;
    private Path path;
    private TokenFile file;

    @BeforeEach
    void setUp() {
        path = dir.resolve("Jamsucraft").resolve("mod.json");
        file = new TokenFile(path);
    }

    private void put(String json) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, json);
    }

    private void assertSaved(String json) throws IOException {
        assertEquals(JsonParser.parseString(json), JsonParser.parseString(Files.readString(path)));
    }

    @Test
    void missingFileIsNotLinked() {
        assertNull(file.token());
        assertTrue(file.restore(), "스위치는 처음에 켜져 있다");
        assertFalse(Files.exists(path));
    }

    @Test
    void savesAndReadsBack() throws IOException {
        file.token("abc-DEF_123");
        file.restore(false);

        assertSaved("{\"token\":\"abc-DEF_123\",\"restore\":false}");
        TokenFile other = new TokenFile(path);
        assertEquals("abc-DEF_123", other.token());
        assertFalse(other.restore());
    }

    @Test
    void leavesNoTemporaryFile() throws IOException {
        file.token("one");
        file.token("two");
        try (Stream<Path> files = Files.list(path.getParent())) {
            assertEquals(List.of(path), files.toList());
        }
    }

    @Test
    void unknownKeysAreKept() throws IOException {
        put("{\"token\":\"old\",\"later\":{\"a\":[1,2]},\"restore\":false}");
        file.token("new");
        assertSaved("{\"token\":\"new\",\"later\":{\"a\":[1,2]},\"restore\":false}");
    }

    /** 연결을 끊어도 스위치와 모르는 키는 남는다 */
    @Test
    void clearingTokenKeepsTheRest() throws IOException {
        put("{\"token\":\"old\",\"later\":1,\"restore\":false}");
        file.token(null);
        assertSaved("{\"later\":1,\"restore\":false}");
        assertNull(file.token());
    }

    /** 다른 게임이 먼저 새로 연결했을 수 있다 — 읽을 때마다 파일을 다시 본다 */
    @Test
    void readsWhatAnotherGameWrote() throws IOException {
        file.token("mine");
        new TokenFile(path).token("theirs");
        assertEquals("theirs", file.token());
    }

    @Test
    void brokenFileIsNotLinkedAndStaysUntilWritten() throws IOException {
        for (String broken : List.of("{\"token\":\"abc", "", "[1]", "null", "\"abc\"", "{\"token\":{\"a\":1},\"restore\":\"x\"}")) {
            put(broken);
            assertNull(file.token(), broken);
            assertTrue(file.restore(), broken);
            assertEquals(broken, Files.readString(path));
        }
        put("{\"token\":\"abc");
        file.token("new");
        assertSaved("{\"token\":\"new\"}");
    }

    /** 요청 머리글에 넣을 수 없는 글자가 든 것은 토큰이 아니다 (넣으면 오류 글에 토큰이 그대로 찍힌다) */
    @Test
    void tokenMustFitInHeader() throws IOException {
        for (String bad : List.of("", " ", "a b", "a\\nb", "토큰", "x".repeat(2000))) {
            put("{\"token\":\"" + bad + "\"}");
            assertNull(file.token(), bad);
        }
    }

    @Test
    void onlyOwnerCanRead() throws IOException {
        assumeTrue(Files.getFileStore(dir).supportsFileAttributeView("posix"));
        put("{}");
        Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-r--r--"));
        file.token("abc");
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(path)));
    }

    @Test
    void placeOnWindows() {
        Path home = Path.of("home").toAbsolutePath();
        Path roaming = Path.of("roaming").toAbsolutePath();
        assertEquals(roaming.resolve("Jamsucraft").resolve("mod.json"),
                TokenFile.place("Windows", Map.of("APPDATA", roaming.toString()), home.toString()));
        assertEquals(home.resolve("AppData").resolve("Roaming").resolve("Jamsucraft").resolve("mod.json"),
                TokenFile.place("Windows", Map.of(), home.toString()));
    }

    @Test
    void placeOnMac() {
        Path home = Path.of("home").toAbsolutePath();
        assertEquals(home.resolve("Library").resolve("Application Support").resolve("Jamsucraft").resolve("mod.json"),
                TokenFile.place("macOS", Map.of(), home.toString()));
    }

    @Test
    void placeOnLinux() {
        Path home = Path.of("home").toAbsolutePath();
        Path xdg = Path.of("xdg").toAbsolutePath();
        Path usual = home.resolve(".config").resolve("jamsucraft").resolve("mod.json");
        assertEquals(usual, TokenFile.place("Linux", Map.of(), home.toString()));
        assertEquals(usual, TokenFile.place("Linux", Map.of("XDG_CONFIG_HOME", ""), home.toString()));
        assertEquals(xdg.resolve("jamsucraft").resolve("mod.json"),
                TokenFile.place("Linux", Map.of("XDG_CONFIG_HOME", xdg.toString()), home.toString()));
    }
}
