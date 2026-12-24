package kr.jamsuham.mod.selftest;

import kr.jamsuham.mod.compat.Game;
import kr.jamsuham.mod.compat.Widgets;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * 시험하는 사람의 손과 눈. 시험 스레드에서 부르면 게임 스레드가 틱 끝에 한다.
 * 게임의 일 목록(Minecraft.execute)은 서버에서 나올 때 통째로 버려져서 따로 둔다.
 */
final class Driver {
    /** 이보다 적은 색이면 그려지지 않은 화면이다 */
    private static final int BLANK = 8;

    private final Path out;
    private final Queue<Runnable> tasks = new ConcurrentLinkedQueue<>();
    /** 떴던 화면. 틱 사이에 떴다 사라진 것도 남는다 */
    private final Set<Class<?>> shown = ConcurrentHashMap.newKeySet();
    /** 지금까지 뜬 알림의 글 (줄이 나뉘어 있어서 빈칸은 빼고) */
    private final Set<String> toasts = ConcurrentHashMap.newKeySet();
    /** 지난 틱에 떠 있던 화면 */
    private volatile Screen last;
    private volatile boolean started;
    /** 게임 스레드만 고친다 */
    private volatile int ticks;

    Driver(Path out) {
        this.out = out;
        ClientTickEvents.END_CLIENT_TICK.register(minecraft -> tick());
        ScreenEvents.AFTER_INIT.register((minecraft, screen, width, height) -> shown.add(screen.getClass()));
    }

    private void tick() {
        ticks++;
        last = Game.screen();
        if (last != null && !Vanilla.loading()) started = true;
        try {
            readToasts();
        } catch (Exception e) {
            // 알림을 보는 항목만 안 되면 된다
            toasts.add("알림을 읽지 못함: " + e);
        }
        for (int left = tasks.size(); left > 0; left--) tasks.poll().run();
    }

    // ------------------------------------------------------------ 시키고 기다리기

    /** 게임이 첫 화면까지 떴다. 그 전에는 틱이 없거나 멈춰 있어서 {@link #game} 을 쓰지 않는다 */
    boolean started() {
        return started;
    }

    <T> T game(Callable<T> work) throws Exception {
        CompletableFuture<T> done = new CompletableFuture<>();
        tasks.add(() -> {
            try {
                done.complete(work.call());
            } catch (Throwable e) {
                done.completeExceptionally(e);
            }
        });
        try {
            return done.get(30, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            throw new AssertionError("게임이 30초 동안 멈춰 있음");
        }
    }

    /** 될 때까지 기다린다. [what] = 기다리는 것 */
    void until(String what, int seconds, Callable<Boolean> done) throws Exception {
        long end = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds);
        while (!done.call()) {
            if (System.nanoTime() > end) throw new AssertionError(seconds + "초를 기다려도 안 됨: " + what + " (지금 화면 " + nameOf(last) + ")");
            Thread.sleep(200);
        }
    }

    // ------------------------------------------------------------ 화면

    static String nameOf(Screen screen) {
        return screen == null ? "없음" : screen.getClass().getSimpleName();
    }

    /** 우리 화면은 다른 패키지에서 보이지 않아서 이름으로 찾는다 */
    boolean showing(String name) {
        return nameOf(last).equals(name);
    }

    void untilScreen(String name) throws Exception {
        until(name, 10, () -> showing(name));
    }

    void forgetShown() {
        shown.clear();
    }

    /** {@link #forgetShown} 뒤로 이 화면이 뜬 적이 있다 */
    boolean shown(Class<?> screen) {
        return shown.contains(screen);
    }

    private static String text(String key) {
        return Component.translatable(key).getString();
    }

    /** 이 글이 적힌 단추의 가운데를 마우스로 누른다 */
    void press(String key) throws Exception {
        game(() -> {
            AbstractWidget button = button(key);
            Vanilla.click(button.getX() + button.getWidth() / 2.0, button.getY() + button.getHeight() / 2.0);
            return null;
        });
    }

