package kr.jamsuham.mod.compat;

import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.EditBox;

/** 버전마다 이름이 다른 위젯의 상태와 그리기 (1.20.1) */
public final class Widgets {
    private Widgets() {}

    /** 보이지 않는 위젯은 그려지지도 눌리지도 않는다 */
    public static boolean visible(AbstractWidget widget) {
        return widget.visible;
    }

    public static void setVisible(AbstractWidget widget, boolean visible) {
        widget.visible = visible;
    }

    /** 화면이 위젯을 직접 그릴 때 (잘라서 그리는 본문) */
    public static void draw(AbstractWidget widget, Canvas canvas, int mouseX, int mouseY, float partial) {
        widget.render(canvas.raw(), mouseX, mouseY, partial);
    }

    /** 글자칸의 커서가 깜빡이게 틱마다 부른다 (1.20.1 만) */
    public static void tick(EditBox box) {
        box.tick();
    }
}
