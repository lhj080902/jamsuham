# 잠수크래프트 모드 (Fabric)

마인크래프트 안에서 jamsucraft.com 의 클라우드 잠수를 보고 켜고 끄고, 잠수 중인 서버에 들어가면 잠수가 저절로 비켜 주는 클라이언트 모드.
왜 이렇게 만들었는지는 `docs/superpowers/specs/2026-12-24-web-mod-linking-design.md` (4장 = 이어받기, 5·6장 = 화면).

## 폴더

| 폴더 | 무엇 |
|---|---|
| `core/` | 마인크래프트를 모르는 순수 자바 17: 통신, 상태, 이어받기 판단. 게임 없이 시험한다 (`mod/gradlew -p mod/core test`) |
| `shared/` | 다섯 버전이 같이 쓰는 화면·흐름·언어 파일·아이콘·`fabric.mod.json` |
| `shared-1x/` | 1.20.1 과 1.21.4 가 같이 쓰는 것 |
| `shared-26/` | 26.3 · 26.4 · 26.4.1 이 같이 쓰는 것 |
| `mc-<버전>/` | 그 버전만의 것과 빌드. `mc-26.4` 는 26.4.1 도 만든다 |
| `selftest/` | CI 에서 실제 게임에 넣어 돌려 보는 시험 |

`mc-*` 마다 따로 된 Gradle 빌드이고, 위 폴더의 소스를 한데 모아 jar 하나를 만든다 (`common.gradle`). 모드 버전은 `version.properties` 한 곳, 바뀐 점은 `CHANGES.md`.

공통 코드(`core`·`shared`)는 1.20.1 때문에 **자바 17 문법까지만** 쓴다. 버전마다 다른 것은 `kr.jamsuham.mod.compat` 에만 둔다:

- `BaseScreen` 그리기·입력 메서드의 모양 · `Canvas` 그리기 객체 · `Click`·`KeyPress` 마우스와 키 · `Widgets` 위젯을 감추고 그리기 · `Keys` 단축키 등록 · `Game` 화면 띄우기·알림·서버에서 나가기

## 빌드

Gradle 을 돌리는 JDK 는 1.x 가 21, 26.x 가 25 다.

```
mod/gradlew -p mod/mc-1.20.1 build
mod/gradlew -p mod/mc-1.21.4 build
mod/gradlew -p mod/mc-26.3 build
mod/gradlew -p mod/mc-26.4 build
mod/gradlew -p mod/mc-26.4 build -Pminecraft_version=26.4.1
```

→ `mod/mc-*/build/libs/jamsucraft-<마인크래프트 버전>-<모드 버전>.jar`. 두 언어 파일의 열쇠가 다르거나 JSON 이 깨졌으면 빌드가 멈춘다.

릴리스는 main 에 합치면 `.github/workflows/jamsu-mod.yml` 이 한다 (다섯 jar → 게임 안 시험 → `mod-N` 과 `mod`). 낼 때는 `version.properties` 를 올리고 `CHANGES.md` 에 같은 버전의 글을 적는다.

## 게임 안 시험

CI 에서만 돈다: `selftest/run.sh` 가 바닐라 서버와 진짜 jamsu-cloud 를 띄우고 `mc-*` 에서 `runSelfTest` 를 부른다. 배포할 jar 를 그대로 넣은 게임에 시험 모드 `jamsucraft-selftest` 를 하나 더 넣어, 사람이 하는 차례(웹에서 잠수 켜기 → 코드로 연결 → 들어가기 → 이어가기 → 나오기)를 해 보고 `result.txt` 에 적는다.

- 차례는 `SelfTest.plan()`, 누르고 기다리고 찍는 것은 `Driver`, 웹 쪽 요청은 `Web`. 버전마다 다른 호출은 `selftest/src/<버전>/…/Vanilla.java` 에만 둔다.
- 시험 모드는 배포 jar 에도 `build/libs` 에도 들어가지 않는다. 평소의 `build` 는 컴파일되는지만 본다.
- 시험에 쓴 토큰과 코드는 `secrets.txt` 에 적는다. `run.sh` 가 기록에 새지 않았는지 찾아보고 지운다.

## 지킬 것

- **게임을 깨뜨리지 않는다.** 게임이 우리 코드를 부르는 곳(믹스인·틱·이벤트·화면)은 모두 `Safe` 로 감싼다: 오류는 한 번만 기록하고 바닐라대로 간다. 믹스인도 적용되지 않으면 조용히 넘어가므로(`required: false`) 이어받기가 되는지는 게임 안 시험으로 본다.
- 게임 스레드에서 통신이나 주소 찾기를 하지 않는다.
- 토큰과 연결 코드는 어떤 기록에도 찍지 않는다. 게임 접근 토큰은 읽지도 않는다.
- 게임 안의 글은 단색 BMP 기호만 쓴다 (● ○ ▶ ★ ·). 색은 알파까지 8자리(`0xAARRGGBB`)로 적는다 — 26.4 는 알파가 없으면 그리지 않는다.
- 게임에 가격이나 결제 안내를 넣지 않는다.

## 새 마인크래프트 버전

가까운 `mc-*` 를 베껴 `gradle.properties` 의 버전을 바꾸고 컴파일한다. 거의 `compat` 과 시험 모드의 `Vanilla` 만 고치면 된다. 컴파일이 되어도 확인할 것: `ConnectScreen.startConnecting` 의 인수(믹스인은 틀려도 오류가 나지 않는다), 알림, 서버에서 나가기.
`.github/workflows/jamsu-mod.yml` 의 버전 목록과 웹의 [모드 받기] 에도 넣는다.
