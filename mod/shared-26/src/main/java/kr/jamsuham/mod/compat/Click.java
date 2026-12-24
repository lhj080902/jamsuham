package kr.jamsuham.mod.compat;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.input.MouseButtonEvent;

/** 마우스 버튼을 누르거나 끌거나 뗀 한 번 (26.x). 버튼 번호는 SDL (왼쪽 1). doubleClick 은 누를 때만 뜻이 있다 */
public record Click(MouseButtonEvent event, boolean doubleClick) {
    public double x() {
        return event.x();
    }

    public double y() {
        return event.y();
    }

    public boolean isLeft() {
        return event.button() == InputConstants.MOUSE_BUTTON_LEFT;
    }
}
