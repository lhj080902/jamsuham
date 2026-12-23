# 다이얼로그 시험 데이터팩 (26.4.1)

`harness dialog <포트>` 와 `cloud/web-dialog-test.js` 가 쓰는 바닐라 서버용 데이터팩.
1.21.6+ 다이얼로그를 앱이 메뉴 창으로 여는지 본다 (공지·여러 버튼·아이템 본문·입력칸·그림 글자·버튼 40개(쪽 넘기기)·링크·새 아이템·꾸민 글·태그 목록,
그리고 서버 메뉴 = `#minecraft:quick_actions`(test:menu) + `#minecraft:pause_screen_additions`(test:pause)).

띄우는 법 (JDK 25):
1. 모장의 26.4.1 server.jar (sha1 20079a472e74225dc17f924ae69eb7710b372f58) → `eula=true`, `server.properties` 에 `online-mode=false`, `level-type=minecraft:flat`, `difficulty=peaceful`(밤에 몹이 시험 캐릭터를 죽이면 열린 창이 닫혀 시험이 흔들린다), `server-port=25601`
2. 이 폴더를 `world/datapacks/dlg` 로 복사하고, `ops.json` 에 Tester(`f3d28cb0-7225-3cb1-baeb-2dadd2be89ae`, level 4) — 명령으로 다이얼로그를 띄우고 `say` 로 돌려받는다
3. `java -jar server.jar nogui` (다이얼로그 파일을 바꾸면 서버를 다시 켤 것 — `/reload` 는 태그만 다시 읽는다)
4. `DIALOG_PACK=<world/datapacks/dlg 경로> harness dialog 25601` (DIALOG_PACK 이 있으면 태그를 비웠다 채우며 /reload 로 서버 메뉴가 없어지고 생기는지도 본다)
5. 웹: 클라우드(18787, `-Djamsu.devLogin=true`, `allowPrivateTargets=true`)를 띄우고 `NICK=Tester node cloud/web-dialog-test.js <스크린샷 폴더> 25601` (폰 크기는 `W=360 H=740 TOUCH=1 NARROW=1`)
