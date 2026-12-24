package kr.jamsuham.mod.compat;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.input.KeyEvent;

/** 키를 누른 한 번 (26.x). 키 번호는 SDL 스캔코드 */
public record KeyPress(KeyEvent event) {
    public boolean isEnter() {
        return event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER;
    }

    public boolean isTab() {
        return event.key() == InputConstants.KEY_TAB;
    }
}
