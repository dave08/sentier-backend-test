plugins {
    kotlin("jvm")
    `java-library`
}

dependencies {
    api("dev.opensavvy.sentier:api-threads:0.3.0")
    api("dev.opensavvy.sentier:api-coroutines:0.3.0")
    api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
    testImplementation(project(":composition"))
}
