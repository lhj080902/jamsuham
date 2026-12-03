# Play 판 앱 안 업데이트 알림 — 구현 계획

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Play 판을 켰을 때 Play 에 더 새 버전이 있으면 Google Play 의 업데이트 창(새 버전마다 한 번)과 메인 화면 배너로 알리고, 앱 안에서 받아 설치하게 한다.

**Architecture:** "무엇을 보여 줄지"는 `core` 의 순수 코틀린 `UpdatePrompt` 가 정하고 PC 에서 시험한다. Google 라이브러리를 부르는 얇은 층 `PlayUpdate` 는 Play 판 소스에만 두고, GitHub 판에는 같은 모양의 빈 구현을 둔다. `MainActivity` 는 둘을 이어 기존 배너 자리에 그린다.

**Tech Stack:** Kotlin, `com.google.android.play:app-update:2.1.0`(Play 판만), 기존 PC 시험 도구 `harness`, GitHub Actions 의 `smoke.yml`·`build.yml`.

**Spec:** `docs/superpowers/specs/2026-12-03-play-in-app-update-design.md`

**Branch:** `v2.5.0` (같은 버전에 묶이는 다른 항목도 이 브랜치에 쌓는다. `main` 에 올리는 것은 사용자에게 묻고 나서)

## Global Constraints
- 라이브러리는 정확히 `com.google.android.play:app-update:2.1.0`, **`playImplementation`** 으로만. `app-update-ktx` 를 쓰지 않는다. Jetifier(`android.enableJetifier`)를 켜지 않는다.
- 유연 방식만: `AppUpdateType.FLEXIBLE`. 즉시 방식·업데이트 우선순위를 쓰지 않는다.
- `completeUpdate()` 는 사용자가 "다시 시작"을 눌렀을 때만 부른다. 잠수 중(`SessionHub.anyActive`)이면 먼저 확인 창.
- Play 가 답하지 않으면(실패 콜백) 배너·창·안내 없이 넘어가고 로그 한 줄만 남긴다.
- 약관 동의 전(`Terms.accepted` 가 false)과 스크린샷 모드(`Screenshots.on`)에서는 Play 에 묻지 않는다.
- GitHub 판 APK 의 DEX 에 `com/google/android/play`·`androidx/` 클래스가 없어야 한다.
- Play 판 AAB: DEX 합계 **9,000,000 바이트 미만**, 권한 목록은 빌드 #80 과 같아야 한다. 어느 쪽이든 어기면 멈추고 사용자에게 알린다.
- Gson 으로 저장하는 클래스를 새로 만들지 않는다 (저장하는 것은 정수 하나).
- 화면 문구는 `tr("한국어", "English")`, 주석은 한국어, 이모지 없음.
- 버전 `jamsuham.version=2.5.0`.

## Review Focus
시험이 직접 밟지 못해 사람이 당하기 쉬운 것. 각 줄의 확인은 괄호 안 작업에 넣었다.
1. Play 스토어가 없거나 Play 로 설치하지 않은 기기 → 아무것도 뜨지 않아야 한다 (작업 1: `decide(null, …)` / 작업 3: 스토어 없는 에뮬레이터에서 배너가 없는지).
2. 받는 중인데 전체 크기를 아직 모름(`total = 0`) → 0 으로 나누지 않고 퍼센트 없는 배너 (작업 1).
3. 저장해 둔 "창을 띄운 빌드 번호"가 지금 올라온 번호보다 크다(데이터를 옮겨 왔거나 Play 가 더 낮은 번호를 줌) → 창은 안 뜨고 배너는 보인다 (작업 1).
4. "나중에"를 고른 뒤 배너를 눌렀을 때 → 한 번 쓴 `AppUpdateInfo` 로는 창이 다시 뜨지 않는다. `PlayUpdate.prompt` 는 매번 새로 물어야 한다 (작업 2 의 규칙. 자동 시험 없음 → 사용자 폰 확인 항목).
5. 설정을 바꿔 화면이 다시 만들어지거나 화면이 앞뒤로 오갈 때 → 듣기가 두 번 걸려 배너가 깜빡이거나 안내가 두 번 뜨지 않는다. `attach` 는 먼저 `detach` 한다 (작업 2 의 규칙 / 작업 3: smoke 의 화면 끄기·설정 왕복이 충돌 없이 지나가는지).

---

### Task 1: 무엇을 보여 줄지 정하는 `UpdatePrompt` (core, PC 시험)

