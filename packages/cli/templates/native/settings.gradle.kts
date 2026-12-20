pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
val home = file(providers.environmentVariable("MOKSHA_HOME").get())
dependencyResolutionManagement {
    repositories { google(); mavenCentral() }
    versionCatalogs { create("libs") { from(files(home.resolve("android/gradle/libs.versions.toml"))) } }
}
rootProject.name = "applet"
for (module in listOf("sdk-__TARGET__", "client", "runtime", "browser")) {
    include(":" + module)
    project(":" + module).projectDir = home.resolve("android/" + module)
}
