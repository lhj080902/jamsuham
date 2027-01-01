import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "kr.jamsuham.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "kr.jamsuham.app"
        minSdk = 26
        targetSdk = 36
        // 빌드 번호 = GitHub Actions 실행 번호 (계속 커져야 함: Play·앱 안 업데이트가 새 버전인지 이걸로 비교)
        val build = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1
        versionCode = build
        // 보이는 버전 = gradle.properties 의 jamsuham.version (주.부.수, 바꿀 때만 직접 고침)
        versionName = (project.findProperty("jamsuham.version") as String?) ?: "0.0.0"
        // 정품 로그인용 자체 Azure 앱 client ID (Mojang 의 Minecraft API 승인을 받은 것).
        // 비어 있으면 앱은 공식 런처 ID 로 로그인한다. GitHub 저장소 변수/Secret MS_CLIENT_ID → 환경 변수 JAMSUHAM_MS_CLIENT_ID
        manifestPlaceholders["msClientId"] = System.getenv("JAMSUHAM_MS_CLIENT_ID")?.trim().orEmpty()
        // 설정 → '웹·게임 연결' 이 붙는 주소. 비면 https://jamsucraft.com (자기 서버를 돌리는 사람과 시험용). GitHub 저장소 변수 CLOUD_URL → 환경 변수 JAMSUHAM_CLOUD_URL
        manifestPlaceholders["cloudUrl"] = System.getenv("JAMSUHAM_CLOUD_URL")?.trim().orEmpty()
        // 스토어 스크린샷 전용 모드 (Screenshots.kt). screenshots.yml 만 켠다
        manifestPlaceholders["screenshots"] = if (System.getenv("JAMSUHAM_SCREENSHOTS") == "true") "true" else "false"
    }

    signingConfigs {
        // 고정 디버그 키: 빌드할 때마다 키가 바뀌면 새 버전을 덮어 설치할 수 없어서 저장소에 넣어 둔다 (GitHub 판 전용)
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
        // Play 업로드 키: 저장소에 넣지 않고 GitHub Actions Secrets 로 받는다 (docs/RELEASE_KEY.md)
        val uploadStore = System.getenv("JAMSUHAM_UPLOAD_STORE")
        if (!uploadStore.isNullOrBlank() && file(uploadStore).exists()) {
            create("upload") {
                storeFile = file(uploadStore)
                storePassword = System.getenv("JAMSUHAM_UPLOAD_STORE_PASSWORD")
                keyAlias = System.getenv("JAMSUHAM_UPLOAD_KEY_ALIAS")
                keyPassword = System.getenv("JAMSUHAM_UPLOAD_KEY_PASSWORD")
            }
        }
    }

    // github = 지금처럼 GitHub 릴리스로 배포 (앱 안 업데이트 포함) / play = Google Play 용 (앱 안 업데이트·설치 권한 없음)
    flavorDimensions += "store"
    productFlavors {
        create("github") { dimension = "store" }
        create("play") { dimension = "store" }
    }

    buildTypes {
        release {
            // R8 로 안 쓰는 코드를 덜어 내고 이름을 줄인다 (Play 의 DEX 코드 최적화 요건, v2.4.1).
            // ViaVersion·Netty·로그인 라이브러리처럼 이름으로 찾는 코드는 proguard-rules.pro 에서 그대로 둔다
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // 업로드 키가 있으면 그걸로, 없으면 디버그 키로 (디버그 키로 서명한 AAB 는 Play 에 올릴 수 없음)
            signingConfig = signingConfigs.findByName("upload") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true
    }

    lint {
        // ViaVersion jar 안에 서버(PC)용 코드가 섞여 있어 lint 가 오류로 보는 것을 막는다
        checkReleaseBuilds = false
        abortOnError = false
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/INDEX.LIST",
                "META-INF/io.netty.versions.properties",
                "META-INF/*.kotlin_module",
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/DEPENDENCIES",
                "META-INF/versions/**",
                "META-INF/native-image/**",
                "META-INF/maven/**",
                "META-INF/license/**",
                "META-INF/proguard/**",
                "META-INF/sponge_plugins.json",
                "META-INF/AL2.0",
                "META-INF/LGPL2.1",
                "META-INF/*.SF",
                "META-INF/*.DSA",
                "META-INF/*.RSA",
                "LICENSE*",
                "plugin.yml",
                "velocity-plugin.json",
                "fabric.mod.json",
            )
        }
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core"))
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    // 두 판 모두: 화면 끝까지 그리기(Ui.setupWindow 의 WindowCompat.enableEdgeToEdge — 1.17.0 부터 있음. 1.18 은 compileSdk 36.1 이 필요하다).
    // 버전을 바꾸면 tools/corebuild/appcheck/build.gradle.kts 의 같은 줄도 맞출 것
    implementation("androidx.core:core:1.17.0")
    // 두 판 모두: 클라우드 잠수의 귓말·사망 알림 (구글 푸시, Push.kt). google-services 플러그인은 쓰지 않는다 — 구글의 값은 연결한 웹이 알려 준다.
    // 버전을 바꾸면 tools/corebuild/appcheck/build.gradle.kts 의 같은 줄도 맞출 것
    implementation("com.google.firebase:firebase-messaging:26.0.3")
    // Play 판만: Google Play 의 앱 안 업데이트 (PlayUpdate.kt). GitHub 판은 Updater 가 GitHub 릴리스로 업데이트하므로 넣지 않는다.
    // 버전을 바꾸면 tools/corebuild/appcheck/build.gradle.kts 의 같은 줄도 맞출 것
    "playImplementation"("com.google.android.play:app-update:2.1.0")
    // 위 라이브러리가 끌고 오는 fragment 는 1.0.0 이다(play-services-basement 18.1.0) → Play Console 이 "오래된 SDK 버전" 으로 알린다(1.2.1 이상 권장).
    // 앱 코드는 fragment 를 쓰지 않는다. 의존 관계를 덜 바꾸려고 1.9 가 아닌 1.8 의 마지막 판으로 올려 둔다
    "playImplementation"("androidx.fragment:fragment:1.8.9")
}
