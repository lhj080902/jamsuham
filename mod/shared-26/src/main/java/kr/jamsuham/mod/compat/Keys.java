package kr.jamsuham.mod.compat;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;
import org.lwjgl.sdl.SDLScancode;

/** 단축키 등록 (26.x) */
public final class Keys {
    private Keys() {}

    /** 처음에는 비어 있는 키를 조작 설정의 잠수크래프트 묶음에 넣는다. 묶음의 이름은 번역 열쇠 key.category.jamsucraft.main 이다 */
    public static KeyMapping register(String name) {
        KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath("jamsucraft", "main"));
        return KeyMappingHelper.registerKeyMapping(new KeyMapping(name, InputConstants.Type.KEYBOARD, SDLScancode.SDL_SCANCODE_UNKNOWN, category));
    }
}