**Files:**
- Create: `core/src/main/kotlin/kr/jamsuham/core/update/UpdatePrompt.kt`
- Create: `tools/corebuild/harness/src/main/kotlin/UpdateTests.kt`
- Modify: `tools/corebuild/harness/src/main/kotlin/Harness.kt` (`"pingpong" -> ok = pingPongTest()` 아래에 한 줄)

**Interfaces:**
- Produces (패키지 `kr.jamsuham.core.update`):
  ```kotlin
  /** Play 가 알려 준 상태. installStatus 는 라이브러리의 InstallStatus 숫자 그대로 */
  data class PlayUpdateInfo(val available: Boolean, val availableBuild: Int, val installStatus: Int, val downloaded: Long, val total: Long)

  object UpdatePrompt {
      enum class Stage { NONE, DOWNLOADING, READY, FAILED }
      sealed class Banner {
          object None : Banner()
          data class Available(val build: Int) : Banner()
          data class Downloading(val percent: Int?) : Banner()
          object Ready : Banner()
      }
      data class Decision(val banner: Banner, val autoPrompt: Boolean)
      fun stage(installStatus: Int): Stage
      fun decide(info: PlayUpdateInfo?, promptedBuild: Int, termsAccepted: Boolean, screenshots: Boolean): Decision
      fun failedNow(before: Stage, after: Stage): Boolean
  }
  ```
- 라이브러리의 `InstallStatus` 숫자(2.1.0 의 클래스에서 확인): UNKNOWN 0, PENDING 1, DOWNLOADING 2, INSTALLING 3, INSTALLED 4, FAILED 5, CANCELED 6, REQUIRES_UI_INTENT 10, DOWNLOADED 11.

- [ ] **Step 1: 실패하는 시험을 쓴다** — `UpdateTests.kt` 에 `fun playUpdateTest(): Boolean` (`pingPongTest` 와 같은 모양: `checks += "이름" to 조건`, 실패한 이름을 찍고 `RESULT playupdate 통과/전체`). `Harness.kt` 에 `"playupdate" -> ok = playUpdateTest()`.
  `fun info(available: Boolean = true, build: Int = 81, status: Int = 0, got: Long = 0, total: Long = 0) = PlayUpdateInfo(available, build, status, got, total)` 와 `fun d(i: PlayUpdateInfo?, prompted: Int = 0, terms: Boolean = true, shots: Boolean = false) = UpdatePrompt.decide(i, prompted, terms, shots)` 를 두고:

  | 이름 | 조건 |
  |---|---|
  | Play 가 답하지 않으면 아무것도 없다 | `d(null) == Decision(Banner.None, false)` |
  | 새 버전이 없으면 아무것도 없다 | `d(info(available = false)) == Decision(Banner.None, false)` |
  | 새 버전을 처음 보면 창 + 배너 | `d(info(build = 81), prompted = 80) == Decision(Banner.Available(81), true)` |
  | 이미 창을 띄운 버전이면 배너만 | `d(info(build = 81), prompted = 81) == Decision(Banner.Available(81), false)` |
  | 더 새 버전이 나오면 다시 한 번 | `d(info(build = 82), prompted = 81).autoPrompt` |
  | 기억한 번호가 더 크면 창 없이 배너만 | `d(info(build = 81), prompted = 90) == Decision(Banner.Available(81), false)` |
  | 약관 동의 전에는 아무것도 없다 | `d(info(), terms = false) == Decision(Banner.None, false)` |
  | 스크린샷 모드에서는 아무것도 없다 | `d(info(), shots = true) == Decision(Banner.None, false)` |
  | 받기를 기다리는 중 | `d(info(status = 1)) == Decision(Banner.Downloading(null), false)` |
  | 받는 중 37% | `d(info(status = 2, got = 37, total = 100)) == Decision(Banner.Downloading(37), false)` |
  | 전체 크기를 모르면 퍼센트 없이 | `d(info(status = 2, got = 500, total = 0)) == Decision(Banner.Downloading(null), false)` |
  | 받은 양이 전체보다 커도 100 을 넘지 않는다 | `d(info(status = 2, got = 150, total = 100)).banner == Banner.Downloading(100)` |
  | 다 받으면 다시 시작 배너 | `d(info(available = false, status = 11)) == Decision(Banner.Ready, false)` |
  | 다 받은 것이 새 버전 알림보다 먼저 | `d(info(available = true, status = 11), prompted = 0) == Decision(Banner.Ready, false)` |
  | 실패하면 배너로 돌아가고 창은 다시 안 띄운다 | `d(info(status = 5), prompted = 0) == Decision(Banner.Available(81), false)` |
  | 취소도 실패와 같다 | `d(info(status = 6), prompted = 0) == Decision(Banner.Available(81), false)` |
  | 설치 중·설치됨·모름은 단계 없음 | `listOf(0, 3, 4, 10, 99).all { UpdatePrompt.stage(it) == Stage.NONE }` |
  | 단계: 기다림·받는 중 / 다 받음 / 실패·취소 | `stage(1) == DOWNLOADING && stage(2) == DOWNLOADING && stage(11) == READY && stage(5) == FAILED && stage(6) == FAILED` |
  | 받다가 실패했을 때만 안내 | `failedNow(DOWNLOADING, FAILED) && !failedNow(NONE, FAILED) && !failedNow(FAILED, FAILED) && !failedNow(DOWNLOADING, READY)` |

