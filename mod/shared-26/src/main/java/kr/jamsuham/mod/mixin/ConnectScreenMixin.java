package kr.jamsuham.mod.mixin;

import kr.jamsuham.mod.JamsucraftClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.TransferState;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ConnectScreen.class)
public abstract class ConnectScreenMixin {
    /** 서버에 들어가기 바로 전. 잠수를 먼저 끊어야 하면 여기서 멈추고, 다 끊기면 같은 인수로 다시 부른다 */
    @Inject(method = "startConnecting", at = @At("HEAD"), cancellable = true)
    private static void jamsucraft$join(Screen parent, Minecraft minecraft, ServerAddress address, ServerData data, boolean quickPlay,
            TransferState transfer, CallbackInfo ci) {
        Runnable again = () -> ConnectScreen.startConnecting(parent, minecraft, address, data, quickPlay, transfer);
        if (!JamsucraftClient.joining(parent, address, data, transfer != null, again)) {
            ci.cancel();
        }
    }
}
