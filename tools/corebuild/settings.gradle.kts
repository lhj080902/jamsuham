// 이 폴더만 따로 빌드하는 Gradle 설정 (안드로이드 플러그인을 못 받는 클라우드 환경용, docs/notes/build-and-tests.md 참고)
// 실행: 저장소 루트에서 ./gradlew -p tools/corebuild :harness:installDist  /  :appcheck:compileKotlin -Pflavor=github
pluginManagement { repositories { mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement {
    repositories {
        mavenCentral()
        // 앱 컴파일 확인(:appcheck)만 여기서 앱이 쓰는 안드로이드 라이브러리를 받는다 — androidx.core(두 판), Google 의 앱 안 업데이트(Play 판). 그 밖의 것은 여기서 찾지 않는다
        google { content { includeGroup("androidx.core"); includeGroup("com.google.firebase"); includeGroup("com.google.android.play"); includeGroup("com.google.android.gms") } }
    }
}
rootProject.name = "corebuild"
include(":core")
project(":core").projectDir = file("../../core")
include(":harness")
include(":appcheck")
include(":cloud")
project(":cloud").projectDir = file("../../cloud")
