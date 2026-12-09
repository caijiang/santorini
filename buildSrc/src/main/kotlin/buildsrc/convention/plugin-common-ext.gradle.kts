package buildsrc.convention

plugins {
    id("buildsrc.convention.kotlin-jvm")
}

val catalog = project.extensions.getByType<VersionCatalogsExtension>().named("libs")
val commonExtVersion = catalog.findVersion("commonExt").get().requiredVersion
val commonExtJakarta = catalog.findLibrary("common-ext-jakarta").get().get()

repositories {
    mavenLocal()
    mavenCentral()
    if (commonExtVersion.contains("SNAPSHOT", ignoreCase = true)) {
        maven {
            url = uri("https://central.sonatype.com/repository/maven-snapshots/")
        }
    }
}

dependencies {
    implementation(commonExtJakarta)
}
