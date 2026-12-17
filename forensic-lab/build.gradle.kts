plugins {
    id("org.jetbrains.kotlin.jvm")
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}

tasks.test {
    testLogging {
        events("passed", "skipped", "failed")
        showStandardStreams = true
    }
}

kotlin {
    jvmToolchain(17)
    sourceSets {
        test {
            kotlin.srcDirs(
                "src/test/kotlin",
                "../app/src/test/java/com/example/khatmpdf/lab"
            )
        }
    }
}
