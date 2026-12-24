package kr.jamsuham.mod.core;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 토큰과 스위치를 두는 파일 {@code {"token": "...", "restore": true}}. 게임 폴더는 모드팩으로 남에게 건네는 일이 흔해서 사용자 폴더에 둔다.
 * 한 컴퓨터의 게임 여럿이 같이 쓰므로 읽고 쓸 때마다 파일을 다시 본다. 모르는 키는 그대로 둔다.
 */
final class TokenFile {
    /** 요청 머리글에 넣을 수 있는 글자만. 아닌 것을 넣으면 그 오류 글에 토큰이 찍힌다 */
    private static final Pattern TOKEN = Pattern.compile("[!-~]{1,1000}");

    private final Path path;

    TokenFile(Path path) {
        this.path = path;
    }

    /** 보통 두는 자리. [os] 는 {@link Jamsu.Config#os} */
    static Path place(String os, Map<String, String> env, String home) {
        if (os.equals("Windows")) {
            Path roaming = folder(env.get("APPDATA"), Path.of(home, "AppData", "Roaming"));
            return roaming.resolve("Jamsucraft").resolve("mod.json");
        }
        if (os.equals("macOS")) return Path.of(home, "Library", "Application Support", "Jamsucraft", "mod.json");
        return folder(env.get("XDG_CONFIG_HOME"), Path.of(home, ".config")).resolve("jamsucraft").resolve("mod.json");
    }

    private static Path folder(String given, Path usual) {
        return given == null || given.isBlank() ? usual : Path.of(given);
    }

    /** 쓸 수 있는 토큰이 없으면(파일이 없거나 깨졌어도) null */
    String token() {
        String t = Json.str(read(), "token");
        return isToken(t) ? t : null;
    }

    static boolean isToken(String t) {
        return t != null && TOKEN.matcher(t).matches();
    }

    /** null 이면 지운다 */
    void token(String token) throws IOException {
        JsonObject o = read();
        if (token == null) o.remove("token");
        else o.addProperty("token", token);
        write(o);
    }

    boolean restore() {
        return Json.flag(read(), "restore", true);
    }

    void restore(boolean on) throws IOException {
        JsonObject o = read();
        o.addProperty("restore", on);
        write(o);
    }

    private JsonObject read() {
        JsonObject o = null;
        try {
            o = Json.parse(Files.readString(path));
        } catch (IOException e) {
            // 없거나 읽을 수 없다 — 연결 전으로 본다
        }
        return o == null ? new JsonObject() : o;
    }

    /** 쓰다가 꺼져도 반쯤 쓴 파일이 남지 않게 옆에 쓰고 바꿔치기한다 */
    private void write(JsonObject o) throws IOException {
        Path dir = path.toAbsolutePath().getParent();
        Files.createDirectories(dir);
        Path tmp = Files.createTempFile(dir, "mod", ".tmp");
        try {
            if (Files.getFileStore(tmp).supportsFileAttributeView("posix")) {
                Files.setPosixFilePermissions(tmp, PosixFilePermissions.fromString("rw-------"));
            }
            Files.writeString(tmp, o.toString());
            try {
                Files.move(tmp, path, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(tmp);
        }
    }
}
