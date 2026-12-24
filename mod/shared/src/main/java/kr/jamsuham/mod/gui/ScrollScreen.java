package kr.jamsuham.mod.gui;

import kr.jamsuham.mod.compat.Canvas;
import kr.jamsuham.mod.compat.Click;
import kr.jamsuham.mod.compat.KeyPress;
import kr.jamsuham.mod.compat.Widgets;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 본문이 길면 굴러가는 화면. 본문의 글과 단추는 본문 맨 위에서 잰 자리(y)에 놓고, 본문 밖으로 나간 것은 그려지지도 눌리지도 않는다.
 */
abstract class ScrollScreen extends JamsuScreen {
    /** 휠 한 칸 */
    private static final int WHEEL = 24;

    /** 본문에 그리는 것. y 는 본문 맨 위에서 잰 위 끝이고, 그릴 때는 화면의 y 로 바꿔 준다 */
    private record Piece(int y, int height, Painter painter) {}

    @FunctionalInterface
    protected interface Painter {
        void paint(Canvas canvas, int y);
    }

    private final List<Piece> pieces = new ArrayList<>();
    /** 본문의 위젯과 본문 맨 위에서 잰 위 끝 */
    private final Map<AbstractWidget, Integer> widgets = new LinkedHashMap<>();
    private final ScrollBar bar = new ScrollBar();
    private int top;
    private int bottom;
    private int contentHeight;
    private double scroll;
    /** 본문의 글과 단추가 쓰는 왼쪽·오른쪽 끝 */
    protected int left;
    protected int right;

    protected ScrollScreen(Screen parent, Component title) {
        super(parent, title);
    }

    /** 굴러가지 않는 것(위의 탭, 아래 줄)을 놓고 {@link #area} 로 본문의 자리를 정한다 */
    protected abstract void buildFixed();

    /** 본문을 놓고 그 높이를 돌려준다 */
    protected abstract int buildBody();

    @Override
    protected final void build() {
        int span = Math.min(width - 24, 400);
        left = (width - span) / 2;
        right = left + span;
        pieces.clear();
        widgets.clear();
        buildFixed();
        contentHeight = buildBody();
        bar.place(right + 10, top, bottom, maxScroll());
        scrollTo(scroll);
    }

    protected final void area(int top, int bottom) {
        this.top = top;
        this.bottom = Math.max(top + BUTTON, bottom);
    }

    // ------------------------------------------------------------ 본문에 놓기

    protected final void paint(int y, int height, Painter painter) {
        pieces.add(new Piece(y, height, painter));
    }

    /** 한 줄. 시간이 흐르는 글이 있어서 그릴 때마다 묻는다. 폭을 넘으면 자른다 */
    protected final void text(int x, int y, int width, int color, Supplier<String> text) {
        paint(y, LINE, (canvas, at) -> canvas.text(font, cut(text.get(), width), x, at, color));
    }

    protected final void text(int x, int y, int width, int color, String text) {
        String shown = cut(text, width);
        paint(y, LINE, (canvas, at) -> canvas.text(font, shown, x, at, color));
    }

    /** 줄을 바꿔 가며 적는다. 다음 줄의 y 를 돌려준다 */
    protected final int paragraph(Component text, int x, int y, int width, int color) {
        for (FormattedCharSequence line : font.split(text, width)) {
            paint(y, LINE, (canvas, at) -> canvas.text(font, line, x, at, color));
            y += LINE;
        }
        return y;
    }

    /** 줄과 줄 사이의 가는 선 */
    protected final void rule(int y) {
        paint(y, 1, (canvas, at) -> canvas.fill(left, at, right, at + 1, 0x30FFFFFF));
    }

    /** 본문의 단추들을 오른쪽 끝에 맞춰 놓는다. 가장 왼쪽 단추의 x 를 돌려준다 */
    protected final int buttons(int y, Button... buttons) {
        int x = right;
        for (int i = buttons.length - 1; i >= 0; i--) {
            x -= buttons[i].getWidth();
            place(buttons[i], x, y);
            x -= GAP;
        }
        return x + GAP;
    }

    protected final void place(Button button, int x, int y) {
        button.setX(x);
        widgets.put(button, y);
        addWidget(button);
    }