- [ ] **Step 2: 실패를 본다** — `./gradlew -p tools/corebuild :harness:installDist` → `UpdatePrompt` 가 없어 컴파일 실패. 빈 껍데기(모두 `Decision(Banner.None, false)`·`Stage.NONE`·`false`)를 만들어 다시 돌리면 `RESULT playupdate` 가 전체보다 적게 나와야 한다.
- [ ] **Step 3: `UpdatePrompt` 를 채운다.** 규칙: `info == null`·약관 전·스크린샷 → 없음 / `READY` → Ready / `DOWNLOADING` → `total > 0` 이면 `(downloaded * 100 / total)` 을 0~100 으로, 아니면 null / 그 밖에는 `available` 이면 `Available(availableBuild)` 이고 `autoPrompt = 단계가 NONE 이고 availableBuild > promptedBuild`.
- [ ] **Step 4: 통과를 본다** — `tools/corebuild/harness/build/install/harness/bin/harness playupdate` → `RESULT playupdate 19/19`. 이어서 `harness pingpong`·`blockmatch`·`lockkey` 가 그대로 통과.
- [ ] **Step 5: 커밋** — `git add core/src/main/kotlin/kr/jamsuham/core/update tools/corebuild/harness/src/main/kotlin` / `업데이트 알림: 무엇을 보여 줄지 정하는 UpdatePrompt 와 시험`

### Task 2: 라이브러리 연결과 화면 (`PlayUpdate`, `MainActivity`, 빌드 설정)

**Files:**
- Create: `app/src/play/kotlin/kr/jamsuham/app/PlayUpdate.kt`, `app/src/github/kotlin/kr/jamsuham/app/PlayUpdate.kt`
- Modify: `app/src/main/kotlin/kr/jamsuham/app/MainActivity.kt` (`onStart`·`onStop`·`banner()`·새 함수 둘), `app/src/main/kotlin/kr/jamsuham/app/Store.kt` ("기타" 구역)
- Modify: `app/build.gradle.kts`(dependencies), `gradle.properties`(AndroidX·버전), `tools/corebuild/settings.gradle.kts`, `tools/corebuild/appcheck/build.gradle.kts`
- Modify: `app/src/play/kotlin/kr/jamsuham/app/Flavor.kt` (주석의 "앱 안 업데이트 없음"을 지금 사실로)

**Interfaces:**
- Consumes: Task 1 의 `PlayUpdateInfo`, `UpdatePrompt`.
- Produces — 두 판에 같은 모양 (`kr.jamsuham.app`):
  ```kotlin
  object PlayUpdate {
      /** Play 에 상태를 묻고, 답과 그 뒤의 변화마다 [onInfo] 를 메인 스레드에서 부른다. Play 가 답하지 않으면 null 을 한 번 */
      fun attach(activity: Activity, onInfo: (PlayUpdateInfo?) -> Unit)
      /** 듣기를 푼다. 그 뒤에 온 답은 버린다 */
      fun detach()
      /** Google Play 의 업데이트 창을 띄운다 */
      fun prompt(activity: Activity)
      /** 받아 둔 업데이트를 설치한다 (앱이 다시 시작된다) */
      fun install()
  }
  ```
- `Store`: `var playUpdatePrompted: Int` — 키 `"play_update_prompted"`, 기본 0 (`lastUpdateCheck` 와 같은 모양).

