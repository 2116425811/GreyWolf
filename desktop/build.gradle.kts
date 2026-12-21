import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.2.10"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10"
    id("org.jetbrains.compose") version "1.13.0"
}

group = "com.example.pachong"
version = "1.0.0"

dependencies {
    // Compose Multiplatform（桌面）：显式坐标，按当前系统解析对应桌面运行时
    implementation("org.jetbrains.compose.desktop:desktop:1.13.0")
    implementation("org.jetbrains.compose.material3:material3:1.9.0")
    implementation("org.jetbrains.compose.material:material-icons-extended:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("org.json:json:20240303")
    implementation("com.google.zxing:core:3.5.3")
}

kotlin {
    jvmToolchain(17)
}

sourceSets {
    main {
        kotlin {
            // 与 Android 端共用纯 JVM 的数据层（Models / BiliApi / DouyinApi / QrCode）
            srcDir("../app/src/main/java")
            include(
                "com/example/pachong/data/Models.kt",
                "com/example/pachong/data/BiliApi.kt",
                "com/example/pachong/data/DouyinApi.kt",
                "com/example/pachong/data/QrCode.kt",
                "com/example/pachong/desktop/**"
            )
        }
    }
}

compose.desktop {
    application {
        mainClass = "com.example.pachong.desktop.MainKt"
        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "GreyWolf"
            packageVersion = "1.0.0"
            description = "灰狼 GreyWolf — B站 / 抖音视频解析与下载（桌面版）"
            vendor = "GreyWolf"
            windows {
                menuGroup = "GreyWolf"
                shortcut = true
                dirChooser = true
                upgradeUuid = "3f6c1a7e-5b2d-4c8a-9d1e-7a4b2c9d8e10"
            }
        }
    }
}

// 开发辅助：输出运行期 classpath（java -cp "$(cat build/cp.txt)" com.example.pachong.desktop.MainKt）
val devRuntimeClasspath = configurations.named("runtimeClasspath")
val devCpFile = layout.buildDirectory.file("cp.txt")
tasks.register("printRuntimeClasspath") {
    dependsOn("classes")
    doLast {
        val f = devCpFile.get().asFile
        f.writeText(devRuntimeClasspath.get().files.joinToString(System.getProperty("path.separator")) { it.absolutePath })
        println("classpath -> ${f.absolutePath}")
    }
}
