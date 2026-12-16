import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// 精度の評価（方式を同じ条件で比べる）。アプリには入らない。
// 使い方は eval/README.md。例: ./gradlew :eval:run --args="--set synth"
plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

application {
    mainClass.set("io.github.hakuukah.kunkunshi.eval.MainKt")
}

tasks.named<JavaExec>("run") {
    // eval/songs や eval/cache をリポジトリの直下から相対パスで読む
    workingDir = rootProject.projectDir
    maxHeapSize = "2g"
    jvmArgs("-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8")
}

dependencies {
    implementation(project(":core"))
    testImplementation(libs.junit)
}
