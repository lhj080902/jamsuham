package kr.jamsuham.mod.core;

import com.google.gson.JsonObject;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Consumer;

/** 운영 요청: 웹의 운영 화면이 쓰는 것과 같은 주소로 묻고 답을 화면이 쓰는 모양으로 바꾼다. 되는지는 우리 서버가 정한다 */
final class Desk implements Operator {
    private final Jamsu jamsu;

    Desk(Jamsu jamsu) {
        this.jamsu = jamsu;
    }

    @Override
    public void deposits(Consumer<Reply<List<Deposit>>> done) {
        jamsu.ask("GET", "admin/deposits?status=pending", null, done, o -> Json.list(o, "deposits").stream().map(Desk::deposit).toList());
    }

    private static Deposit deposit(JsonObject o) {
        String member = Json.str(o, "memberName");
        JsonObject now = Json.obj(o, "current");
        return new Deposit(Json.str(o, "id"), member == null ? Json.text(o, "member") : member, depositor(o), Json.num(o, "amount"),
                (int) Json.num(o, "days"), (int) Json.num(o, "sessions"), Json.num(o, "createdAt"),
                Json.num(now, "until"), Json.flag(now, "forever"), Json.flag(now, "suspended"), Json.str(now, "role"));
    }

    /** 입금자 이름. 회원이 적는 글이라, 뒤의 금액까지 꾸밀 수 있는 § 를 뺀다 */
    static String depositor(JsonObject o) {
        return Json.text(o, "depositor").replace("§", "");
    }

    @Override
    public void confirm(String depositId, Consumer<Reply<Long>> done) {
        jamsu.ask("POST", "admin/deposits/" + depositId + "/confirm", null, done, o -> Json.num(o, "until"));
    }

    @Override
    public void reject(String depositId, String reason, Consumer<Reply<Void>> done) {
        JsonObject body = new JsonObject();
        body.addProperty("reason", reason);
        jamsu.ask("POST", "admin/deposits/" + depositId + "/reject", body, done, o -> null);
    }

    @Override
    public void members(String query, boolean using, Consumer<Reply<List<Member>>> done) {
        String path = "admin/members?q=" + URLEncoder.encode(query, StandardCharsets.UTF_8) + (using ? "&filter=using" : "");
        jamsu.ask("GET", path, null, done, o -> Json.list(o, "members").stream().map(this::member).toList());
    }

    private Member member(JsonObject o) {
        JsonObject now = Json.obj(o, "now");
        return new Member(Json.str(o, "id"), Json.text(o, "name"), Json.list(o, "accounts").stream().map(a -> Json.text(a, "name")).toList(),
                Json.flag(o, "active"), Json.num(o, "until"), Json.flag(o, "forever"), (int) Json.num(o, "sessions"), Json.flag(o, "suspended"),
                Json.str(o, "role"), Json.list(now, "servers").stream().map(this::using).toList(), (int) Json.num(now, "screens"));
    }

    private Using using(JsonObject o) {
        String name = Json.text(o, "name");
        String address = Json.text(o, "address");
        return new Using(name.isBlank() ? address : name, address, Json.text(o, "account"), Model.phase(Json.text(o, "state"), true),
                jamsu.model.local(Json.num(o, "since")));
    }

    @Override
    public void extend(String memberId, int days, Consumer<Reply<Void>> done) {
        JsonObject body = change();
        body.addProperty("days", days);
        jamsu.ask("POST", "admin/members/" + memberId + "/extend", body, done, o -> null);
    }

    @Override
    public void setUntil(String memberId, long until, int sessions, Consumer<Reply<Void>> done) {
        JsonObject body = change();
        body.addProperty("until", until);
        body.addProperty("sessions", sessions);
        jamsu.ask("POST", "admin/members/" + memberId + "/set", body, done, o -> null);
    }

    /** 요청 번호. 같은 번호가 또 가면 우리 서버는 한 번만 바꾼다 */
    private static JsonObject change() {
        JsonObject body = new JsonObject();
        body.addProperty("ref", "m" + Jamsu.random(Jamsu.LETTERS, 16));
        return body;
    }
}
