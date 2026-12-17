pluginManagement {
    repositories { mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositories { mavenCentral() }
}
rootProject.name = "sentier-lab"
include("composition", "timing", "opentelemetry", "threads", "demo")
