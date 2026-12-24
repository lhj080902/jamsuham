package kr.jamsuham.mod.gui;

import kr.jamsuham.mod.compat.Game;
import kr.jamsuham.mod.core.Reply;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;

import java.util.List;

/** 지금 들어가 있는 서버를 잠수 목록에 넣는다. 잠수는 지금 게임 계정으로 하고, 나머지 설정은 웹에서 고친다 */
final class AddServerScreen extends JamsuScreen {
    private static final int SPAN = 220;

    private final String address;
    private final String name;
    private EditBox nameBox;
    private EditBox addressBox;
    private Component error;
    private boolean sending;

    AddServerScreen(Screen parent) {
        super(parent, Texts.of("add.title"));
        String current = state().current();
        ServerData data = Minecraft.getInstance().getCurrentServer();
        address = current == null ? "" : current;
        // 직접 연결로 들어가면 이름이 "마인크래프트 서버" 다
        boolean named = data != null && data.name != null && !data.name.isBlank() && !data.name.equals(Language.getInstance().getOrDefault("selectServer.defaultName"));
        name = named ? data.name : address;
    }

    @Override
    protected void build() {
        int x = (width - SPAN) / 2;
        int y = heading();
        nameBox = labelled(nameBox, x, y, SPAN, 40, name, Texts.of("add.name"));
        y += LINE + BUTTON + 6;
        addressBox = labelled(addressBox, x, y, SPAN, 255, address, Texts.of("add.address"));
        y += LINE + BUTTON + 8;
        Button add = button(Texts.of("add.yes"), this::send);
        add.active = !sending;
        rowCentered(y, add, button(Texts.of("cancel"), this::onClose));
        if (error != null) centered(error, y + BUTTON + 6, RED);
    }

    private void send() {
        String at = addressBox.getValue().trim();
        String called = nameBox.getValue().trim();
        error = at.isEmpty() ? Texts.of("add.no_address") : null;
        if (error == null) {
            sending = true;
            jamsu().add(called.isEmpty() ? at : called, at, this::answered);
        }
        rebuild();
    }

    private void answered(Reply<Void> reply) {
        sending = false;
        if (!reply.ok()) error = Texts.error(reply);
        if (!showing()) {
            Texts.toast(reply.ok() ? Texts.of("add.done") : error);
        } else if (reply.ok()) {
            Game.setScreen(new AskScreen(parent, Texts.of("add.done"), List.of(Texts.of("add.commands")), Texts.of("open_web"), Texts.of("close"),
                    () -> Game.openWeb(jamsu().webUrl())));
        } else {
            rebuild();
        }
    }
}
