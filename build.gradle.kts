plugins {
    kotlin("jvm") version "2.4.10"
    kotlin("plugin.serialization") version "2.4.10"
    `java-library`
    `maven-publish`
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

java {
    withSourcesJar()
    withJavadocJar()
}

tasks.test {
    useJUnitPlatform()
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            artifactId = "tesseract-ktor-manifest"
            from(components["java"])
            pom {
                name.set("Tesseract Ktor Manifest")
                description.set(project.description)
                url.set("https://github.com/Apollo-Deploy/Tesseract")
                licenses {
                    license {
                        name.set("MIT License")
                        url.set("https://opensource.org/licenses/MIT")
                    }
                }
            }
        }
    }

    repositories {
        val repositoryUrl = providers.environmentVariable("MAVEN_REPOSITORY_URL")
        if (repositoryUrl.isPresent && repositoryUrl.get().isNotBlank()) {
            maven {
                name = providers.environmentVariable("MAVEN_REPOSITORY_NAME")
                    .orElse("codeartifact")
                    .get()
                url = uri(repositoryUrl.get())
                credentials {
                    username = providers.environmentVariable("MAVEN_REPOSITORY_USERNAME").orNull
                    password = providers.environmentVariable("MAVEN_REPOSITORY_PASSWORD").orNull
                }
            }
        }
    }
}
