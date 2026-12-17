plugins {
    kotlin("jvm")
    `java-library`
}

dependencies {
    api(project(":composition"))
    api("io.opentelemetry:opentelemetry-api:1.54.1")
    testImplementation(project(":timing"))
    testImplementation("io.opentelemetry:opentelemetry-sdk-testing:1.54.1")
}
