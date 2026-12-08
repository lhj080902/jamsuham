# 정품 로그인 자체 client ID 만들기 · Mojang 승인 받기

지금 앱의 마이크로소프트(정품) 로그인은 **마인크래프트 공식 런처의 client ID** 를 빌려 쓴다 (`AccountStore.kt`).
GitHub 배포에서는 동작하지만, Play 스토어에 올리려면 **우리 앱 이름으로 된 client ID** 를 만들고 Mojang 의 승인을 받아야 한다.
코드는 이미 준비되어 있어서, 승인받은 ID 를 GitHub 에 등록하기만 하면 다음 빌드부터 자동으로 바뀐다.

> **진행 상황 (2026-11-22)**: Azure 앱 등록 완료 — 이름 Jamsucraft, client ID `9f60141c-29ac-4d71-8fa1-f89e32a085e7`,
> 테넌트 `befd22ca-7836-40d4-9a88-440c1d6ad0d4`, 개인 계정만. Mojang 승인 신청 제출함 → **2026-11-23 승인됨** (이제 ③ MS_CLIENT_ID 등록)

> 순서: ① Azure 에 앱 등록 → ② Mojang 에 승인 신청 → ③ 승인 메일을 받으면 GitHub 에 ID 등록
> 승인 전에 ③ 을 하면 로그인이 마지막 단계에서 실패한다(403 "Invalid app registration"). 반드시 승인 뒤에 등록할 것.

## ① Azure 에 앱 등록 (10분)
0. **디렉터리(테넌트) 먼저 만들기** — 2024년 6월부터 개인 계정만으로는 앱을 등록할 수 없다
   ("디렉터리 외부에서 애플리케이션을 만드는 기능은 더 이상 사용되지 않습니다" 안내가 뜸).
   시크릿 창에서 https://azure.microsoft.com/free 로 같은 개인 계정의 **무료 Azure 계정**을 만들면 새 디렉터리가 생기고 그 관리자가 된다.
   (휴대폰·카드 본인 확인을 요구할 수 있음. 앱 등록 자체는 무료)
1. https://portal.azure.com 에 그 계정으로 로그인 (오른쪽 위 계정 메뉴에서 새로 만든 디렉터리가 선택돼 있는지 확인)
   - 로그인이 "테넌트 'Microsoft Services' 에 없다"(AADSTS50020)로 막히면 `https://portal.azure.com/<테넌트 ID>` 로 연다.
     그래도 같은 오류에 디렉터리 이름(`Default Directory`)이 나오면 디렉터리를 만든 계정이 아니다 — 다른 마이크로소프트 계정으로 로그인한다 (2026-12-06 에 겪음)
2. 검색창에 **"앱 등록"(App registrations)** → **새 등록**
   - 이름: `Jamsucraft` (또는 `잠수크래프트`)
   - 지원되는 계정 유형: **개인 Microsoft 계정만** (Personal Microsoft accounts only)
   - 리디렉션 URI: 플랫폼 **"퍼블릭 클라이언트/네이티브(모바일 및 데스크톱)"**, 주소
     `https://login.microsoftonline.com/consumers/oauth2/nativeclient`
3. 등록하면 나오는 **애플리케이션(클라이언트) ID** (예: `1a2b3c4d-....`) 를 적어 둔다 — 이것이 client ID
4. 왼쪽 **인증(Authentication)** → 아래 **"퍼블릭 클라이언트 흐름 허용"** 을 **예** 로 → 저장
5. API 권한 화면에서 `XboxLive.signin` 이 목록에 안 보여도 정상이다 (승인 전에는 안 보인다는 사례가 많음). 따로 추가하지 않아도 된다.

