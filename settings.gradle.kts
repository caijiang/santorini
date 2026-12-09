// The settings file is the entry point of every Gradle build.
// Its primary purpose is to define the subprojects.
// It is also used for some aspects of project-wide configuration, like managing plugins, dependencies, etc.
// https://docs.gradle.org/current/userguide/settings_file_basics.html

// settings 脚本没有生成 libs 访问器，直接读取版本目录，保证仓库过滤条件与依赖版本同源。
val versionCatalogFile = file("gradle/libs.versions.toml")
val everestShareVersionPattern = Regex("""^everestShare\s*=\s*"([^"]+)"\s*$""")
val everestShareVersion = versionCatalogFile.readLines()
    .firstNotNullOfOrNull { everestShareVersionPattern.matchEntire(it)?.groupValues?.get(1) }
    ?: error("Version 'everestShare' not found in ${versionCatalogFile}")

@Suppress("UnstableApiUsage")
dependencyResolutionManagement {
    // Use Maven Central as the default repository (where Gradle will download dependencies) in all subprojects.

    repositories {
//        mavenLocal()
        // https://central.sonatype.org/publish/publish-portal-snapshots/#consuming-via-gradle
        if (everestShareVersion.contains("SNAPSHOT", ignoreCase = true)) {
            maven {
                name = "Central Portal Snapshots"
                url = uri("https://central.sonatype.com/repository/maven-snapshots/")

                // Only search this repository for the specific dependency
                content {
                    includeVersion("io.github.caijiang.everest.share", "common", everestShareVersion)
                    includeVersion("io.github.caijiang.everest.share", "common-jvm", everestShareVersion)
                }
            }
        }
        mavenCentral()
    }
}

plugins {
    // Use the Foojay Toolchains plugin to automatically download JDKs required by subprojects.
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.8.0"
}

// Include the `app` and `utils` subprojects in the build.
// If there are changes in only one of the projects, Gradle will rebuild only the one that has changed.
// Learn more about structuring projects with Gradle - https://docs.gradle.org/8.7/userguide/multi_project_builds.html
include(":utils")

rootProject.name = "santorini"
include("apps")
include("apps:console-backend")
findProject(":apps:console-backend")?.name = "console-backend"
include("charts")
include("charts:santorini")
include("share")
include("share:santorini-model")
findProject(":share:santorini-model")?.name = "santorini-model"
include("libs")
include("libs:container-registry")
include("libs:gitea-wiki")
findProject(":libs:gitea-wiki")?.name = "gitea-wiki"
include("libs:k8s-node-prepare")
findProject(":libs:k8s-node-prepare")?.name = "k8s-node-prepare"

include("libs:easy-domain")
include("libs:k8s-client")