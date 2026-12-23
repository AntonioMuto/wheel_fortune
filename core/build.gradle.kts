import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
    `java-library`
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_1_8
    targetCompatibility = JavaVersion.VERSION_1_8
}
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_1_8) } }

// Android ha già org.json nel sistema: qui serve solo per compilare e per girare su PC.
val desktop: Configuration by configurations.creating

dependencies {
    api("org.nanohttpd:nanohttpd-websocket:2.3.1")
    implementation("com.google.zxing:core:3.5.3")
    compileOnly("org.json:json:20240303")
    desktop("org.json:json:20240303")
    testImplementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
}

application { mainClass.set("it.ruota.core.DesktopKt") }
tasks.named<Sync>("installDist") { destinationDir = layout.buildDirectory.dir("desktop").get().asFile }
distributions { main { contents { from(desktop) { into("lib") } } } }
tasks.named<JavaExec>("run") { classpath += desktop }

// I suoni stanno in assets/audio con nome categoria_numero.mp3: basta aggiungere un file e ricompilare.
val audio = tasks.register<Sync>("audio") {
    val out = layout.buildDirectory.dir("audio")
    from(rootProject.layout.projectDirectory.dir("assets/audio")) { include("*.mp3") }
    into(out.map { it.dir("web/audio") })
    doLast {
        val dir = out.get().dir("web/audio").asFile
        val names = dir.listFiles()!!.map { it.name }.filter { it.endsWith(".mp3") }.sorted()
        File(dir, "index.json").writeText(names.joinToString(",", "[", "]") { "\"$it\"" })
    }
}
sourceSets.main { resources.srcDir(files(layout.buildDirectory.dir("audio")).builtBy(audio)) }
