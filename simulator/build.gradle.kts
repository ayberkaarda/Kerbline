// Invented days in a real city: ./gradlew :simulator:run compares the strategies on them.
plugins {
    application
}

dependencies {
    implementation(project(":planning"))
}

application {
    mainClass = "dev.kerbline.simulator.Comparison"
}
