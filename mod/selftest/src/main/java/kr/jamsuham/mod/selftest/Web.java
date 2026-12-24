package kr.jamsuham.mod.selftest;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

/** 시험하는 사람의 브라우저 노릇: 웹 화면이 보내는 것과 같은 요청을 보낸다. 마인크래프트를 모른다 */
final class Web {
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(Duration.ofSeconds(5)).build();
    private final String api;
    private String cookie = "";

    Web(String server) {
        api = server + "/api/";
    }

    /** 시험용 닉네임 로그인 (-Djamsu.devLogin=true 인 서버만). 로그인 토큰을 돌려준다 */
    String login(String name) throws IOException, InterruptedException {
        HttpResponse<String> response = send("POST", "login/dev", "{\"name\":\"" + name + "\"}");
        for (String set : response.headers().allValues("Set-Cookie")) {
            if (set.startsWith("jamsu_session=")) cookie = set.substring(0, set.indexOf(';'));
        }
        if (cookie.isEmpty()) throw new IOException("login/dev 가 쿠키를 주지 않음");
        return cookie.substring(cookie.indexOf('=') + 1);
    }

    JsonObject get(String path) throws IOException, InterruptedException {
        return body(send("GET", path, null));
    }

    JsonObject post(String path, String json) throws IOException, InterruptedException {
        return body(send("POST", path, json));
    }

    void put(String path, String json) throws IOException, InterruptedException {
        send("PUT", path, json);
    }

    /** 지금 그 매체(cloud · game)가 서버에 들어가 있다는 표시. 없으면 null */
    JsonObject hold(String holder) throws IOException, InterruptedException {
        for (JsonElement hold : get("presence").getAsJsonArray("presence")) {
            if (holder.equals(hold.getAsJsonObject().get("holder").getAsString())) return hold.getAsJsonObject();
        }
        return null;
    }

    /** 클라우드 잠수가 서버에 들어가 있다 (접속하는 중이 아니라) */
    boolean cloudOnline() throws IOException, InterruptedException {
        JsonObject hold = hold("cloud");
        return hold != null && "ONLINE".equals(hold.get("state").getAsString());
    }

    private HttpResponse<String> send(String method, String path, String json) throws IOException, InterruptedException {
        // 이어가기는 게임이 나올 때까지 답을 붙잡는다
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(api + path)).timeout(Duration.ofSeconds(20))
                .header("X-Jamsu", "1").header("Cookie", cookie)
                .method(method, json == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(json));
        if (json != null) request.header("Content-Type", "application/json");
        HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        // 까닭은 거절됐을 때만 적는다 (된 답에는 코드나 토큰이 들어 있을 수 있다)
        if (response.statusCode() / 100 != 2) throw new IOException(method + " " + path + " → " + response.statusCode() + " " + response.body());
        return response;
    }

    private static JsonObject body(HttpResponse<String> response) {
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }
}