**Play 판 `PlayUpdate` 의 규칙** (라이브러리 클래스: `com.google.android.play.core.appupdate.{AppUpdateManagerFactory, AppUpdateManager, AppUpdateOptions}`, `…core.install.InstallStateUpdatedListener`, `…core.install.model.{AppUpdateType, UpdateAvailability}`)
- `attach` 는 먼저 `detach` 한다. `AppUpdateManagerFactory.create(activity.applicationContext)` → `registerListener` → `appUpdateInfo` 의 성공·실패 듣기.
- `available = updateAvailability() == UpdateAvailability.UPDATE_AVAILABLE && isUpdateTypeAllowed(AppUpdateType.FLEXIBLE)`, `availableBuild = availableVersionCode()`. 이 둘은 기억해 두었다가, 설치 상태가 바뀔 때(`InstallState.installStatus()`·`bytesDownloaded()`·`totalBytesToDownload()`) 새 `PlayUpdateInfo` 를 만들어 넘긴다.
- 실패 듣기: `Log.i("Jamsuham", …)` 한 줄, `onInfo(null)`.
- `prompt` 는 **매번 `appUpdateInfo` 를 새로 받아** `startUpdateFlow(info, activity, AppUpdateOptions.newBuilder(AppUpdateType.FLEXIBLE).build())` 를 부른다 (한 번 쓴 `AppUpdateInfo` 는 다시 못 쓴다). 화면이 끝나는 중이면 부르지 않는다. 결과·오류는 따로 다루지 않는다 — 받기 시작하면 듣기가 알려 준다.
- `install` = `completeUpdate()`.
- GitHub 판: 네 함수 모두 아무것도 하지 않는다 (`onInfo` 도 부르지 않는다).

**`MainActivity` 의 규칙**
- `onStart` 끝: `if (Flavor.PLAY && Terms.accepted(this) && !Screenshots.on) PlayUpdate.attach(this, ::onPlayUpdate)`. `onStop`: `PlayUpdate.detach()`.
- `onPlayUpdate(info)`: `UpdatePrompt.decide(info, store.playUpdatePrompted, Terms.accepted(this), Screenshots.on)` → `updateBanner` 를 아래 표대로 만들고 `renderBanners()`. `autoPrompt` 이면 `store.playUpdatePrompted = availableBuild` 를 **먼저** 적고 `PlayUpdate.prompt(this)`.
  직전 단계를 필드로 기억해 `UpdatePrompt.failedNow(직전, 지금)` 이면 `toast(tr("업데이트를 받지 못했습니다", "Couldn't download the update"))`.
- `banner(title, body, action: String?, onClick)`: `action` 이 null 이면 버튼을 넣지 않는다 (받는 중 배너).

  | 배너 | 제목 | 본문 | 버튼 |
  |---|---|---|---|
  | `Available(b)` | `새 버전이 있어요 (빌드 b)` / `A new version is available (build b)` | `지금 버전: ${Updater.versionLabel(this)}. Google Play 에서 받아 설치합니다.` / `Current version: …. It downloads and installs through Google Play.` | `업데이트` / `Update` → `PlayUpdate.prompt(this)` |
  | `Downloading(p)` | `업데이트 받는 중… p%` / `Downloading update… p%` (p 가 null 이면 숫자 없이) | `잠수는 그대로 이어집니다.` / `AFK sessions keep running.` | 없음 |
  | `Ready` | `업데이트를 받았어요` / `Update downloaded` | `앱을 다시 시작하면 설치됩니다.` / `Restart the app to install it.` | `다시 시작` / `Restart` |
- "다시 시작": `SessionHub.anyActive` 이면 확인 창 — 제목 `업데이트`/`Update`, 글 `설치하는 동안 앱이 다시 시작돼서 지금 잠수 중인 접속이 끊깁니다. ('이어서 잠수'를 켜 둔 서버는 설치 뒤 다시 접속합니다) 계속할까요?` / `The app restarts while installing, so current AFK connections will be dropped. (Servers with "Resume AFK" turned on reconnect after the install.) Continue?`, 버튼 `다시 시작`/`Restart`·`나중에`/`Later`. 아니면 바로 `PlayUpdate.install()`.

