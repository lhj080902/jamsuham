package kr.jamsuham.mod.compat;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import org.lwjgl.glfw.GLFW;

/** 단축키 등록 (1.20.1, 1.21.4) */
public final class Keys {
    private Keys() {}

    /** 처음에는 비어 있는 키를 조작 설정의 잠수크래프트 묶음에 넣는다 */
    public static KeyMapping register(String name) {
        return KeyBindingHelper.registerKeyBinding(new KeyMapping(name, InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_UNKNOWN, "key.categories.jamsucraft"));
    }
}