    /** 떠 있는 화면에서 누를 수 있는 단추를 찾는다. 게임 스레드에서만 부른다 */
    static AbstractWidget button(String key) {
        List<String> seen = new ArrayList<>();
        if (Game.screen() != null) {
            for (AbstractWidget widget : Game.widgets(Game.screen())) {
                if (!Widgets.visible(widget) || !widget.active) continue;
                if (widget.getMessage().getString().equals(text(key))) return widget;
                seen.add(widget.getMessage().getString());
            }
        }
        throw new AssertionError("[" + text(key) + "] 단추가 없음 (화면 " + nameOf(Game.screen()) + " 의 단추: " + seen + ")");
    }

    void type(String text) throws Exception {
        game(() -> {
            for (char letter : text.toCharArray()) Vanilla.type(letter);
            return null;
        });
    }

    /** 게임의 언어를 바꾼다. 바닐라는 리소스를 모두 다시 읽지만 CI 에서는 오래 걸려서 언어만 다시 읽는다 */
    void language(String code) throws Exception {
        boolean korean = game(() -> {
            Minecraft minecraft = Minecraft.getInstance();
            minecraft.options.languageCode = code;
            minecraft.getLanguageManager().setSelected(code);
            minecraft.getLanguageManager().onResourceManagerReload(minecraft.getResourceManager());
            return text("jamsucraft.tab.servers").codePoints().anyMatch(letter -> Character.UnicodeScript.of(letter) == Character.UnicodeScript.HANGUL);
        });
        if (korean != code.equals("ko_kr")) throw new AssertionError("글이 " + code + " 로 바뀌지 않음");
    }

    // ------------------------------------------------------------ 사진

    /** 화면이 자리 잡기를 기다렸다가 결과 폴더에 찍는다. 아무것도 그려지지 않았으면 오류 */
    void picture(String name) throws Exception {
        int from = ticks;
        Thread.sleep(1000);
        until("화면이 그려짐", 20, () -> ticks >= from + 10);
        Path file = out.resolve(name + ".png");
        game(() -> Vanilla.picture(file)).get(20, TimeUnit.SECONDS);
        int colors = colors(file);
        if (colors < BLANK) throw new AssertionError(name + ".png 가 비어 있음 (색 " + colors + "가지)");
    }

    private static int colors(Path file) throws IOException {
        BufferedImage image = ImageIO.read(file.toFile());
        Set<Integer> found = new HashSet<>();
        for (int y = 0; y < image.getHeight(); y += 3) {
            for (int x = 0; x < image.getWidth(); x += 3) found.add(image.getRGB(x, y));
        }
        return found.size();
    }

    // ------------------------------------------------------------ 알림

    void untilToast(Component text) throws Exception {
        String wanted = tight(text.getString());
        try {
            until("알림 \"" + text.getString() + "\"", 10, () -> toasts.stream().anyMatch(toast -> toast.contains(wanted)));
        } catch (AssertionError e) {
            throw new AssertionError(e.getMessage() + " (지금까지 뜬 알림 " + toasts + ")");
        }
    }

    /** 알림을 읽는 길이 게임에 없다. 안쪽 칸의 이름은 버전마다(배포판에서는 또) 달라서 담긴 것의 종류로 찾는다 */
    private void readToasts() throws IllegalAccessException {
        for (Object list : fields(Vanilla.toasts(), Collection.class)) {
            for (Object item : new ArrayList<>((Collection<?>) list)) {
                List<Object> found = item instanceof Toast ? List.of(item) : fields(item, Toast.class);
                for (Object toast : found) {
                    if (toast instanceof SystemToast) toasts.add(words(toast));
                }
            }
        }
    }

    private static String words(Object toast) throws IllegalAccessException {
        StringBuilder words = new StringBuilder();
        for (Object title : fields(toast, Component.class)) words.append(((Component) title).getString());
        for (Object lines : fields(toast, List.class)) {
            for (Object line : (List<?>) lines) {
                ((FormattedCharSequence) line).accept((index, style, letter) -> {
                    words.appendCodePoint(letter);
                    return true;
                });
            }
        }
        return tight(words.toString());
    }

    private static List<Object> fields(Object owner, Class<?> type) throws IllegalAccessException {
        List<Object> values = new ArrayList<>();
        for (Field field : owner.getClass().getDeclaredFields()) {
            if (!type.isAssignableFrom(field.getType())) continue;
            field.setAccessible(true);
            if (field.get(owner) != null) values.add(field.get(owner));
        }
        return values;
    }

    private static String tight(String text) {
        return text.replaceAll("\\s+", "");
    }
}