## ② Mojang 에 Minecraft API 승인 신청
- 신청서: https://aka.ms/mce-reviewappid (Microsoft Forms "AppID Review". Mojang 지원 문서 "Java Edition Game Service API Review or Application Process" 에서 안내하는 양식)
- 칸 (2026-12-06 에 양식에서 읽은 것, 위에서부터)
  1. EULA 와 사용 지침(http://aka.ms/mcusageguidelines)을 읽었는지 → Yes
  2. Contact Information (메일) → **Azure 앱을 만든 마이크로소프트 계정의 메일**. 양식에 "Azure 포털의 연락처와 대조한다"고 적혀 있다. 결과 메일도 이 주소로 온다
  3. What type of request is this? → New AppID for Approval
  4. Application Name → 이름에 Mojang·Minecraft·Microsoft·Live·Xbox·Discord·Hypixel 을 넣지 않는다
  5. Application ID → ①-3 의 client ID
  6. Tenant ID → 디렉터리(테넌트) ID (필수 표시는 없지만 새 앱 승인에는 필요하다고 적혀 있음)
  7. Associated website or domain → https://github.com/lhj080902/jamsuham
  8. Justification → 앱이 하는 일과 API 가 필요한 이유. **로그인과 게임 소유 확인을 한다는 것**을 보여 준다 (확인을 건너뛰는 앱은 승인하지 않는다고 적혀 있음)
  9. Any other information → 선택 (개인정보처리방침 링크 등)
- 앱(Jamsucraft)을 신청할 때(2026-11-22) 안내한 글: 앱 이름 잠수크래프트 (Jamsucraft) / 설명 "안드로이드용 마인크래프트 자바 에디션 채팅·잠수(AFK) 클라이언트. 사용자가 고른 서버에 정품 계정으로 접속하고 채팅을 주고받는다. 오픈소스(GPL-3.0)." /
  개인정보처리방침 https://github.com/lhj080902/jamsuham/blob/main/app/src/main/assets/legal/privacy-policy.md /
  결과 메일은 신청서 2번 칸에 적은 주소로 왔다 — 양식이 낸 사람을 기록하지 않아서 Mojang 이 아는 주소는 그 칸뿐이다 (그때 적은 주소는 Azure 를 만든 계정과 다른 주소였는데도 승인됐다)
- 검토는 일주일 단위다(여러 번 내도 빨라지지 않는다). 앱은 하루 만에 승인됐다. 승인되면 메일이 온다.

## ③ 승인 후 GitHub 에 등록
GitHub 저장소 → **Settings → Secrets and variables → Actions → Variables 탭 → New repository variable**

| 이름 | 값 |
|---|---|
| `MS_CLIENT_ID` | ①-3 의 client ID |

(Secrets 탭에 같은 이름으로 넣어도 된다. client ID 는 비밀번호가 아니라서 Variables 로 충분)

그 뒤 `main` 에 올라가는 빌드부터 GitHub 판·Play 판 모두 자체 ID 로 로그인한다.
- 이미 저장된 계정은 저장할 때의 ID 로 계속 갱신되므로 그대로 쓸 수 있다. 문제가 있으면 계정을 지우고 다시 로그인.
- 확인: 새로 받은 앱에서 계정 추가 → 로그인 화면 주소가 `login.microsoftonline.com/consumers` 로 시작하면 자체 ID 로 로그인 중.

## 웹 서비스용 Azure 앱 (돌아오는 방식)
클라우드 웹 서비스(jamsu-cloud v3)는 앱과 **다른 Azure 앱(웹 전용 client ID)** 을 쓴다 — 모장이 유료 웹 이용을 문제 삼아 이 ID 를 막더라도 앱·Play 판 로그인은 그대로 남게.
로그인은 **돌아오는 방식**(인증 코드 + PKCE, 비밀값 없는 공개 클라이언트)이다: 웹의 [마이크로소프트 계정으로 로그인] → 마이크로소프트 로그인 페이지(계정 고르기) → `publicUrl` + `/api/login/callback` 으로 돌아옴. 계정 창의 [계정 추가]도 같은 길이다.

> **진행 상황 (2026-12-06)**: Azure 앱 등록 완료 — 이름 Jamsucraft Web, client ID `d13a927d-5368-4434-9cbd-c83d26e047b3`, ① 과 같은 테넌트, 개인 계정만,
> 모바일·데스크톱 플랫폼에 `http://localhost:18800/api/login/callback`, 공개 클라이언트 흐름 = 예, 비밀값 없음.
> **웹 주소용 `https://<웹 주소>/api/login/callback` 은 아직 넣지 않았다** (서브도메인이 정해지면 인증 → URI 추가).
> 내 PC 확인(아래 4번): 서버 기록에 `마이크로소프트 로그인 실패 (마인크래프트 단계)` 가 두 번 → 비밀값 없이 코드 → 토큰 교환이 됨 = **공개 클라이언트로 된다. 비밀값 방식은 만들지 않는다.**
> 확인한 것은 localhost 주소뿐이다 — 웹 주소(https)는 노트북에 올릴 때 확인한다.
> Mojang 신청 제출함(2026-12-06) → **2026-12-08 승인**(결과 메일은 신청서에 적은 주소로 옴). 4번을 다시 해서 **로그인이 끝까지 되는 것을 확인함** (서버 기록 `로그인: 닉네임 (uuid)`).
> **2026-12-08 노트북 운영 시작**: 웹 주소 `https://jamsucraft.com`(Cloudflare 터널). 같은 모바일·데스크톱 플랫폼에 `https://jamsucraft.com/api/login/callback` 을 더했고(포털이 https 주소를 받아 줌) **실제 주소에서도 로그인이 끝까지 됨** — 공개 클라이언트로 운영한다.

<details><summary>Mojang 신청서에 적은 글 (2026-12-06, Justification · Any other information)</summary>

> Jamsucraft Web is a small paid web service (monthly subscription; at launch, payments are manual bank transfers in Korea) made by the developer of the Jamsucraft Android app. A user signs in with their own Microsoft account (OAuth authorization code flow with PKCE) and links their Minecraft: Java Edition account. They pick a Minecraft server, and our server keeps that account connected (AFK) and shows the server chat in the browser so they can read and reply.
>
> We need the Minecraft services API to sign the user in and verify game ownership (Minecraft profile) before anything else; accounts without Minecraft: Java Edition are refused, and users can only connect with their own signed-in account. Minecraft tokens are used only to join the servers the user chose, are stored encrypted (AES-GCM) on our server, and are never shared or sold. Personal Microsoft accounts only; users under 14 are not accepted.

> This is a separate client ID from our Android app (Jamsucraft, 9f60141c-29ac-4d71-8fa1-f89e32a085e7, approved on 2026-11-23), so the app does not depend on the web service. The project is open source (GPL-3.0): https://github.com/lhj080902/jamsuham
>
> The sign-in screen, the main screen and the terms all say "Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft."
>
> The web service will publish its own privacy policy and terms on its site before it opens. Until then, section 2-1 ("클라우드 잠수", in Korean) of our privacy policy describes the same server software: https://github.com/lhj080902/jamsuham/blob/main/app/src/main/assets/legal/privacy-policy.md

이 글에서 약속한 것(14세 미만 가입 불가, 토큰 암호화·남에게 넘기지 않음, 공식 제품 아님 문구, 서비스를 열기 전에 웹 방침·약관 게시)을 바꾸게 되면 이 신청의 전제가 바뀐다는 것을 기억할 것.
</details>

1. **Azure 에 새 앱 등록** (① 과 같은 디렉터리에서 **새 등록**)
   - 이름: `Jamsucraft Web`
   - 지원되는 계정 유형: **개인 Microsoft 계정만**
   - 리디렉션 URI: 플랫폼 **"퍼블릭 클라이언트/네이티브(모바일 및 데스크톱)"** 에 두 주소를 넣는다
     - `https://<웹 주소>/api/login/callback` (예: `https://jamsu.example.com/api/login/callback`)
     - `http://localhost:18800/api/login/callback` (노트북에 올리기 전에 내 PC 에서 먼저 확인할 때)
     - **새 등록 양식에는 리디렉션 URI 를 하나만 적을 수 있습니다.** 첫 번째 주소로 등록한 뒤, 두 번째 주소는 등록이 끝난 앱의 **인증(Authentication)** 에서 같은 플랫폼 아래 "URI 추가"로 더합니다.
     - **포털이 `https://…` 주소를 이 플랫폼("모바일 및 데스크톱")에 넣지 못하게 하면**(오류 문구를 내거나 `http://localhost` 만 허용한다고 하면) **그 안내 문구를 그대로 저장해 두세요.** 공개 클라이언트(비밀값 없는 방식)가 웹 주소로는 안 되는지를 가르는 근거이고, 그렇다면 서버가 비밀값을 쓰는 방식(설계 6.2 의 대안, 아직 만들지 않음)이 필요합니다.
   - **인증 → "퍼블릭 클라이언트 흐름 허용" = 예**. **비밀값(클라이언트 암호)은 만들지 않는다**
   - 나온 애플리케이션(클라이언트) ID 가 웹 전용 client ID
2. **모장에 그 ID 로 승인 신청** (② 와 같은 양식 https://aka.ms/mce-reviewappid). 설명에 **월 이용료를 받는 웹 서비스**라는 것을 적는다.
   승인 전에는 로그인이 마인크래프트 단계에서 403 "Invalid app registration" 으로 실패한다
3. **서버 설정** (`cloud.properties`, 바꾼 뒤 서버를 다시 켠다)
   - `msClientId=<웹 전용 client ID>`
   - `publicUrl=https://<웹 주소>` — 브라우저 주소창에 보이는 그대로, **호스트의 맨 위**(경로 없이). 끝의 `/` 는 떼어 읽는다.
     `https://도메인/jamsu` 처럼 경로가 붙은 주소는 받지 않는다(웹 화면·쿠키·콜백이 모두 `/` 에서 시작한다 — 하위 도메인을 쓸 것).
     `http://` 는 이 컴퓨터 안에서 시험할 때만(`http://localhost:포트`, `http://127.0.0.1:포트`). 못 쓰는 값이면 서버 기록에 경고를 남기고 비운 것으로 본다
   - Azure 에 등록한 돌아올 주소 = `publicUrl` + `/api/login/callback` (글자 하나라도 다르면 마이크로소프트가 AADSTS50011 로 막는다)
   - `publicUrl` 을 적으면 기기 코드 로그인은 닫힌다(`/api/login/device` 404). 비워 두면 예전처럼 기기 코드 로그인(집 안 시험용)
4. **확인 (내 PC 에서 먼저)**: 빈 폴더에 `port=18800`, `publicUrl=http://localhost:18800`, `msClientId=<웹 전용 ID>`, `premiumMode=open` 으로 서버를 켜고(시험 모드 아님) 브라우저로 `http://localhost:18800` → 로그인
   - 로그인이 되거나, 서버 기록에 `마이크로소프트 로그인 실패 (마인크래프트 단계)` 가 찍히면(모장 승인 전) → 코드 → 토큰 교환은 된 것 = **공개 클라이언트로 된다**
   - 서버 기록의 `마이크로소프트 로그인 실패 (토큰 요청): HTTP … invalid_client AADSTS7000218` → Azure 가 비밀값을 요구한다 → 비밀값 방식이 필요하다(설계 6.2 의 대안, 아직 만들지 않음).
     이 줄에는 HTTP 상태·오류 이름·AADSTS 번호만 찍힌다(코드·토큰은 찍지 않음)
   - 마이크로소프트 페이지에 `AADSTS50011` → 돌아올 주소가 등록한 것과 다르다 → Azure 의 리디렉션 URI 를 고친다
   - 확인이 끝나면 그 폴더의 `data/` 는 지운다
5. **웹 주소는 `publicUrl` 의 호스트로만 연다.** 로그인은 시작한 주소와 돌아오는 주소(`publicUrl` + `/api/login/callback`)의 호스트가 같아야 쿠키가 이어진다.
   다른 호스트(IP 주소, `www.` 를 붙인 주소, `127.0.0.1` 대신 `localhost` 등)에서 시작한 로그인은 **항상 `login_error=state` 로 끝난다** — 고장이 아니라 주소가 다른 것이다. 사용자에게도 그 주소만 알린다.

## 참고
- 코드: `AccountStore.msaConfig` — 매니페스트 meta-data `kr.jamsuham.MS_CLIENT_ID` 가 UUID 형식이면 자체 ID(엔드포인트 consumers, 범위 `XboxLive.signin offline_access`), 아니면 공식 런처 ID.
- 빌드: `app/build.gradle.kts` 의 `manifestPlaceholders["msClientId"]` ← 환경 변수 `JAMSUHAM_MS_CLIENT_ID` ← 워크플로의 `vars.MS_CLIENT_ID || secrets.MS_CLIENT_ID`.
