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
// Play 판만: Google 의 앱 안 업데이트 라이브러리(app/build.gradle.kts 의 playImplementation 과 같은 버전)와 그것이 기대는 것을 컴파일 경로에 둔다.
// AAR 이라 JVM 프로젝트가 바로 쓰지 못해서 안의 classes.jar 만 꺼낸다. GitHub 판 확인은 Google 저장소에 닿지 않아도 돈다
if (flavor == "play") {
    val playAars by configurations.creating { isTransitive = false }
    dependencies {
        playAars("com.google.android.play:app-update:2.1.0@aar")
        playAars("com.google.android.play:core-common:2.0.3@aar")
        playAars("com.google.android.gms:play-services-tasks:18.0.2@aar")
        playAars("com.google.android.gms:play-services-basement:18.1.0@aar")
    }
    val playClasses = tasks.register<Sync>("playClasses") {
        into(layout.buildDirectory.dir("play-classes"))
        playAars.files.forEach { aar -> from(zipTree(aar)) { include("classes.jar"); rename { aar.nameWithoutExtension + ".jar" } } }
    }
    dependencies { compileOnly(fileTree(layout.buildDirectory.dir("play-classes")) { include("*.jar"); builtBy(playClasses) }) }
}
