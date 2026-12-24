package kr.jamsuham.mod.gui;

import kr.jamsuham.mod.compat.Canvas;

/** 본문 오른쪽의 세로 스크롤 막대. 막대를 끌거나 막대 밖의 길을 누르면 그리로 간다 */
final class ScrollBar {
    private static final int WIDTH = 5;
    /** 누를 수 있는 폭 */
    private static final int GRAB_WIDTH = 9;
    private static final int MIN_HEIGHT = 12;

    private int right;
    private int top;
    private int bottom;
    private double max;
    /** 막대를 끌고 있으면 커서에서 막대 위 끝까지의 거리, 아니면 NaN */
    private double grab = Double.NaN;

    /** 막대가 다니는 길과 끝까지 굴린 스크롤 */
    void place(int right, int top, int bottom, double max) {
        this.right = right;
        this.top = top;
        this.bottom = bottom;
        this.max = max;
    }

    private int thumbHeight() {
        int track = bottom - top;
        return Math.max(MIN_HEIGHT, (int) (track * track / (track + max)));
    }

    private int thumbTop(double scroll) {
        return top + (int) Math.round((bottom - top - thumbHeight()) * scroll / max);
    }

    void draw(Canvas canvas, double scroll) {
        if (max <= 0) return;
        int thumb = thumbTop(scroll);
        canvas.fill(right - WIDTH, top, right, bottom, 0x40FFFFFF);
        canvas.fill(right - WIDTH, thumb, right, thumb + thumbHeight(), 0xFFC0C0C0);
    }

    /** 막대의 길을 눌렀으면 끌기를 시작하고 참. 막대를 누르면 누른 곳을 잡고, 막대 밖을 누르면 막대의 가운데가 커서로 온다 */
    boolean press(double mouseX, double mouseY, double scroll) {
        if (max <= 0 || mouseX < right - GRAB_WIDTH || mouseX >= right || mouseY < top || mouseY >= bottom) return false;
        double inThumb = mouseY - thumbTop(scroll);
        grab = inThumb >= 0 && inThumb < thumbHeight() ? inThumb : thumbHeight() / 2.0;
        return true;
    }

    boolean dragging() {
        return !Double.isNaN(grab);
    }

    /** 끌고 있는 커서가 mouseY 에 있을 때의 스크롤 (양 끝을 넘을 수 있다) */
    double scrollAt(double mouseY) {
        return (mouseY - grab - top) * max / (bottom - top - thumbHeight());
    }

    void release() {
        grab = Double.NaN;
    }
}
