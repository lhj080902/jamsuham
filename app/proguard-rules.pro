# R8(코드 축소·난독화) 규칙 — Play 판 release 빌드(AAB)에만 쓰인다 (app/build.gradle.kts 의 buildTypes.release).
# GitHub 판은 debug 빌드라 R8 을 거치지 않는다.
#
# R8 은 "이름 글자로 클래스·메서드·필드를 찾는 코드"를 알아보지 못해서, 그런 곳은 여기에 적어 그대로 두게 한다.
# 여기를 고치거나 라이브러리(ViaVersion·Netty·MinecraftAuth·Gson) 버전을 올리면 .github/workflows/smoke.yml 을 돌려
# R8 을 거친 Play 판을 에뮬레이터에서 확인할 것 (PC 시험과 GitHub 판은 R8 을 거치지 않아서 여기 문제를 못 잡는다)

# ViaVersion · ViaBackwards · ViaRewind (안에 든 fastutil·gson·snakeyaml 포함): 클래스·자료를 이름으로 찾는 곳이 많아 통째로 둔다
-keep class com.viaversion.** { *; }

# Netty: 채널을 클래스의 생성자로 만들고(bootstrap.channel(X.class)), 메서드·필드를 이름 글자로 찾는다(누수 감지기·핸들러 건너뛰기)
-keep class io.netty.** { *; }

# 마이크로소프트 로그인(MinecraftAuth 와 그 HTTP 라이브러리): 실제 로그인은 자동으로 시험할 수 없어서 손대지 않게 둔다
-keep class net.raphimc.minecraftauth.** { *; }
-keep class net.lenni0451.commons.** { *; }

# Gson 이 필드 이름 그대로 저장하는 것들. 이름이 바뀌면 예전 버전에서 저장한 서버 목록·계정·웨이포인트·차단 목록·클라우드 연결·
# 그림 글자 캐시를 못 읽는다. Gson 으로 저장하는 클래스를 새로 만들면 여기에 추가할 것
-keep class kr.jamsuham.app.ServerEntry { <fields>; <init>(...); }
-keep class kr.jamsuham.app.Waypoint { <fields>; <init>(...); }
-keep class kr.jamsuham.app.Account { <fields>; <init>(...); }
-keep class kr.jamsuham.app.Blocked { <fields>; <init>(...); }
-keep class kr.jamsuham.app.CloudLink { <fields>; <init>(...); }
-keep class kr.jamsuham.core.pack.PackFonts$CacheIndex { <fields>; <init>(...); }
-keep class kr.jamsuham.core.pack.PackFonts$Glyph { <fields>; <init>(...); }

# 화면 끝까지 그리기 (v2.8.2, Ui.setupWindow): Play Console 은 앱 코드(DEX)에서 androidx 의 edge-to-edge 호출을 찾아
# "일부 사용자에게는 더 넓은 화면이 표시되지 않을 수 있습니다" 를 판단하는 것으로 보인다. R8 이 이 메서드를 부르는 곳에 합쳐 넣으면(인라인)
# 호출이 사라지므로 그대로 둔다 (규칙이 빠지면 AAB 안의 DEX 에 호출이 남는지 다시 볼 것)
-keep class androidx.core.view.WindowCompat { public static void enableEdgeToEdge(android.view.Window); }

# 위 라이브러리들 안에는 PC·서버용 코드(Bukkit·Velocity, 자바FX 로그인 창, java.net.http 등)가 섞여 있어 안드로이드에 없는 클래스를 가리킨다.
# 실행 중에 그 코드로 가지 않으므로 없어도 된다 (R8 을 켜기 전에도 없었다)
-dontwarn com.viaversion.**
-dontwarn io.netty.**
-dontwarn net.raphimc.minecraftauth.**
-dontwarn net.lenni0451.commons.**
