package kr.jamsuham.mod.compat;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/**
 * 그리기 객체 (26.x 의 GuiGraphicsExtractor). 공통 코드는 이것으로만 그린다.
 * 색은 모두 알파를 넣은 8자리(0xAARRGGBB)로 준다 (26.x 는 알파가 0 이면 그리지 않는다).
 */
public final class Canvas {
    /** 마지막으로 감싼 것. 바닐라는 한 프레임에 같은 그리기 객체를 넘기므로 프레임마다 하나만 만든다. 그리는 스레드에서만 쓴다 */
    private static Canvas last;

    private final GuiGraphicsExtractor graphics;

    private Canvas(GuiGraphicsExtractor graphics) {
        this.graphics = graphics;
    }

    public static Canvas of(GuiGraphicsExtractor graphics) {
        Canvas canvas = last;
        if (canvas == null || canvas.graphics != graphics) {
            canvas = new Canvas(graphics);
            last = canvas;
        }
        return canvas;
    }

    /** 감싼 바닐라 그리기 객체 */
    GuiGraphicsExtractor raw() {
        return graphics;
    }

    public void fill(int left, int top, int right, int bottom, int color) {
        graphics.fill(left, top, right, bottom, color);
    }

    /** 그림자 있는 글자 */
    public void text(Font font, String text, int x, int y, int color) {
        graphics.text(font, text, x, y, color);
    }

    public void text(Font font, FormattedCharSequence text, int x, int y, int color) {
        graphics.text(font, text, x, y, color);
    }

    /** centerX 에 가운데를 맞춘 그림자 있는 글자 */
    public void centeredText(Font font, Component text, int centerX, int y, int color) {
        graphics.centeredText(font, text, centerX, y, color);
    }

    public void centeredText(Font font, FormattedCharSequence text, int centerX, int y, int color) {
        graphics.centeredText(font, text, centerX, y, color);
    }

    /** 이 뒤에 그리는 것을 이 사각형 안으로 자른다 (endClip 까지) */
    public void clip(int left, int top, int right, int bottom) {
        graphics.enableScissor(left, top, right, bottom);
    }

    public void endClip() {
        graphics.disableScissor();
    }
}
