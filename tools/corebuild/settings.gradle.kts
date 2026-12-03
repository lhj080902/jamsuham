// 이 폴더만 따로 빌드하는 Gradle 설정 (안드로이드 플러그인을 못 받는 클라우드 환경용, CLAUDE.md "테스트 (PC)" 참고)
// 실행: 저장소 루트에서 ./gradlew -p tools/corebuild :harness:installDist  /  :appcheck:compileKotlin -Pflavor=github
pluginManagement { repositories { mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositories {
        mavenCentral()
        // Play 판 컴파일 확인(:appcheck -Pflavor=play)만 여기서 Google 의 앱 안 업데이트 라이브러리를 받는다. 그 밖의 것은 여기서 찾지 않는다
        google { content { includeGroup("com.google.android.play"); includeGroup("com.google.android.gms") } }
    }
}
rootProject.name = "corebuild"
include(":core")
project(":core").projectDir = file("../../core")
include(":harness")
include(":appcheck")
include(":cloud")
project(":cloud").projectDir = file("../../cloud")
