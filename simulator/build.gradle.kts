// Invented days in a real city: ./gradlew :simulator:run compares the strategies on them. The other two programs talk to a
// running server: Live brings a small city to life, and Load finds out how much the server can take.
plugins {
    application
}

dependencies {
    implementation(project(":planning"))
    implementation("tools.jackson.core:jackson-databind")
}

application {
    mainClass = "dev.kerbline.simulator.Comparison"
}
