package kr.jamsuham.mod.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.nio.file.Path;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

@Isolated("시스템 속성을 바꾼다")
class ConfigTest {
    private String os;

    @BeforeEach
    void setUp() {
        os = System.getProperty("os.name");
    }

    @AfterEach
    void tearDown() {
        System.setProperty("os.name", os);
        System.clearProperty("jamsucraft.server");
        System.clearProperty("jamsucraft.file");
    }

    @Test
    void usual() {
        Jamsu.Config c = Jamsu.Config.standard("26.4.1", "1.0.0");
        assertEquals(URI.create("https://jamsucraft.com"), c.server());
        assertEquals("26.4.1", c.gameVersion());
        assertEquals("1.0.0", c.modVersion());
        assertTrue(c.file().endsWith("mod.json"), c.file().toString());
    }

    @ParameterizedTest
    @CsvSource({
        "https://test.jamsucraft.com, https://test.jamsucraft.com",
        "https://test.jamsucraft.com:8443/, https://test.jamsucraft.com:8443",
        "http://127.0.0.1:18787, http://127.0.0.1:18787",
        "http://localhost:18787/, http://localhost:18787",
    })
    void serverForTests(String given, String used) {
        System.setProperty("jamsucraft.server", given);
        assertEquals(URI.create(used), Jamsu.Config.standard("26.4.1", "1.0.0").server());
    }

    /** 토큰이 암호화되지 않은 채로 밖에 나가지 않게 http 는 이 컴퓨터만 */
    @ParameterizedTest
    @ValueSource(strings = {"http://jamsucraft.com", "http://192.168.0.5:18787", "http://127.0.0.1@evil.example", "ftp://127.0.0.1", "jamsucraft.com",
        "https://", "::::", ""})
    void otherServersAreIgnored(String given) {
        System.setProperty("jamsucraft.server", given);
        assertEquals(URI.create("https://jamsucraft.com"), Jamsu.Config.standard("26.4.1", "1.0.0").server());
    }

    @Test
    void fileForTests() {
        Path given = Path.of("somewhere", "token.json").toAbsolutePath();
        System.setProperty("jamsucraft.file", given.toString());
        assertEquals(given, Jamsu.Config.standard("26.4.1", "1.0.0").file());
    }

    @ParameterizedTest
    @CsvSource({"Windows 11, Windows", "Mac OS X, macOS", "Darwin, macOS", "Linux, Linux", "FreeBSD, Linux"})
    void osName(String property, String name) {
        System.setProperty("os.name", property);
        assertEquals(name, Jamsu.Config.standard("26.4.1", "1.0.0").os());
    }
}
