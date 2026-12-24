package kr.jamsuham.mod.compat;

import org.lwjgl.glfw.GLFW;

/** 키를 누른 한 번 (1.20.1, 1.21.4). 키 번호는 GLFW */
public record KeyPress(int keyCode, int scanCode, int modifiers) {
    public boolean isEnter() {
        return keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER;
    }

    public boolean isTab() {
        return keyCode == GLFW.GLFW_KEY_TAB;
    }
}
