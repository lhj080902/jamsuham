package kr.jamsuham.mod.selftest;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;

/**
 * result.txt: 항목마다 PASS·FAIL 한 줄, 맨 끝에 "RESULT selftest 된 수/전체 수". 할 항목을 처음에 다 받아 두어서,
 * 도중에 멈춰도 남은 것이 FAIL 로 적히고 전체 수는 늘 같다. 게임이 죽어도 남게 그때그때 적는다.
 */
final class Report {
    static final Logger LOG = LoggerFactory.getLogger("jamsucraft-selftest");

    private final Path file;
    private final List<String> items;
    private int next;
    private int passed;

    Report(Path file, List<String> items) throws IOException {
        this.file = file;
        this.items = items;
        Files.deleteIfExists(file);
    }

    /** 다음 항목의 결과. [problem] = 안 된 까닭, 됐으면 null */
    synchronized void result(String problem) {
        if (next == items.size()) return;
        String item = items.get(next++);
        if (problem == null) passed++;
        write(problem == null ? "PASS " + item : "FAIL " + item + " — " + problem.replaceAll("\\s+", " "));
        if (next == items.size()) write("RESULT selftest " + passed + "/" + items.size());
    }

    /** 남은 항목을 모두 못 한 것으로 적고 끝낸다 */
    synchronized void rest(String problem) {
        while (next < items.size()) result(problem);
    }

    private void write(String line) {
        LOG.info(line);
        try {
            Files.writeString(file, line + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