    // ------------------------------------------------------------ 굴리기

    private double maxScroll() {
        return Math.max(0, contentHeight - (bottom - top));
    }

    private void scrollTo(double value) {
        scroll = Math.max(0, Math.min(value, maxScroll()));
        layoutBody();
    }

    /** 본문의 위젯을 지금 스크롤 자리로 옮기고, 본문 밖으로 다 나간 것은 감춘다 */
    private void layoutBody() {
        int origin = origin();
        widgets.forEach((widget, y) -> {
            widget.setY(origin + y);
            Widgets.setVisible(widget, inside(origin + y, widget.getHeight()));
        });
    }

    /** 본문 맨 위가 지금 있는 화면의 y */
    private int origin() {
        return top - (int) Math.round(scroll);
    }

    private boolean inside(int y, int height) {
        return y < bottom && y + height > top;
    }

    private boolean insideBody(double y) {
        return y >= top && y < bottom;
    }

    @Override
    protected void draw(Canvas canvas, int mouseX, int mouseY, float partial) {
        super.draw(canvas, mouseX, mouseY, partial);
        canvas.fill(0, top - 1, width, top, 0x40FFFFFF);
        canvas.fill(0, top, width, bottom, 0x60000000);
        canvas.fill(0, bottom, width, bottom + 1, 0x40FFFFFF);

        // 본문 밖의 커서는 잘려서 안 보이는 위젯에 닿지 않는다
        boolean over = insideBody(mouseY);
        canvas.clip(0, top, width, bottom);
        try {
            int origin = origin();
            for (Piece piece : pieces) {
                if (inside(origin + piece.y, piece.height)) piece.painter.paint(canvas, origin + piece.y);
            }
            for (AbstractWidget widget : widgets.keySet()) {
                if (Widgets.visible(widget)) Widgets.draw(widget, canvas, over ? mouseX : -1, over ? mouseY : -1, partial);
            }
        } finally {
            canvas.endClip();
        }
        bar.draw(canvas, scroll);
    }

    /** 본문 밖(탭, 아래 줄)을 누르면 그 뒤로 굴러 들어가 있는 본문의 위젯이 눌리지 않게 잠깐 감춘다 */
    @Override
    protected boolean mouseDown(Click click) {
        if (click.isLeft() && bar.press(click.x(), click.y(), scroll)) {
            scrollTo(bar.scrollAt(click.y()));
            return true;
        }
        if (insideBody(click.y())) return super.mouseDown(click);
        widgets.keySet().forEach(widget -> Widgets.setVisible(widget, false));
        try {
            return super.mouseDown(click);
        } finally {
            layoutBody();
        }
    }

    @Override
    protected boolean mouseDrag(Click click, double dragX, double dragY) {
        if (!bar.dragging()) return super.mouseDrag(click, dragX, dragY);
        scrollTo(bar.scrollAt(click.y()));
        return true;
    }

    @Override
    protected boolean mouseUp(Click click) {
        bar.release();
        return super.mouseUp(click);
    }

    @Override
    protected boolean wheel(double x, double y, double amount) {
        if (maxScroll() <= 0) return false;
        scrollTo(scroll - amount * WHEEL);
        return true;
    }

    /** 키보드로 본문의 위젯에 초점을 옮기면 그것이 다 보이게 굴린다 */
    @Override
    public void setFocused(GuiEventListener listener) {
        super.setFocused(listener);
        if (listener instanceof AbstractWidget widget && widgets.containsKey(widget) && minecraft.getLastInputType().isKeyboard()) {
            int y = widgets.get(widget);
            scrollTo(Math.max(y + widget.getHeight() + GAP - (bottom - top), Math.min(scroll, y - GAP)));
        }
    }

    /** Tab 은 굴러 나가 감춘 위젯도 차례대로 지나간다 (바닐라는 감춘 위젯을 건너뛴다) */
    @Override
    protected boolean keyDown(KeyPress key) {
        if (!key.isTab()) return super.keyDown(key);
        widgets.keySet().forEach(widget -> Widgets.setVisible(widget, true));
        try {
            return super.keyDown(key);
        } finally {
            layoutBody();
        }
    }
}
