// No framework here: strategies need the domain and the JDK (docs/architecture.md).
plugins {
    `java-library`
}

dependencies {
    api(project(":geo"))

    testImplementation(libs.jqwik)
}
