plugins { id("org.jetbrains.kotlin.jvm") }
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
val flavor = (findProperty("flavor") as String?) ?: "github"
sourceSets { main { kotlin.srcDir(rootDir.resolve("../../app/src/main/kotlin")); kotlin.srcDir(rootDir.resolve("../../app/src/$flavor/kotlin")) } }
layout.buildDirectory.set(file("build-$flavor"))
dependencies {
    implementation(project(":core"))
    compileOnly("org.robolectric:android-all:16-robolectric-13921718")
}
// 앱이 쓰는 안드로이드 라이브러리(app/build.gradle.kts 와 같은 버전)를 컴파일 경로에 둔다 — 두 판 모두 androidx.core(화면 끝까지 그리기),
// Play 판은 Google 의 앱 안 업데이트 라이브러리와 그것이 기대는 것도. AAR 이라 JVM 프로젝트가 바로 쓰지 못해서 안의 classes.jar 만 꺼낸다.
// 그래서 GitHub 판 확인도 Google 저장소(dl.google.com)에 닿아야 돈다 (v2.8.2 부터)
val aars by configurations.creating { isTransitive = false }
dependencies {
    aars("androidx.core:core:1.17.0@aar")
    aars("com.google.firebase:firebase-messaging:26.0.3@aar")
    aars("com.google.firebase:firebase-common:23.0.0@aar")
    aars("com.google.android.gms:play-services-tasks:18.4.1@aar")
    aars("com.google.android.gms:play-services-basement:18.9.0@aar")
    if (flavor == "play") {
        aars("com.google.android.play:app-update:2.1.0@aar")
        aars("com.google.android.play:core-common:2.0.3@aar")
    }
}
val aarClasses = tasks.register<Sync>("aarClasses") {
    into(layout.buildDirectory.dir("aar-classes"))
    aars.files.forEach { aar -> from(zipTree(aar)) { include("classes.jar"); rename { aar.nameWithoutExtension + ".jar" } } }
}
dependencies { compileOnly(fileTree(layout.buildDirectory.dir("aar-classes")) { include("*.jar"); builtBy(aarClasses) }) }
