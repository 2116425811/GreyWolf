import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.2.10"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10"
    id("org.jetbrains.compose") version "1.13.0"
}

group = "com.example.pachong"
version = "1.0.1"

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

// 桌面端为独立工程：数据层（Models / BiliApi / DouyinApi / QrCode）已内置在
// src/main/kotlin/com/example/pachong/data 下，不依赖 Android 的 app/ 目录。

compose.desktop {
    application {
        mainClass = "com.example.pachong.desktop.MainKt"
        nativeDistributions {
            // CdpClient 用 JDK 自带的 java.net.http.WebSocket 连本机浏览器调试端口；
            // Compose 生成的精简运行时默认不含该模块，不加会在打包版里报 NoClassDefFoundError: java/net/http/HttpClient
            modules("java.net.http")
            targetFormats(TargetFormat.Msi)
            packageName = "GreyWolf"
            packageVersion = "1.0.1"
            // 注意：description 保持 ASCII。中文 Windows + JDK17 下 jpackage 以系统编码读取参数文件，含中文会报 "Input length = 1"
            description = "GreyWolf - Bilibili / Douyin video parser and downloader (Desktop)"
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
