package kr.jamsuham.mod.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 운영 요청과 그 답을 읽는 것 (웹의 운영 화면과 같은 요청) */
class OperatorTest {
    private static final long HOUR = 3_600_000;

    @TempDir
    Path dir;

    private World ops() {
        World w = new World(dir, "tok");
        w.helloWith(",owner:true,ops:true");
        return w;
    }

    @Test
    void deposits() {
        World w = ops();
        List<Reply<List<Operator.Deposit>>> replies = new ArrayList<>();
        w.jamsu.operator().deposits(replies::add);
        w.net.nothing();
        w.run();
        w.net.take("GET admin/deposits?status=pending", null).ok("{ok:true,deposits:["
                + "{id:D1,depositor:'김§0철수',plan:m1,planName:'한 달',amount:5000,days:30,sessions:2,createdAt:1800000000000,status:pending,member:mem1,memberName:'홍길동',"
                + "current:{until:1805000000000,forever:false,sessions:2,suspended:false}},"
                + "{id:D2,depositor:'이영희',plan:m1,planName:'한 달',amount:12000,days:90,sessions:2,createdAt:1800000000001,status:pending,member:mem2,memberName:'관리자',"
                + "current:{forever:true,sessions:3,suspended:true,role:staff}},"
                + "{id:D3,depositor:'박영수',plan:m1,planName:'한 달',amount:5000,days:30,sessions:2,createdAt:1800000000002,status:pending,member:mem3}]}");
        w.run();
        assertEquals(List.of(Reply.of(List.of(
                new Operator.Deposit("D1", "홍길동", "김0철수", 5000, 30, 2, 1_800_000_000_000L, 1_805_000_000_000L, false, false, null),
                new Operator.Deposit("D2", "관리자", "이영희", 12000, 90, 2, 1_800_000_000_001L, 0, true, true, "staff"),
                new Operator.Deposit("D3", "mem3", "박영수", 5000, 30, 2, 1_800_000_000_002L, 0, false, false, null)))), replies, "탈퇴한 회원은 번호로 보인다");
    }

    @Test
    void confirmTellsWhenItEnds() {
        World w = ops();
        List<Reply<Long>> replies = new ArrayList<>();
        w.jamsu.operator().confirm("D1", replies::add);
        w.run();
        w.net.take("POST admin/deposits/D1/confirm", null).ok("{ok:true,deposit:{id:D1},until:1810000000000}");
        w.run();
        w.jamsu.operator().confirm("D2", replies::add);
        w.run();
        w.net.take("POST admin/deposits/D2/confirm", null).ok("{ok:true,deposit:{id:D2}}");
        w.run();
        assertEquals(List.of(Reply.of(1_810_000_000_000L), Reply.of(0L)), replies, "until 이 없으면 무기한이다");
    }

    @Test
    void reject() {
        World w = ops();
        List<Reply<Void>> replies = new ArrayList<>();
        w.jamsu.operator().reject("D1", "금액이 다릅니다", replies::add);
        w.run();
        w.net.take("POST admin/deposits/D1/reject", "{reason:'금액이 다릅니다'}").refuse(409, "{error:not_pending,message:'이미 처리한 입금입니다'}");
        w.run();
        assertEquals(List.of(Reply.<Void>failed("not_pending", "이미 처리한 입금입니다")), replies);
    }

    @Test
    void members() {
        World w = new World(dir, "tok");
        // 이 컴퓨터의 시계가 우리 서버보다 한 시간 느리다
        w.helloWith(",owner:true,ops:true,serverTime:" + (w.worker.clock() + HOUR));
        List<Reply<List<Operator.Member>>> replies = new ArrayList<>();
        w.jamsu.operator().members("", true, replies::add);
        w.run();
        w.net.take("GET admin/members?q=&filter=using", null).ok("{ok:true,total:2,sessions:2,members:["
                + "{source:license,daysLeft:12,now:{servers:[{name:'바다마을',address:'sea.example.kr',account:Steve,state:ONLINE,since:1800000000000},"
                + "{name:'',address:'forest.example.kr',account:Alex,state:WAITING_RECONNECT}],screens:1},"
                + "id:mem1,name:'홍길동',accounts:[{uuid:u1,name:Steve},{uuid:u2,name:Alex}],createdAt:1,lastLoginAt:2,until:1805000000000,forever:false,sessions:2,"
                + "suspended:false,suspendReason:null,lapsedAt:null,active:true},"
                + "{role:owner,source:open,id:mem2,name:'주인',accounts:[],createdAt:1,lastLoginAt:2,until:null,forever:true,sessions:0,suspended:true,suspendReason:'까닭',lapsedAt:5,active:false}]}");
        w.run();
        assertEquals(List.of(Reply.of(List.of(
                new Operator.Member("mem1", "홍길동", List.of("Steve", "Alex"), true, 1_805_000_000_000L, false, 2, false, null, List.of(
                        new Operator.Using("바다마을", "sea.example.kr", "Steve", State.Phase.ONLINE, 1_800_000_000_000L - HOUR),
                        new Operator.Using("forest.example.kr", "forest.example.kr", "Alex", State.Phase.WAITING, 0)), 1),
                new Operator.Member("mem2", "주인", List.of(), false, 0, true, 0, true, "owner", List.of(), 0)))), replies);
    }

    /** 찾는 글에 무엇을 적어도 다른 조건이 되지 않는다 */
    @Test
    void searchTextIsEncoded() {
        World w = ops();
        w.jamsu.operator().members("김 철수&filter=none#", false, r -> { });
        w.run();
        w.net.take("GET admin/members?q=%EA%B9%80+%EC%B2%A0%EC%88%98%26filter%3Dnone%23", null);
    }

    /** 요청 번호는 누를 때마다 새것이다 — 같은 번호면 우리 서버가 같은 요청으로 보고 넘어간다 */
    @Test
    void changesCarryAFreshNumber() {
        World w = ops();
        List<Reply<Void>> replies = new ArrayList<>();
        w.jamsu.operator().extend("mem1", 30, replies::add);
        w.run();
        FakeNet.Sent first = w.net.waiting.get(0);
        String ref = first.body.get("ref").getAsString();
        assertTrue(ref.matches("m[A-Za-z0-9]{16}"), ref);
        w.net.take("POST admin/members/mem1/extend", "{days:30,ref:" + ref + "}").ok("{ok:true,allowance:{active:true}}");
        w.jamsu.operator().setUntil("mem1", 1_805_000_000_000L, 3, replies::add);
        w.run();
        String next = w.net.waiting.get(0).body.get("ref").getAsString();
        assertNotEquals(ref, next);
        w.net.take("POST admin/members/mem1/set", "{until:1805000000000,sessions:3,ref:" + next + "}").refuse(403, "{error:staff_target,message:'까닭'}");
        w.run();
        assertEquals(List.of(Reply.of(null), Reply.<Void>failed("staff_target", "까닭")), replies);
    }

    @Test
    void notLinked() {
        World w = new World(dir, null);
        List<Object> codes = new ArrayList<>();
        w.jamsu.operator().deposits(r -> codes.add(r.code()));
        w.run();
        assertEquals(List.of("login_required"), codes);
        w.net.nothing();
    }
}
