plugins {
    kotlin("jvm") version "2.4.10"
    kotlin("plugin.serialization") version "2.4.10"
    `java-library`
    id("com.vanniktech.maven.publish") version "0.37.0"
}

group = "com.apollodeploy"
version = "1.1.0"
description = "Ktor manifest generator for Apollo Deploy Tesseract"

repositories {
    mavenCentral()
}

dependencies {
    api("io.ktor:ktor-server-core-jvm:3.5.1")
    api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    implementation(kotlin("reflect"))

    testImplementation(kotlin("test-junit5"))
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

kotlin {
    jvmToolchain(17)
}

tasks.test {
    useJUnitPlatform()
}

mavenPublishing {
    coordinates("com.apollodeploy", "tesseract-ktor-manifest", project.version.toString())
    publishToMavenCentral()
    signAllPublications()
    pom {
        name.set("Tesseract Ktor Manifest")
        description.set(project.description)
        url.set("https://github.com/Apollo-Deploy/Tesseract-Manifest-Kotlin")
        licenses {
            license {
                name.set("MIT License")
                url.set("https://opensource.org/license/mit")
            }
        }
        developers {
            developer {
                id.set("apollo-deploy")
                name.set("Apollo Deploy")
            }
        }
        scm {
            url.set("https://github.com/Apollo-Deploy/Tesseract-Manifest-Kotlin")
            connection.set("scm:git:https://github.com/Apollo-Deploy/Tesseract-Manifest-Kotlin.git")
            developerConnection.set("scm:git:ssh://git@github.com/Apollo-Deploy/Tesseract-Manifest-Kotlin.git")
        }
    }
}
