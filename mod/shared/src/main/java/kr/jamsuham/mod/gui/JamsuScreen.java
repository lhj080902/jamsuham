package kr.jamsuham.mod.gui;

import kr.jamsuham.mod.JamsucraftClient;
import kr.jamsuham.mod.Safe;
import kr.jamsuham.mod.compat.BaseScreen;
import kr.jamsuham.mod.compat.Canvas;
import kr.jamsuham.mod.compat.Game;
import kr.jamsuham.mod.compat.Widgets;
import kr.jamsuham.mod.core.Jamsu;
import kr.jamsuham.mod.core.State;
import net.minecraft.ChatFormatting;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 우리 화면의 공통: 돌아갈 화면, 글과 단추 놓기, 소식이 와서 다시 만들어도 적던 글과 초점이 남는 것.
 * 바로 쓰는 것은 가운데에 위에서부터 쌓는 작은 창이고, 길어서 굴러가는 것은 {@link ScrollScreen} 이다.
 */
public abstract class JamsuScreen extends BaseScreen {
    static final int WHITE = 0xFFFFFFFF;
    /** 묻는 창의 글. 읽고 정해야 하는 것이라 흐리게 하지 않는다 */
    static final int LIGHT = 0xFFDCDCDC;
    static final int DIM = 0xFFA8A8A8;
    static final int RED = 0xFFFF7A7A;
    static final int YELLOW = 0xFFFFD866;

    static final int GAP = 4;
    /** 바닐라 단추의 높이 */
    static final int BUTTON = 20;
    /** 글 한 줄 */
    static final int LINE = 11;

    protected final Screen parent;
    /** 위젯이 아닌 것 (글). 위젯 위에 그린다 */
    private final List<Consumer<Canvas>> drawn = new ArrayList<>();

    protected JamsuScreen(Screen parent, Component title) {
        super(title);
        this.parent = parent;
    }

    static Jamsu jamsu() {
        return JamsucraftClient.jamsu();
    }

    static State state() {
        return jamsu().state();
    }

    /** 글과 위젯을 놓는다. 열릴 때, 창 크기가 바뀔 때, 보일 것이 바뀔 때마다 처음부터 다시 부른다 */
    protected abstract void build();

    /** 틱마다 */
    protected void ticked() {}

    @Override
    protected final void init() {
        Safe.run("화면 만들기 " + getClass().getSimpleName(), () -> {
            drawn.clear();
            build();
        });
    }

    @Override
    public final void tick() {
        Safe.run("화면 틱 " + getClass().getSimpleName(), () -> {
            for (GuiEventListener child : children()) {
                if (child instanceof EditBox box) Widgets.tick(box);
            }
            ticked();
        });
    }

    /** {@link State} 가 바뀌었다. 작은 창은 열 때의 것을 그대로 보인다 (다시 만들면 조합하던 한글이 끊긴다) */
    public void changed() {}

    /** 다시 만든다. 글자칸은 같은 것이 다시 붙고, 단추는 같은 자리에 같은 글로 다시 생긴 것이 초점을 이어받는다 */
    protected final void rebuild() {
        GuiEventListener before = getFocused();
        rebuildWidgets();
        for (GuiEventListener child : children()) {
            if (child == before || child instanceof Button now && before instanceof Button old
                    && now.getX() == old.getX() && now.getY() == old.getY() && now.getMessage().equals(old.getMessage())) {
                setFocused(child);
                return;
            }
        }
    }

    /** 누른 단추가 화면을 다시 만들었으면 그 단추는 이제 없다. 바닐라는 누른 뒤에 그것에 초점을 준다 */
    @Override
    public void setFocused(GuiEventListener listener) {
        super.setFocused(children().contains(listener) ? listener : null);
    }

    @Override
    protected void draw(Canvas canvas, int mouseX, int mouseY, float partial) {
        super.draw(canvas, mouseX, mouseY, partial);
        for (Consumer<Canvas> piece : drawn) piece.accept(canvas);
    }

