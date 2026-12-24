package kr.jamsuham.mod.compat;

import kr.jamsuham.mod.Safe;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/**
 * 화면의 바탕 (26.3). 버전마다 이름과 인수가 다른 바닐라의 그리기·입력 메서드를 한 모양의 갈고리로 넘긴다.
 * 공통 코드는 갈고리만 재정의하고, 갈고리의 기본 동작은 바닐라 그대로다. 갈고리에서 난 오류는 여기서 막는다.
 * super.draw 앞에서는 그리지 않는다 (배경이 먼저인지가 버전마다 다르다).
 */
public abstract class BaseScreen extends Screen {
    protected BaseScreen(Component title) {
        super(title);
    }

    @Override
    public final void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partial) {
        Safe.run("화면 배경", () -> drawBackground(Canvas.of(graphics), mouseX, mouseY, partial));
    }

    @Override
    public final void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partial) {
        Safe.run("화면 그리기", () -> draw(Canvas.of(graphics), mouseX, mouseY, partial));
    }

    @Override
    public final boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        return Safe.get("화면 누르기", () -> mouseDown(new Click(event, doubleClick)), false);
    }

    @Override
    public final boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        return Safe.get("화면 끌기", () -> mouseDrag(new Click(event, false), dragX, dragY), false);
    }

    @Override
    public final boolean mouseReleased(MouseButtonEvent event) {
        return Safe.get("화면 떼기", () -> mouseUp(new Click(event, false)), false);
    }

    @Override
    public final boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        return Safe.get("화면 휠", () -> wheel(x, y, scrollY), false);
    }

    @Override
    public final boolean keyPressed(KeyEvent event) {
        return Safe.get("화면 키", () -> keyDown(new KeyPress(event)), false);
    }

    /** 첫 위젯에 저절로 초점을 주지 않는다 (1.20.1 과 같게): 소식이 올 때마다 위젯을 다시 만들어서 초점이 튄다 */
    @Override
    protected final void setInitialFocus() {}

    /** 배경 (바닐라가 draw 보다 먼저 따로 부른다) */
    protected void drawBackground(Canvas canvas, int mouseX, int mouseY, float partial) {
        super.extractBackground(canvas.raw(), mouseX, mouseY, partial);
    }

    /** 위젯 */
    protected void draw(Canvas canvas, int mouseX, int mouseY, float partial) {
        super.extractRenderState(canvas.raw(), mouseX, mouseY, partial);
    }

    protected boolean mouseDown(Click click) {
        return super.mouseClicked(click.event(), click.doubleClick());
    }

    protected boolean mouseDrag(Click click, double dragX, double dragY) {
        return super.mouseDragged(click.event(), dragX, dragY);
    }

    protected boolean mouseUp(Click click) {
        return super.mouseReleased(click.event());
    }

    /** amount 는 세로로 굴린 양 (위로 굴리면 양수). 우리 위젯에는 휠을 쓰는 것이 없다 */
    protected boolean wheel(double x, double y, double amount) {
        return false;
    }

    protected boolean keyDown(KeyPress key) {
        return super.keyPressed(key.event());
    }
}
