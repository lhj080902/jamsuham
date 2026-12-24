package kr.jamsuham.mod.compat;

import kr.jamsuham.mod.Safe;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * 화면의 바탕 (1.21.4). 버전마다 이름과 인수가 다른 바닐라의 그리기·입력 메서드를 한 모양의 갈고리로 넘긴다.
 * 공통 코드는 갈고리만 재정의하고, 갈고리의 기본 동작은 바닐라 그대로다. 갈고리에서 난 오류는 여기서 막는다.
 * super.draw 앞에서는 그리지 않는다 (배경이 먼저인지가 버전마다 다르다).
 */
public abstract class BaseScreen extends Screen {
    protected BaseScreen(Component title) {
        super(title);
    }

    @Override
    public final void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partial) {
        Safe.run("화면 배경", () -> drawBackground(Canvas.of(graphics), mouseX, mouseY, partial));
    }

    @Override
    public final void render(GuiGraphics graphics, int mouseX, int mouseY, float partial) {
        Safe.run("화면 그리기", () -> draw(Canvas.of(graphics), mouseX, mouseY, partial));
    }

    @Override
    public final boolean mouseClicked(double x, double y, int button) {
        return Safe.get("화면 누르기", () -> mouseDown(new Click(x, y, button)), false);
    }

    @Override
    public final boolean mouseDragged(double x, double y, int button, double dragX, double dragY) {
        return Safe.get("화면 끌기", () -> mouseDrag(new Click(x, y, button), dragX, dragY), false);
    }

    @Override
    public final boolean mouseReleased(double x, double y, int button) {
        return Safe.get("화면 떼기", () -> mouseUp(new Click(x, y, button)), false);
    }

    @Override
    public final boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
        return Safe.get("화면 휠", () -> wheel(x, y, scrollY), false);
    }

    @Override
    public final boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        return Safe.get("화면 키", () -> keyDown(new KeyPress(keyCode, scanCode, modifiers)), false);
    }

    /** 첫 위젯에 저절로 초점을 주지 않는다 (1.20.1 과 같게): 소식이 올 때마다 위젯을 다시 만들어서 초점이 튄다 */
    @Override
    protected final void setInitialFocus() {}

    /** 배경 (바닐라의 render 가 위젯 앞에 부른다) */
    protected void drawBackground(Canvas canvas, int mouseX, int mouseY, float partial) {
        super.renderBackground(canvas.raw(), mouseX, mouseY, partial);
    }

    /** 배경과 위젯 */
    protected void draw(Canvas canvas, int mouseX, int mouseY, float partial) {
        super.render(canvas.raw(), mouseX, mouseY, partial);
    }

    protected boolean mouseDown(Click click) {
        return super.mouseClicked(click.x(), click.y(), click.button());
    }

    protected boolean mouseDrag(Click click, double dragX, double dragY) {
        return super.mouseDragged(click.x(), click.y(), click.button(), dragX, dragY);
    }

    protected boolean mouseUp(Click click) {
        return super.mouseReleased(click.x(), click.y(), click.button());
    }

    /** amount 는 세로로 굴린 양 (위로 굴리면 양수). 우리 위젯에는 휠을 쓰는 것이 없다 */
    protected boolean wheel(double x, double y, double amount) {
        return false;
    }

    protected boolean keyDown(KeyPress key) {
        return super.keyPressed(key.keyCode(), key.scanCode(), key.modifiers());
    }
}