    @Override
    public void onClose() {
        Game.setScreen(parent);
    }

    /** ESC 화면에서 열었으면 그 화면처럼 싱글플레이 월드를 멈춰 둔다 */
    @Override
    public boolean isPauseScreen() {
        return parent != null && parent.isPauseScreen();
    }

    // ------------------------------------------------------------ 놓기

    protected final void drawn(Consumer<Canvas> piece) {
        drawn.add(piece);
    }

    /** 가운데에 줄을 바꿔 가며 적는다. 다음 줄의 y 를 돌려준다 */
    protected final int centered(Component text, int y, int color) {
        for (FormattedCharSequence line : font.split(text, Math.min(width - 20, 340))) {
            int at = y;
            drawn(canvas -> canvas.centeredText(font, line, width / 2, at, color));
            y += LINE;
        }
        return y;
    }

    /** 가운데에 쌓는 창의 제목. 다음 것의 y 를 돌려준다 */
    protected final int heading() {
        return centered(title, Math.max(16, height / 2 - 80), WHITE) + LINE;
    }

    /** 글에 맞는 폭의 단추. 아직 붙이지 않았다 */
    protected final Button button(Component label, Runnable press) {
        return Button.builder(label, pressed -> press.run()).bounds(0, 0, Math.max(40, font.width(label) + 12), BUTTON).build();
    }

    /** 단추들을 x 에서부터 오른쪽으로 놓는다 */
    protected final void row(int x, int y, Button... buttons) {
        for (Button button : buttons) {
            button.setX(x);
            button.setY(y);
            addRenderableWidget(button);
            x += button.getWidth() + GAP;
        }
    }

    protected final void rowRight(int right, int y, Button... buttons) {
        row(right - widthOf(buttons), y, buttons);
    }

    protected final void rowCentered(int y, Button... buttons) {
        row((width - widthOf(buttons)) / 2, y, buttons);
    }

    private static int widthOf(Button... buttons) {
        int sum = -GAP;
        for (Button button : buttons) sum += button.getWidth() + GAP;
        return sum;
    }

    /**
     * 글자칸을 놓는다. 화면을 다시 만들 때는 있던 것([box])을 자리만 옮겨 다시 쓴다 (적던 글과 커서가 남게).
     *
     * @param label 칸이 비었을 때 흐리게 보이고 화면 읽어 주기도 읽는 이름
     */
    protected final EditBox field(EditBox box, int x, int y, int width, int maxLength, String value, Component label) {
        if (box == null) {
            box = new EditBox(font, x, y, width, BUTTON, label);
            box.setMaxLength(maxLength);
            box.setHint(label.copy().withStyle(ChatFormatting.GRAY));
            box.setValue(value);
        }
        box.setX(x);
        box.setY(y);
        box.setWidth(width);
        return addRenderableWidget(box);
    }

    /** 이름을 위에 적은 글자칸 (초점이 있는 칸은 비어 있어도 이름이 보이지 않는다). 높이는 LINE + BUTTON */
    protected final EditBox labelled(EditBox box, int x, int y, int width, int maxLength, String value, Component label) {
        drawn(canvas -> canvas.text(font, label.getString(), x, y, DIM));
        EditBox field = field(box, x, y + LINE, width, maxLength, value, label);
        field.setHint(Component.empty());
        return field;
    }

    protected final Button openWeb() {
        return button(Texts.of("open_web"), () -> Game.openWeb(jamsu().webUrl()));
    }

    /** 이 화면이 지금 떠 있는지. 늦게 온 답을 화면에 보일지 알림으로 띄울지 정한다 */
    protected final boolean showing() {
        return Game.screen() == this;
    }

    /** 폭에 맞게 자른 글 */
    protected final String cut(String text, int width) {
        return font.width(text) <= width ? text : font.plainSubstrByWidth(text, width - font.width("…")) + "…";
    }
}