**빌드 설정**
- `app/build.gradle.kts`: `"playImplementation"("com.google.android.play:app-update:2.1.0")`.
- `gradle.properties`: `android.useAndroidX=true` (위에 이유 한 줄: Play 판의 앱 안 업데이트 라이브러리가 끌고 오는 play-services 가 AndroidX 에 기댄다, 앱 코드는 AndroidX 를 직접 쓰지 않는다), `jamsuham.version=2.5.0`.
- `tools/corebuild/settings.gradle.kts`: 저장소에 `google()` 추가.
- `tools/corebuild/appcheck/build.gradle.kts`: `flavor == "play"` 일 때만, 전이 의존성 없는 설정에 `app-update:2.1.0`, `core-common:2.0.3`(`StateUpdatedListener` 가 여기 있다), `play-services-tasks:18.0.2`, `play-services-basement:18.1.0` 을 `@aar` 로 받아 각 `classes.jar` 를 빌드 폴더에 풀고 `compileOnly` 에 넣는다. GitHub 판 확인은 Google 저장소에 닿지 않아도 돌아야 한다.

- [ ] **Step 1: 실패를 본다** — `MainActivity` 를 먼저 고친 뒤(`PlayUpdate`·`store.playUpdatePrompted` 가 아직 없음) `./gradlew -p tools/corebuild :appcheck:compileKotlin -Pflavor=play` 와 `-Pflavor=github` 가 둘 다 `Unresolved reference` 로 실패.
- [ ] **Step 2: `Store.playUpdatePrompted`, GitHub 판 빈 `PlayUpdate`** → `-Pflavor=github` 가 출력 없이 통과.
- [ ] **Step 3: 빌드 설정 네 곳 + Play 판 `PlayUpdate`** → `-Pflavor=play` 가 출력 없이 통과. `-Pflavor=github` 도 다시 통과.
- [ ] **Step 4: 기존 시험이 그대로인지** — `./gradlew -p tools/corebuild :harness:installDist` 뒤 `harness playupdate`·`demo`·`blockmatch`·`lockkey`·`pingpong`·`shapes`·`physics`.
- [ ] **Step 5: 커밋** — `v2.5.0: Play 판 앱 안 업데이트 알림 (Google 앱 안 업데이트, 유연 방식)`

### Task 3: R8 을 거친 빌드로 확인, 재기, 글 고치기

**Files:**
- Modify: `tools/screenshots/smoke.sh` (업데이트 단계의 `present "Demo server"` 다음 줄에 `absent "A new version is available"`)
- Modify: `CLAUDE.md`, `docs/HANDOFF.md`, `docs/PLAYSTORE_PLAN.md`(76행)

**Interfaces:**
- Consumes: Task 2 까지 올라간 브랜치 `v2.5.0`.

- [ ] **Step 1:** `smoke.sh` 에 위 한 줄. 스토어가 없는 에뮬레이터이므로 배너가 없어야 한다.
- [ ] **Step 2:** 브랜치를 올리고 `gh workflow run smoke.yml --ref v2.5.0`, `gh workflow run build.yml --ref v2.5.0`. 기대: `smoke`·`versions` 둘 다 성공(`판정: 통과`, 충돌 기록 0 줄), 빌드 성공.
  AndroidX 를 켜지 않으면 빌드가 막힌다는 스펙의 추정은 여기서 확인하지 않는다 — 켠 채로 통과하면 된다.
- [ ] **Step 3: 재기** — 빌드의 `jamsuham-play-aab` 와 `jamsuham-apk` 를 받아:
  - AAB 의 `base/dex/*.dex` 합계 < 9,000,000 바이트, `BUNDLE-METADATA/com.android.tools/r8.json` 의 `stats` 세 값을 적는다.
  - AAB 의 `base/manifest/AndroidManifest.xml` 에서 `android.permission.` 글자를 뽑아 빌드 #80 AAB(`Downloads\jamsuham-v2.4.1-play`)와 같은지.
  - APK 의 `classes*.dex` 에 `Lcom/google/android/play/core/` 와 `Landroidx/` 가 0 번.
  어느 것이든 어긋나면 멈추고 사용자에게 알린다.
- [ ] **Step 4: 글** — `CLAUDE.md`: Play 판 설명("앱 안 업데이트 없음"), "빌드·배포"(AndroidX·라이브러리·잰 숫자), 시험 목록(`harness playupdate`), "다음 세션"(사용자 폰 확인 방법 = 스펙 6번). `docs/HANDOFF.md`·`docs/PLAYSTORE_PLAN.md` 의 해당 줄.
- [ ] **Step 5: 커밋** — `문서·시험: 앱 안 업데이트 알림 — 스토어 없는 기기에서 배너가 없는지, 잰 숫자`
