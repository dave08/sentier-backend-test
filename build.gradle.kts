import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension

plugins {
    kotlin("jvm") version "2.5.0" apply false
}

subprojects {
    apply(plugin = "org.jetbrains.kotlin.jvm")
    extensions.configure<KotlinJvmProjectExtension> {
        jvmToolchain(17)
    }
    dependencies {
        "testImplementation"(kotlin("test-junit5"))
        "testImplementation"(platform("org.junit:junit-bom:5.13.4"))
        "testRuntimeOnly"("org.junit.jupiter:junit-jupiter-engine")
        "testRuntimeOnly"("org.junit.platform:junit-platform-launcher")
    }
    tasks.withType<Test>().configureEach { useJUnitPlatform() }
}
