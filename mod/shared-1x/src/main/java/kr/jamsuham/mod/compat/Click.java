package kr.jamsuham.mod.compat;

import org.lwjgl.glfw.GLFW;

/** 마우스 버튼을 누르거나 끌거나 뗀 한 번 (1.20.1, 1.21.4). 버튼 번호는 GLFW (왼쪽 0) */
public record Click(double x, double y, int button) {
    public boolean isLeft() {
        return button == GLFW.GLFW_MOUSE_BUTTON_LEFT;
    }
}
