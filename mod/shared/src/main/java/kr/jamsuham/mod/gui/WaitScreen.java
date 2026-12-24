package kr.jamsuham.mod.gui;

import kr.jamsuham.mod.core.Joining;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * 서버에 들어가기 전에 잠수가 끊기기를 기다리는 화면. 다 끊기면 JoinFlow 가 접속을 이어 가고, 그 전에 이 화면이 닫히면 취소로 본다.
 * 다른 모드가 접속하는 화면으로 알고 건드리지 않게 ConnectScreen 을 이어받지 않는다.
 */
public final class WaitScreen extends JamsuScreen {
    /** 금방 끝나는 확인은 깜빡이지 않고 지나가게 이만큼 뒤에 보인다 (틱) */
    private static final int QUIET = 4;

    private final Joining joining;
    private int ticks;

    public WaitScreen(Screen parent, Joining joining) {
        super(parent, Texts.of("name"));
        this.joining = joining;
    }

    @Override
    protected void build() {
        if (ticks < QUIET) return;
        int y = height / 2 - 30;
        drawn(canvas -> {
            boolean stopping = joining.step() == Joining.Step.STOPPING;
            Component text = stopping ? Texts.of("wait.stopping", joining.serverName()) : Texts.of("wait.checking");
            canvas.centeredText(font, Component.literal(cut(text.getString(), width - 20)), width / 2, y, WHITE);
            if (stopping) canvas.centeredText(font, Texts.of("wait.then"), width / 2, y + LINE + 2, DIM);
        });
        rowCentered(y + 38, button(Texts.of("wait.skip"), joining::skip), button(Texts.of("cancel"), this::onClose));
    }

    @Override
    protected void ticked() {
        if (++ticks == QUIET) rebuild();
    }
}
