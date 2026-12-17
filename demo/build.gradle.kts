plugins {
    kotlin("jvm")
    application
}

application {
    mainClass.set("lab.DemoKt")
}

dependencies {
    implementation(project(":opentelemetry"))
    implementation(project(":timing"))
    implementation(project(":threads"))
    implementation("io.opentelemetry:opentelemetry-sdk-testing:1.54.1")
}
