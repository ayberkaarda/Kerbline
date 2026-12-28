// No framework here: strategies and travel times need the domain and the JDK (docs/architecture.md).
plugins {
    `java-library`
}

dependencies {
    api(project(":domain"))

    testImplementation(libs.jqwik)
}
