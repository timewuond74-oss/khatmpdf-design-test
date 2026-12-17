plugins {
    id("org.jetbrains.kotlin.jvm")
}

dependencies {
    testImplementation("junit:junit:4.13.2")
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
